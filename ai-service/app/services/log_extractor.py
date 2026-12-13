import re

MAX_BUNDLE_BYTES = 16_384

PROGRESS_NOISE_RE = re.compile(
    r"(?:Downloading \[=+>*\s*\]|Extracting \[=+>*\s*\]|\r|^\s*Progress:\s*\d+%)",
    re.IGNORECASE,
)

ANCHOR_RE = re.compile(
    r"(?i)(ERROR|FATAL|Exception|Caused by:|FAILED|OOMKilled|exit code|AssertionError|"
    r"Connection refused|ECONNREFUSED|503|DOWN|Cannot find module|Could not resolve|"
    r"Compilation failure|SyntaxError|Invalid APP_DB_URL|CrashLoopBackOff|out of memory)"
)


def normalize_and_window_excerpt(text: str, max_bytes: int = MAX_BUNDLE_BYTES) -> str:
    """Strips progress bar noise and preserves header + +/-40 lines around error anchors + tail."""
    cleaned_lines = [
        line for line in text.splitlines()
        if line.strip() and not PROGRESS_NOISE_RE.search(line)
    ]
    joined = "\n".join(cleaned_lines)
    if len(joined.encode("utf-8")) <= max_bytes:
        return joined

    selected_indices: set[int] = set()
    total = len(cleaned_lines)

    for i in range(min(30, total)):
        selected_indices.add(i)

    for i, line in enumerate(cleaned_lines):
        if ANCHOR_RE.search(line):
            for j in range(max(0, i - 40), min(total, i + 41)):
                selected_indices.add(j)

    for i in range(max(0, total - 80), total):
        selected_indices.add(i)

    out_lines: list[str] = []
    used_bytes = 0
    prev = -1
    for idx in sorted(selected_indices):
        if prev != -1 and idx > prev + 1:
            marker = f"... [{idx - prev - 1} lines omitted] ..."
            out_lines.append(marker)
            used_bytes += len(marker.encode("utf-8")) + 1
        line = cleaned_lines[idx]
        line_bytes = len(line.encode("utf-8")) + 1
        if used_bytes + line_bytes > max_bytes:
            break
        out_lines.append(line)
        used_bytes += line_bytes
        prev = idx

    return "\n".join(out_lines)
