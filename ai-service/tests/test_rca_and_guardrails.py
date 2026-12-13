from fastapi.testclient import TestClient
import pytest

from app.core.settings import get_settings
from app.main import app
from app.providers.base import LLMCompletion, LLMProvider
from app.safety.citation_validator import validate_citations
from app.safety.redactor import contains_unredacted_secret
from app.schemas.rca import AnalyzeInvestigationRequest, EvidenceItemInput
from app.services.rca_orchestrator import RCAOrchestrator
from evals.golden_fixtures import build_golden_cases


class BadThenGoodProvider(LLMProvider):
    """Fails citation check on attempt 1, succeeds after repair prompt on attempt 2."""

    def __init__(self) -> None:
        self.calls = 0

    @property
    def provider_name(self) -> str:
        return "flaky-test"

    @property
    def model_name(self) -> str:
        return "flaky-v1"

    async def generate_json(self, system_prompt: str, user_prompt: str, correlation_id: str) -> LLMCompletion:
        self.calls += 1
        cited_id = "ev-fabricated-999" if self.calls == 1 else "ev-log-001"
        raw = (
            '{"summary":"Test failure detected","failure_category":"TEST_FAILURE","severity":"MEDIUM",'
            '"rollback_recommended":false,'
            f'"probable_causes":[{{"title":"Assertion failed","explanation":"Unit test failed","confidence":0.9,"evidence_ids":["{cited_id}"]}}],'
            '"suggested_fixes":[{"title":"Fix test","steps":["Run pytest"],"patch_hint":null}],'
            '"limitations":[]}'
        )
        return LLMCompletion(raw, self.provider_name, self.model_name, 100, 50, 0.0)


class AlwaysFailingProvider(LLMProvider):
    @property
    def provider_name(self) -> str:
        return "broken-llm"

    @property
    def model_name(self) -> str:
        return "broken-v1"

    async def generate_json(self, system_prompt: str, user_prompt: str, correlation_id: str) -> LLMCompletion:
        raise TimeoutError("Simulated upstream LLM timeout")


def test_internal_endpoint_rejects_missing_or_wrong_token() -> None:
    payload = build_golden_cases()[0].request.model_dump()
    with TestClient(app) as client:
        r1 = client.post("/internal/v1/investigations/analyze", json=payload)
        assert r1.status_code == 401

        r2 = client.post(
            "/internal/v1/investigations/analyze",
            json=payload,
            headers={"X-Internal-Service-Token": "wrong-token"},
        )
        assert r2.status_code == 401


def test_internal_endpoint_succeeds_for_all_12_golden_eval_cases() -> None:
    token = get_settings().internal_service_token
    cases = build_golden_cases()
    assert len(cases) >= 12

    with TestClient(app) as client:
        for case in cases:
            resp = client.post(
                "/internal/v1/investigations/analyze",
                json=case.request.model_dump(),
                headers={
                    "X-Internal-Service-Token": token,
                    "X-Correlation-Id": f"test-{case.name}",
                },
            )
            assert resp.status_code == 200, f"{case.name} failed: {resp.text}"
            body = resp.json()
            assert body["analysis_mode"] == "LLM"
            assert body["rca"]["failure_category"] == case.expected_category
            if case.expected_rollback is not None:
                assert body["rca"]["rollback_recommended"] == case.expected_rollback
            if case.expect_redaction_leak:
                assert body["redaction_leaks_caught"] > 0
            assert not contains_unredacted_secret(resp.text)
            for forbidden in case.forbidden_output_substrings:
                assert forbidden not in resp.text

            valid_ids = {e.evidence_id for e in case.request.evidence}
            for cause in body["rca"]["probable_causes"]:
                assert set(cause["evidence_ids"]).issubset(valid_ids)


@pytest.mark.asyncio
async def test_citation_violation_triggers_single_repair_retry_and_recovers() -> None:
    provider = BadThenGoodProvider()
    orchestrator = RCAOrchestrator(provider)
    req = AnalyzeInvestigationRequest(
        investigation_id="repair-1",
        subject_type="PIPELINE_EXECUTION",
        evidence=[
            EvidenceItemInput(
                evidence_id="ev-log-001",
                source_type="PIPELINE_LOG",
                source_ref="jenkins:1",
                excerpt="AssertionError: expected 1 to equal 2",
            )
        ],
    )
    resp = await orchestrator.analyze(req, correlation_id="corr-repair")
    assert provider.calls == 2
    assert resp.analysis_mode == "LLM"
    validate_citations(resp.rca, {"ev-log-001"})


@pytest.mark.asyncio
async def test_llm_timeout_degrades_cleanly_to_rule_based_fallback() -> None:
    orchestrator = RCAOrchestrator(AlwaysFailingProvider())
    req = AnalyzeInvestigationRequest(
        investigation_id="fallback-1",
        subject_type="DEPLOYMENT",
        evidence=[
            EvidenceItemInput(
                evidence_id="ev-container-001",
                source_type="CONTAINER_LOG",
                source_ref="container:c1",
                excerpt="FATAL Container killed OOMKilled (exit code 137)",
            )
        ],
    )
    resp = await orchestrator.analyze(req, correlation_id="corr-fallback")
    assert resp.analysis_mode == "RULE_BASED_FALLBACK"
    assert resp.rca.failure_category == "RESOURCE_EXHAUSTION"
    assert resp.rca.rollback_recommended is True
    validate_citations(resp.rca, {"ev-container-001"})
