import json
import time

import structlog
from pydantic import ValidationError

from app.core.metrics import (
    ai_citation_validation_failures_total,
    ai_estimated_cost_usd_total,
    ai_fallback_total,
    ai_request_duration_seconds,
    ai_requests_total,
    ai_tokens_total,
)
from app.prompts.v1.rca import (
    PROMPT_VERSION,
    SYSTEM_PROMPT,
    build_repair_prompt,
    build_user_prompt,
)
from app.providers.base import LLMProvider
from app.safety.citation_validator import CitationValidationError, validate_citations
from app.safety.prompt_guard import wrap_untrusted_evidence
from app.safety.redactor import verify_and_redact
from app.schemas.rca import (
    AnalyzeInvestigationRequest,
    AnalyzeInvestigationResponse,
    EvidenceItemInput,
    RCAPayload,
)
from app.services.fallback_analyzer import analyze_with_rules
from app.services.log_extractor import MAX_BUNDLE_BYTES, normalize_and_window_excerpt

logger = structlog.get_logger(__name__)


class RCAOrchestrator:
    """4-Stage Evidence & Guardrail RCA Orchestrator (Section 8.1 & 8.2):
    1. Noise stripping & 16 KB error-anchor windowing
    2. Layer 2 fail-closed secret redaction verification
    3. XML untrusted-data prompt isolation
    4. Strict Pydantic + citation integrity check with 1 repair retry -> RuleBasedFallbackAnalyzer
    """

    def __init__(self, provider: LLMProvider) -> None:
        self._provider = provider

    async def analyze(
        self,
        request: AnalyzeInvestigationRequest,
        correlation_id: str,
    ) -> AnalyzeInvestigationResponse:
        started = time.perf_counter()

        # Stage 1 & 2: Normalize, cap at 16 KB total, and run Layer 2 secret verification
        sanitized_items: list[EvidenceItemInput] = []
        total_leaks_caught = 0
        remaining_bytes = MAX_BUNDLE_BYTES

        for item in request.evidence:
            per_item_budget = max(256, remaining_bytes)
            windowed = normalize_and_window_excerpt(item.excerpt, max_bytes=per_item_budget)
            redacted, leaks = verify_and_redact(windowed)
            total_leaks_caught += leaks
            remaining_bytes = max(0, remaining_bytes - len(redacted.encode("utf-8")))
            sanitized_items.append(
                EvidenceItemInput(
                    evidence_id=item.evidence_id,
                    source_type=item.source_type,
                    source_ref=item.source_ref,
                    excerpt=redacted or "(empty excerpt)",
                )
            )

        valid_ids = {item.evidence_id for item in sanitized_items}

        # Stage 3: Wrap untrusted log/commit text inside XML boundaries
        wrapped_evidence = wrap_untrusted_evidence(sanitized_items)
        user_prompt = build_user_prompt(request.subject_type, request.context, wrapped_evidence)

        prompt_tokens = 0
        completion_tokens = 0
        estimated_cost = 0.0

        # Stage 4: Invoke LLM -> validate schema & citations -> at most 1 repair retry -> fallback
        try:
            completion = await self._provider.generate_json(SYSTEM_PROMPT, user_prompt, correlation_id)
            prompt_tokens += completion.prompt_tokens
            completion_tokens += completion.completion_tokens
            estimated_cost += completion.estimated_cost_usd

            try:
                rca = self._parse_and_validate(completion.raw_text, valid_ids)
                return self._build_response(
                    request=request,
                    analysis_mode="LLM",
                    provider=completion.provider,
                    model=completion.model,
                    rca=rca,
                    prompt_tokens=prompt_tokens,
                    completion_tokens=completion_tokens,
                    estimated_cost=estimated_cost,
                    started=started,
                    leaks_caught=total_leaks_caught,
                )
            except (ValueError, ValidationError, CitationValidationError) as first_err:
                if isinstance(first_err, CitationValidationError):
                    ai_citation_validation_failures_total.labels(stage="initial").inc()
                logger.warning(
                    "llm_output_validation_failed_retrying",
                    investigation_id=request.investigation_id,
                    error=str(first_err),
                )

                repair_prompt = build_repair_prompt(completion.raw_text, str(first_err), sorted(valid_ids))
                repair_completion = await self._provider.generate_json(SYSTEM_PROMPT, repair_prompt, correlation_id)
                prompt_tokens += repair_completion.prompt_tokens
                completion_tokens += repair_completion.completion_tokens
                estimated_cost += repair_completion.estimated_cost_usd

                try:
                    repaired_rca = self._parse_and_validate(repair_completion.raw_text, valid_ids)
                    return self._build_response(
                        request=request,
                        analysis_mode="LLM",
                        provider=repair_completion.provider,
                        model=repair_completion.model,
                        rca=repaired_rca,
                        prompt_tokens=prompt_tokens,
                        completion_tokens=completion_tokens,
                        estimated_cost=estimated_cost,
                        started=started,
                        leaks_caught=total_leaks_caught,
                    )
                except (ValueError, ValidationError, CitationValidationError) as repair_err:
                    if isinstance(repair_err, CitationValidationError):
                        ai_citation_validation_failures_total.labels(stage="repair").inc()
                    ai_fallback_total.labels(reason="validation_failed").inc()
                    logger.warning(
                        "llm_repair_failed_invoking_fallback",
                        investigation_id=request.investigation_id,
                        error=str(repair_err),
                    )
                    fallback_rca = analyze_with_rules(
                        request.subject_type,
                        sanitized_items,
                        fallback_reason=f"LLM output failed schema/citation validation after repair: {repair_err}",
                    )
                    return self._build_response(
                        request=request,
                        analysis_mode="RULE_BASED_FALLBACK",
                        provider="rule-based-fallback",
                        model="deterministic-v1",
                        rca=fallback_rca,
                        prompt_tokens=prompt_tokens,
                        completion_tokens=completion_tokens,
                        estimated_cost=estimated_cost,
                        started=started,
                        leaks_caught=total_leaks_caught,
                    )

        except Exception as provider_err:
            ai_fallback_total.labels(reason="provider_error").inc()
            logger.warning(
                "llm_provider_error_invoking_fallback",
                investigation_id=request.investigation_id,
                provider=self._provider.provider_name,
                error=str(provider_err),
            )
            fallback_rca = analyze_with_rules(
                request.subject_type,
                sanitized_items,
                fallback_reason=f"LLM provider unavailable: {provider_err}",
            )
            return self._build_response(
                request=request,
                analysis_mode="RULE_BASED_FALLBACK",
                provider="rule-based-fallback",
                model="deterministic-v1",
                rca=fallback_rca,
                prompt_tokens=prompt_tokens,
                completion_tokens=completion_tokens,
                estimated_cost=estimated_cost,
                started=started,
                leaks_caught=total_leaks_caught,
            )

    def _parse_and_validate(self, raw_text: str, valid_ids: set[str]) -> RCAPayload:
        cleaned = raw_text.strip()
        if cleaned.startswith("```"):
            cleaned = cleaned.strip("`")
            if cleaned.lower().startswith("json"):
                cleaned = cleaned[4:].strip()
        parsed = json.loads(cleaned)
        rca = RCAPayload.model_validate(parsed)
        validate_citations(rca, valid_ids)
        return rca

    def _build_response(
        self,
        *,
        request: AnalyzeInvestigationRequest,
        analysis_mode: str,
        provider: str,
        model: str,
        rca: RCAPayload,
        prompt_tokens: int,
        completion_tokens: int,
        estimated_cost: float,
        started: float,
        leaks_caught: int,
    ) -> AnalyzeInvestigationResponse:
        elapsed_sec = time.perf_counter() - started
        latency_ms = max(1, int(elapsed_sec * 1000))

        ai_requests_total.labels(
            endpoint="investigations_analyze",
            provider=provider,
            mode=analysis_mode,
            outcome="success",
        ).inc()
        ai_request_duration_seconds.labels(
            endpoint="investigations_analyze",
            provider=provider,
        ).observe(elapsed_sec)
        if prompt_tokens > 0:
            ai_tokens_total.labels(provider=provider, model=model, direction="prompt").inc(prompt_tokens)
        if completion_tokens > 0:
            ai_tokens_total.labels(provider=provider, model=model, direction="completion").inc(completion_tokens)
        if estimated_cost > 0:
            ai_estimated_cost_usd_total.labels(provider=provider, model=model).inc(estimated_cost)

        return AnalyzeInvestigationResponse(
            investigation_id=request.investigation_id,
            analysis_mode=analysis_mode,  # type: ignore[arg-type]
            provider=provider,
            model=model,
            prompt_version=PROMPT_VERSION,
            rca=rca,
            prompt_tokens=prompt_tokens,
            completion_tokens=completion_tokens,
            estimated_cost_usd=round(estimated_cost, 6),
            latency_ms=latency_ms,
            redaction_leaks_caught=leaks_caught,
        )
