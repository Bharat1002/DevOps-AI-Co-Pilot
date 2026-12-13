from contextlib import asynccontextmanager
from uuid import uuid4

import structlog
from fastapi import FastAPI, Request, Response
from prometheus_fastapi_instrumentator import Instrumentator

from app.api.v1.assistant import router as assistant_router
from app.api.v1.configs import router as configs_router
from app.api.v1.investigations import router as investigations_router
from app.api.v1.risk import router as risk_router
from app.core.logging import configure_logging
from app.core.settings import get_settings

CORRELATION_ID_HEADER = "X-Correlation-Id"


@asynccontextmanager
async def lifespan(_app: FastAPI):
    settings = get_settings()
    configure_logging(settings.log_level)
    logger = structlog.get_logger(__name__)
    logger.info(
        "ai_service_starting",
        service=settings.service_name,
        version=settings.service_version,
        provider=settings.ai_provider,
    )
    yield
    logger.info("ai_service_stopping", service=settings.service_name)


def create_app() -> FastAPI:
    settings = get_settings()
    application = FastAPI(
        title="DevOps AI Co-Pilot AI Service",
        version=settings.service_version,
        description="Isolated, zero-credential AI investigation and assistant engine.",
        lifespan=lifespan,
    )

    @application.middleware("http")
    async def correlation_id_middleware(request: Request, call_next) -> Response:
        incoming = request.headers.get(CORRELATION_ID_HEADER)
        correlation_id = incoming.strip() if incoming and incoming.strip() else str(uuid4())
        structlog.contextvars.clear_contextvars()
        structlog.contextvars.bind_contextvars(
            correlation_id=correlation_id,
            path=request.url.path,
            method=request.method,
        )
        try:
            response = await call_next(request)
            response.headers[CORRELATION_ID_HEADER] = correlation_id
            return response
        finally:
            structlog.contextvars.clear_contextvars()

    @application.get("/health", tags=["Health"])
    async def health() -> dict[str, str]:
        return {
            "status": "ok",
            "service": settings.service_name,
            "version": settings.service_version,
            "provider": settings.ai_provider,
        }

    application.include_router(investigations_router)
    application.include_router(assistant_router)
    application.include_router(risk_router)
    application.include_router(configs_router)

    Instrumentator().instrument(application).expose(
        application,
        endpoint="/metrics",
        include_in_schema=False,
    )

    return application


app = create_app()
