from prometheus_client import Counter, Histogram

ai_requests_total = Counter(
    "ai_requests_total",
    "Total AI service analysis requests",
    ["endpoint", "provider", "mode", "outcome"],
)

ai_request_duration_seconds = Histogram(
    "ai_request_duration_seconds",
    "AI service analysis duration in seconds",
    ["endpoint", "provider"],
)

ai_tokens_total = Counter(
    "ai_tokens_total",
    "Total LLM tokens consumed",
    ["provider", "model", "direction"],
)

ai_estimated_cost_usd_total = Counter(
    "ai_estimated_cost_usd_total",
    "Total estimated USD cost for LLM requests",
    ["provider", "model"],
)

ai_fallback_total = Counter(
    "ai_fallback_total",
    "Total times AI service fell back to deterministic rule-based analysis",
    ["reason"],
)

ai_citation_validation_failures_total = Counter(
    "ai_citation_validation_failures_total",
    "Total LLM outputs failing citation referential integrity checks",
    ["stage"],
)

ai_redaction_leak_caught_total = Counter(
    "ai_redaction_leak_caught_total",
    "Total unredacted secret matches caught at Layer 2 before LLM invocation",
)
