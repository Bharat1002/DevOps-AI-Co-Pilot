from fastapi import APIRouter, Depends, Header

from app.core.auth import verify_internal_service_token
from app.core.settings import get_settings
from app.providers.factory import build_llm_provider
from app.schemas.rca import AnalyzeInvestigationRequest, AnalyzeInvestigationResponse
from app.services.rca_orchestrator import RCAOrchestrator

router = APIRouter(
    prefix="/internal/v1/investigations",
    tags=["Internal Investigations"],
    dependencies=[Depends(verify_internal_service_token)],
)


@router.post("/analyze", response_model=AnalyzeInvestigationResponse)
async def analyze_investigation(
    request: AnalyzeInvestigationRequest,
    x_correlation_id: str | None = Header(default=None, alias="X-Correlation-Id"),
) -> AnalyzeInvestigationResponse:
    provider = build_llm_provider(get_settings())
    orchestrator = RCAOrchestrator(provider)
    return await orchestrator.analyze(request, correlation_id=x_correlation_id or request.investigation_id)
