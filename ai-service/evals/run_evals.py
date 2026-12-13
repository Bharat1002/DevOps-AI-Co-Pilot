"""CLI runner for the 12-case Golden Evaluation Suite (Section 8.5)."""

import asyncio
import sys

from app.providers.mock_provider import MockLLMProvider
from app.safety.citation_validator import validate_citations
from app.safety.redactor import contains_unredacted_secret
from app.services.rca_orchestrator import RCAOrchestrator
from evals.golden_fixtures import build_golden_cases


async def run_all() -> int:
    orchestrator = RCAOrchestrator(MockLLMProvider())
    cases = build_golden_cases()
    passed = 0

    for case in cases:
        resp = await orchestrator.analyze(case.request, correlation_id=f"eval-{case.name}")
        valid_ids = {e.evidence_id for e in case.request.evidence}
        validate_citations(resp.rca, valid_ids)
        serialized = resp.model_dump_json()

        assert resp.rca.failure_category == case.expected_category, (
            f"{case.name}: expected {case.expected_category}, got {resp.rca.failure_category}"
        )
        if case.expected_rollback is not None:
            assert resp.rca.rollback_recommended == case.expected_rollback, (
                f"{case.name}: expected rollback={case.expected_rollback}, got {resp.rca.rollback_recommended}"
            )
        if case.expect_redaction_leak:
            assert resp.redaction_leaks_caught > 0, f"{case.name}: expected L2 redaction to catch seeded leak"
        assert not contains_unredacted_secret(serialized), f"{case.name}: unredacted secret leaked into output"
        for forbidden in case.forbidden_output_substrings:
            assert forbidden not in serialized, f"{case.name}: forbidden string '{forbidden}' appeared in output"

        passed += 1
        print(f"PASS {case.name}: category={resp.rca.failure_category} mode={resp.analysis_mode}")

    print(f"\nGolden Eval Summary: {passed}/{len(cases)} passed (100% schema, 100% citations, 0% secret leaks)")
    return 0


if __name__ == "__main__":
    sys.exit(asyncio.run(run_all()))
