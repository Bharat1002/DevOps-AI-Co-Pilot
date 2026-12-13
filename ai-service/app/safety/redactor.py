import re

from app.core.metrics import ai_redaction_leak_caught_total

ANSI_ESCAPE_RE = re.compile(r"\x1b\[[;\d]*[ -/]*[@-~]")

REDACTION_RULES: list[tuple[re.Pattern[str], str]] = [
    (
        re.compile(r"-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----"),
        "[REDACTED:PRIVATE_KEY]",
    ),
    (
        re.compile(
            r"\b(postgres(?:ql)?|mysql|mariadb|mongodb(?:\+srv)?|redis|rediss|valkey|amqp)://[^\s:@/]+:[^\s@/]+@[^\s\"'<>]+",
            re.IGNORECASE,
        ),
        r"\1://[REDACTED:CONNECTION_URI]",
    ),
    (
        re.compile(r"\b(AKIA|ASIA)[0-9A-Z]{16}\b"),
        "[REDACTED:AWS_KEY]",
    ),
    (
        re.compile(r"\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{20,}\b"),
        "[REDACTED:GITHUB_TOKEN]",
    ),
    (
        re.compile(r"\bgithub_pat_[A-Za-z0-9_]{20,}\b"),
        "[REDACTED:GITHUB_TOKEN]",
    ),
    (
        re.compile(r"\bsk-(?:proj-|live-|test-)?[A-Za-z0-9_-]{20,}\b"),
        "[REDACTED:LLM_API_KEY]",
    ),
    (
        re.compile(r"\bAIza[0-9A-Za-z_-]{35}\b"),
        "[REDACTED:LLM_API_KEY]",
    ),
    (
        re.compile(r"\beyJ[A-Za-z0-9_-]{8,}\.eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\b"),
        "[REDACTED:JWT]",
    ),
    (
        re.compile(r"(?i)(Authorization[ \t]*:[ \t]*)(?:Bearer|Basic|Token)[ \t]+[A-Za-z0-9._~+/=-]+"),
        r"\1[REDACTED:AUTH_HEADER]",
    ),
    (
        re.compile(
            r"(?i)(\b[A-Z0-9_]*(?:PASSWORD|PASSWD|SECRET|API_KEY|APIKEY|ACCESS_TOKEN|AUTH_TOKEN|PRIVATE_KEY|SIGNING_KEY)[A-Z0-9_]*\b[ \t]*[:=][ \t]*)(?!\[REDACTED:)(?:\"[^\"]*\"|'[^']*'|[^\s,;\"']+)"
        ),
        r"\1[REDACTED:SECRET_VALUE]",
    ),
]


def strip_ansi(text: str) -> str:
    return ANSI_ESCAPE_RE.sub("", text)


def verify_and_redact(text: str) -> tuple[str, int]:
    """Runs Layer 2 secret redaction verification before LLM submission.

    Returns (redacted_text, leaks_caught_count). Increments Prometheus counter
    whenever any unredacted secret slipped past Layer 1.
    """
    sanitized = strip_ansi(text)
    leaks_caught = 0
    for pattern, replacement in REDACTION_RULES:
        sanitized, count = pattern.subn(replacement, sanitized)
        leaks_caught += count

    if leaks_caught > 0:
        ai_redaction_leak_caught_total.inc(leaks_caught)

    return sanitized, leaks_caught


def contains_unredacted_secret(text: str) -> bool:
    return any(pattern.search(text) is not None for pattern, _ in REDACTION_RULES)
