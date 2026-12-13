from typing import Literal

from pydantic import BaseModel, Field

EnvironmentTier = Literal["DEV", "STAGING", "PROD"]
RiskLevel = Literal["LOW", "MEDIUM", "HIGH", "CRITICAL"]


class RiskScoreRequest(BaseModel):
    files_changed: int = Field(ge=0, default=0)
    lines_changed: int = Field(ge=0, default=0)
    recent_branch_failure_rate: float = Field(ge=0.0, le=1.0, default=0.0)
    build_duration_delta_percent: float = Field(ge=-100.0, le=1000.0, default=0.0)
    environment: EnvironmentTier = "STAGING"
    has_config_changes: bool = False


class RiskFactor(BaseModel):
    name: str
    points: int = Field(ge=0, le=100)
    explanation: str


class RiskScoreResponse(BaseModel):
    stage: Literal["STAGE_A_HEURISTIC"] = "STAGE_A_HEURISTIC"
    risk_score: int = Field(ge=0, le=100)
    risk_level: RiskLevel
    factors: list[RiskFactor]
    recommendation: str
