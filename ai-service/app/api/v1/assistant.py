from fastapi import APIRouter, Depends

from app.core.auth import verify_internal_service_token
from app.schemas.assistant import (
    AssistantPlanRequest,
    AssistantPlanResponse,
    AssistantSynthesizeRequest,
    AssistantSynthesizeResponse,
)
from app.services.assistant_service import plan_read_only_tools, synthesize_grounded_answer

router = APIRouter(
    prefix="/internal/v1/assistant",
    tags=["Internal Assistant"],
    dependencies=[Depends(verify_internal_service_token)],
)


@router.post("/plan", response_model=AssistantPlanResponse)
async def plan(request: AssistantPlanRequest) -> AssistantPlanResponse:
    return plan_read_only_tools(request)


@router.post("/synthesize", response_model=AssistantSynthesizeResponse)
async def synthesize(request: AssistantSynthesizeRequest) -> AssistantSynthesizeResponse:
    return synthesize_grounded_answer(request)
