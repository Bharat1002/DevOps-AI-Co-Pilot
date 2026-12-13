from typing import Any, Literal

from pydantic import BaseModel, Field


class ConfigGenerateRequest(BaseModel):
    artifact_type: Literal["DOCKERFILE", "JENKINSFILE"]
    repository_name: str = Field(min_length=1, max_length=200)
    file_tree: list[str] = Field(default_factory=list, max_length=250)
    manifest_snippets: dict[str, str] = Field(default_factory=dict)
    existing_content: str | None = Field(default=None, max_length=32_000)
    registry_url: str = Field(default="registry:5000", max_length=200)


class LintFinding(BaseModel):
    code: str
    severity: Literal["error", "warning", "info"]
    line: int = Field(ge=1)
    message: str


class ConfigGenerateResponse(BaseModel):
    artifact_type: Literal["DOCKERFILE", "JENKINSFILE"]
    detected_stack: dict[str, Any]
    generated_content: str
    diff_lines: list[str]
    lint_engine: str
    lint_passed: bool
    lint_findings: list[LintFinding]
    tokens_used: int = Field(ge=0)
