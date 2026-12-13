import httpx

from app.providers.base import LLMCompletion, LLMProvider


class OpenAIProvider(LLMProvider):
    def __init__(self, api_key: str, model: str = "gpt-4o-mini", timeout_seconds: float = 25.0) -> None:
        self._api_key = api_key
        self._model = model
        self._timeout = timeout_seconds

    @property
    def provider_name(self) -> str:
        return "openai"

    @property
    def model_name(self) -> str:
        return self._model

    async def generate_json(
        self,
        system_prompt: str,
        user_prompt: str,
        correlation_id: str,
    ) -> LLMCompletion:
        if not self._api_key:
            raise RuntimeError("OPENAI_API_KEY is not configured")

        payload = {
            "model": self._model,
            "temperature": 0.1,
            "max_tokens": 1200,
            "response_format": {"type": "json_object"},
            "messages": [
                {"role": "system", "content": system_prompt},
                {"role": "user", "content": user_prompt},
            ],
        }
        headers = {
            "Authorization": f"Bearer {self._api_key}",
            "X-Correlation-Id": correlation_id,
        }
        async with httpx.AsyncClient(timeout=self._timeout) as client:
            resp = await client.post("https://api.openai.com/v1/chat/completions", json=payload, headers=headers)
            resp.raise_for_status()
            data = resp.json()

        text = data["choices"][0]["message"]["content"]
        usage = data.get("usage", {})
        prompt_tokens = int(usage.get("prompt_tokens", 0))
        completion_tokens = int(usage.get("completion_tokens", 0))
        cost = round((prompt_tokens * 0.00000015) + (completion_tokens * 0.0000006), 6)
        return LLMCompletion(
            raw_text=text,
            provider=self.provider_name,
            model=self._model,
            prompt_tokens=prompt_tokens,
            completion_tokens=completion_tokens,
            estimated_cost_usd=cost,
        )
