from fastapi import APIRouter, Depends

from app.core.auth import verify_internal_service_token
from app.schemas.risk import RiskScoreRequest, RiskScoreResponse
from app.services.risk_scorer import score_deployment_risk

router = APIRouter(
    prefix="/internal/v1/risk",
    tags=["Internal Risk"],
    dependencies=[Depends(verify_internal_service_token)],
)


@router.post("/score", response_model=RiskScoreResponse)
async def score(request: RiskScoreRequest) -> RiskScoreResponse:
    return score_deployment_risk(request)
