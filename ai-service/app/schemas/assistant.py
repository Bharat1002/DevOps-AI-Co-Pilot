from typing import Any, Literal

from pydantic import BaseModel, Field

AllowedToolName = Literal[
    "list_pipeline_executions",
    "list_deployments",
    "get_deployment_diff",
    "get_investigation_summary",
    "query_curated_metrics",
]


class ToolCall(BaseModel):
    tool_name: AllowedToolName
    arguments: dict[str, Any] = Field(default_factory=dict)


class AssistantPlanRequest(BaseModel):
    question: str = Field(min_length=2, max_length=1500)
    workspace_context: dict[str, Any] = Field(default_factory=dict)


class AssistantPlanResponse(BaseModel):
    tool_calls: list[ToolCall] = Field(max_length=3)
    rationale: str


class ToolExecutionResult(BaseModel):
    tool_name: AllowedToolName
    arguments: dict[str, Any] = Field(default_factory=dict)
    records: list[dict[str, Any]] = Field(default_factory=list)
    summary_note: str | None = None


class CitedResource(BaseModel):
    resource_type: Literal["PIPELINE_EXECUTION", "DEPLOYMENT", "INVESTIGATION", "METRIC"]
    resource_id: str
    label: str


class AssistantSynthesizeRequest(BaseModel):
    question: str = Field(min_length=2, max_length=1500)
    tool_results: list[ToolExecutionResult] = Field(default_factory=list)


class AssistantSynthesizeResponse(BaseModel):
    answer_markdown: str
    cited_resources: list[CitedResource] = Field(default_factory=list)
    prompt_tokens: int = Field(ge=0, default=0)
    completion_tokens: int = Field(ge=0, default=0)
    latency_ms: int = Field(ge=0, default=1)
