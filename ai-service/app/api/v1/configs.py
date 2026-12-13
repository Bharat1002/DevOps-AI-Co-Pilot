from fastapi import APIRouter, Depends

from app.core.auth import verify_internal_service_token
from app.schemas.configs import ConfigGenerateRequest, ConfigGenerateResponse
from app.services.config_generator import generate_config_draft

router = APIRouter(
    prefix="/internal/v1/configs",
    tags=["Config Generator"],
    dependencies=[Depends(verify_internal_service_token)],
)


@router.post("/generate", response_model=ConfigGenerateResponse)
async def generate_config(payload: ConfigGenerateRequest) -> ConfigGenerateResponse:
    return generate_config_draft(payload)
