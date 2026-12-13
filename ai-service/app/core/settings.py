from functools import lru_cache
from typing import Literal

from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """Runtime settings for the isolated AI service.

    Per ADR-002, this service intentionally holds ZERO database, GitHub, Jenkins,
    or Docker credentials.
    """

    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
    )

    service_name: str = "devops-ai-copilot-ai-service"
    service_version: str = "0.1.0"
    log_level: str = "INFO"

    internal_service_token: str = "dev-internal-service-token-change-me"
    ai_provider: Literal["mock", "openai", "gemini"] = "mock"
    ai_model_name: str = "gpt-4o-mini"
    openai_api_key: str = ""
    gemini_api_key: str = ""
    ai_daily_token_quota: int = 250_000
    llm_timeout_seconds: float = 25.0


@lru_cache(maxsize=1)
def get_settings() -> Settings:
    return Settings()
