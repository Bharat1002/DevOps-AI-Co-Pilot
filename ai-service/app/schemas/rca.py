from typing import Any, Literal

from pydantic import BaseModel, Field

FailureCategory = Literal[
    "BUILD_COMPILATION_ERROR",
    "TEST_FAILURE",
    "DEPENDENCY_RESOLUTION_FAILURE",
    "DOCKER_BUILD_FAILURE",
    "CONFIGURATION_ERROR",
    "DEPLOYMENT_FAILURE",
    "HEALTH_CHECK_FAILURE",
    "RESOURCE_EXHAUSTION",
    "NETWORK_CONNECTIVITY",
    "UNKNOWN",
]

SeverityLevel = Literal["LOW", "MEDIUM", "HIGH", "CRITICAL"]
AnalysisMode = Literal["LLM", "RULE_BASED_FALLBACK"]


class EvidenceItemInput(BaseModel):
    evidence_id: str = Field(min_length=1, max_length=64)
    source_type: str = Field(min_length=1, max_length=32)
    source_ref: str = Field(min_length=1, max_length=255)
    excerpt: str = Field(min_length=1)


class AnalyzeInvestigationRequest(BaseModel):
    investigation_id: str = Field(min_length=1, max_length=64)
    subject_type: Literal["PIPELINE_EXECUTION", "DEPLOYMENT"]
    context: dict[str, Any] = Field(default_factory=dict)
    evidence: list[EvidenceItemInput] = Field(min_length=1)


class ProbableCause(BaseModel):
    title: str = Field(min_length=3, max_length=200)
    explanation: str = Field(min_length=5, max_length=1500)
    confidence: float = Field(ge=0.0, le=1.0)
    evidence_ids: list[str] = Field(min_length=1)


class SuggestedFix(BaseModel):
    title: str = Field(min_length=3, max_length=200)
    steps: list[str] = Field(min_length=1)
    patch_hint: str | None = Field(default=None, max_length=1500)


class RCAPayload(BaseModel):
    summary: str = Field(min_length=5, max_length=1000)
    failure_category: FailureCategory
    severity: SeverityLevel
    rollback_recommended: bool
    probable_causes: list[ProbableCause] = Field(min_length=1)
    suggested_fixes: list[SuggestedFix] = Field(min_length=1)
    limitations: list[str] = Field(default_factory=list)


class AnalyzeInvestigationResponse(BaseModel):
    investigation_id: str
    analysis_mode: AnalysisMode
    provider: str
    model: str
    prompt_version: str
    rca: RCAPayload
    prompt_tokens: int = Field(ge=0)
    completion_tokens: int = Field(ge=0)
    estimated_cost_usd: float = Field(ge=0.0)
    latency_ms: int = Field(ge=0)
    redaction_leaks_caught: int = Field(ge=0, default=0)
