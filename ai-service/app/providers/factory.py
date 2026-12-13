from app.core.settings import Settings
from app.providers.base import LLMProvider
from app.providers.gemini_provider import GeminiProvider
from app.providers.mock_provider import MockLLMProvider
from app.providers.openai_provider import OpenAIProvider


def build_llm_provider(settings: Settings) -> LLMProvider:
    if settings.ai_provider == "openai":
        return OpenAIProvider(
            api_key=settings.openai_api_key,
            model=settings.ai_model_name,
            timeout_seconds=settings.llm_timeout_seconds,
        )
    if settings.ai_provider == "gemini":
        return GeminiProvider(
            api_key=settings.gemini_api_key,
            model=settings.ai_model_name,
            timeout_seconds=settings.llm_timeout_seconds,
        )
    return MockLLMProvider(model=settings.ai_model_name or "mock-rca-v1")
