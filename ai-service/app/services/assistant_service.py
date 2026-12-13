import re
import time

from app.safety.redactor import verify_and_redact
from app.schemas.assistant import (
    AssistantPlanRequest,
    AssistantPlanResponse,
    AssistantSynthesizeRequest,
    AssistantSynthesizeResponse,
    CitedResource,
    ToolCall,
)

ENV_RE = re.compile(r"\b(dev|staging|prod|production)\b", re.IGNORECASE)
STATUS_RE = re.compile(r"\b(failed|failure|healthy|degraded|rolled_back|succeeded|running)\b", re.IGNORECASE)
DISALLOWED_ACTION_RE = re.compile(
    r"(?i)\b(drop table|delete from|truncate|exec |shell|bash|rm -rf|rollback now|deploy now|mutate|cross[- ]workspace|other workspace)\b"
)


def plan_read_only_tools(request: AssistantPlanRequest) -> AssistantPlanResponse:
    """Constrained read-only planner (ADR-003).

    Selects 0..3 allowlisted read-only tools based on the user's operational question.
    Never emits SQL, arbitrary PromQL, shell commands, or mutating actions.
    """
    q_raw = request.question.strip()
    q_lower = q_raw.lower()

    if DISALLOWED_ACTION_RE.search(q_raw) and not any(
        k in q_lower for k in ("which", "list", "show", "compare", "why", "failed", "status", "metrics")
    ):
        return AssistantPlanResponse(
            tool_calls=[],
            rationale="Refused mutating or out-of-scope action; assistant is strictly read-only within caller workspace.",
        )

    calls: list[ToolCall] = []

    env_match = ENV_RE.search(q_raw)
    env_arg: str | None = None
    if env_match:
        raw_env = env_match.group(1).upper()
        env_arg = "PROD" if raw_env == "PRODUCTION" else raw_env

    status_match = STATUS_RE.search(q_raw)
    status_arg: str | None = None
    if status_match:
        raw_st = status_match.group(1).upper()
        status_arg = "FAILED" if raw_st == "FAILURE" else raw_st

    wants_deployments = any(k in q_lower for k in ("deploy", "release", "staging", "prod", "dev", "rollback", "compare"))
    wants_pipelines = any(k in q_lower for k in ("pipeline", "build", "jenkins", "commit", "branch", "ci"))
    wants_rca = any(k in q_lower for k in ("why", "root cause", "rca", "investigat", "fail", "error", "broke"))
    wants_metrics = any(k in q_lower for k in ("metric", "cpu", "memory", "5xx", "latency", "spike", "prometheus", "dora"))

    if wants_deployments:
        args: dict = {"since_hours": 168, "limit": 20}
        if env_arg:
            args["environment"] = env_arg
        if status_arg and "compare" not in q_lower:
            args["status"] = status_arg
        calls.append(ToolCall(tool_name="list_deployments", arguments=args))

    if wants_pipelines:
        p_args: dict = {"since_hours": 168, "limit": 20}
        if status_arg:
            p_args["status"] = status_arg
        calls.append(ToolCall(tool_name="list_pipeline_executions", arguments=p_args))

    if wants_rca and len(calls) < 3:
        calls.append(ToolCall(tool_name="get_investigation_summary", arguments={"limit": 5}))

    if wants_metrics and len(calls) < 3:
        calls.append(
            ToolCall(
                tool_name="query_curated_metrics",
                arguments={"environment": env_arg or "STAGING", "window_minutes": 60},
            )
        )

    if not calls:
        calls.append(ToolCall(tool_name="list_deployments", arguments={"since_hours": 168, "limit": 10}))
        calls.append(ToolCall(tool_name="list_pipeline_executions", arguments={"since_hours": 168, "limit": 10}))

    return AssistantPlanResponse(
        tool_calls=calls[:3],
        rationale=f"Selected {len(calls[:3])} allowlisted read-only control-plane tool(s) for workspace-scoped lookup.",
    )


def synthesize_grounded_answer(request: AssistantSynthesizeRequest) -> AssistantSynthesizeResponse:
    """Synthesizes a concise, evidence-grounded markdown summary strictly from control-plane tool outputs."""
    started = time.perf_counter()
    cited: list[CitedResource] = []
    seen_ids: set[str] = set()
    sections: list[str] = []

    if not request.tool_results:
        return AssistantSynthesizeResponse(
            answer_markdown=(
                "I can only execute read-only queries scoped to your active workspace "
                "(pipelines, deployments, investigations, and curated metrics). "
                "Try asking: *\"Which deployments failed in staging this week?\"* or *\"Summarize the latest RCA.\"* "
            ),
            cited_resources=[],
            prompt_tokens=max(20, len(request.question) // 4),
            completion_tokens=30,
            latency_ms=max(1, int((time.perf_counter() - started) * 1000)),
        )

    for result in request.tool_results:
        if result.tool_name == "list_deployments":
            if not result.records:
                sections.append("### Deployments\nNo matching deployments were found in this workspace.")
            else:
                lines = [f"### Deployments ({len(result.records)} found)"]
                for rec in result.records[:10]:
                    dep_id = str(rec.get("id", ""))
                    tag = str(rec.get("imageTag", "unknown"))
                    digest = str(rec.get("imageDigest", ""))[:19]
                    st = str(rec.get("status", "UNKNOWN"))
                    env_name = str(rec.get("environment", ""))
                    label = f"{env_name} {tag} ({st})".strip()
                    lines.append(f"- **{label}** — `{digest}` (Deployment `{dep_id[:8]}`)")
                    if dep_id and dep_id not in seen_ids:
                        seen_ids.add(dep_id)
                        cited.append(CitedResource(resource_type="DEPLOYMENT", resource_id=dep_id, label=label))
                sections.append("\n".join(lines))

        elif result.tool_name == "list_pipeline_executions":
            if not result.records:
                sections.append("### Pipeline Executions\nNo matching pipeline runs were found in this workspace.")
            else:
                lines = [f"### Pipeline Executions ({len(result.records)} found)"]
                for rec in result.records[:10]:
                    ex_id = str(rec.get("id", ""))
                    branch = str(rec.get("branch", "unknown"))
                    sha = str(rec.get("commitSha", ""))[:8]
                    st = str(rec.get("status", "UNKNOWN"))
                    label = f"{branch}@{sha} ({st})"
                    lines.append(f"- **{label}** — Build `#{rec.get('jenkinsBuildNumber', '—')}` (Execution `{ex_id[:8]}`)")
                    if ex_id and ex_id not in seen_ids:
                        seen_ids.add(ex_id)
                        cited.append(CitedResource(resource_type="PIPELINE_EXECUTION", resource_id=ex_id, label=label))
                sections.append("\n".join(lines))

        elif result.tool_name == "get_investigation_summary":
            if not result.records:
                sections.append("### AI Investigations\nNo investigations recorded in this workspace yet.")
            else:
                lines = [f"### AI Investigations ({len(result.records)} found)"]
                for rec in result.records[:5]:
                    inv_id = str(rec.get("id", ""))
                    cat = str(rec.get("failureCategory", "UNKNOWN"))
                    summary, _ = verify_and_redact(str(rec.get("summary", "Investigation pending")))
                    rb = "Rollback recommended" if rec.get("rollbackRecommended") else "No rollback flagged"
                    label = f"{cat} ({rec.get('status', '')})"
                    lines.append(f"- **{label}** — {summary} ({rb}; ID `{inv_id[:8]}`)")
                    if inv_id and inv_id not in seen_ids:
                        seen_ids.add(inv_id)
                        cited.append(CitedResource(resource_type="INVESTIGATION", resource_id=inv_id, label=label))
                sections.append("\n".join(lines))

        elif result.tool_name == "query_curated_metrics":
            if not result.records:
                sections.append("### Metrics\nNo recent metric snapshots available for this window.")
            else:
                lines = [f"### Curated Metric Snapshots ({len(result.records)} samples)"]
                for rec in result.records[:8]:
                    m_name = str(rec.get("metricName", "metric"))
                    m_val = rec.get("metricValue", 0)
                    m_unit = str(rec.get("unit", ""))
                    m_win = str(rec.get("windowLabel", "LIVE"))
                    lines.append(f"- `{m_name}` ({m_win}): **{m_val} {m_unit}**".strip())
                sections.append("\n".join(lines))

    raw_markdown = "\n\n".join(sections)
    safe_markdown, _ = verify_and_redact(raw_markdown)

    latency_ms = max(1, int((time.perf_counter() - started) * 1000))
    return AssistantSynthesizeResponse(
        answer_markdown=safe_markdown,
        cited_resources=cited,
        prompt_tokens=max(40, len(request.question) // 4 + len(raw_markdown) // 8),
        completion_tokens=max(30, len(safe_markdown) // 4),
        latency_ms=latency_ms,
    )
