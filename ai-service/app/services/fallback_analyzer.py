import re
from dataclasses import dataclass

from app.schemas.rca import (
    EvidenceItemInput,
    FailureCategory,
    ProbableCause,
    RCAPayload,
    SeverityLevel,
    SuggestedFix,
)


@dataclass(frozen=True)
class HeuristicRule:
    category: FailureCategory
    severity: SeverityLevel
    rollback_recommended: bool
    pattern: re.Pattern[str]
    title: str
    explanation: str
    fix_title: str
    fix_steps: tuple[str, ...]
    patch_hint: str | None = None


HEURISTIC_RULES: list[HeuristicRule] = [
    HeuristicRule(
        category="RESOURCE_EXHAUSTION",
        severity="CRITICAL",
        rollback_recommended=True,
        pattern=re.compile(r"(?i)(OOMKilled|exit code 137|OutOfMemoryError|JavaScript heap out of memory|Cannot allocate memory)"),
        title="Container or runtime exhausted memory limits (OOMKilled / exit 137)",
        explanation="Observed explicit out-of-memory termination or exit code 137 in the runtime logs.",
        fix_title="Roll back release and investigate memory growth",
        fix_steps=(
            "Roll back to the last known healthy immutable sha256 image digest.",
            "Profile heap allocation / memory leak introduced in the failing commit.",
            "Verify container memory limit and JVM/Node heap caps match workload requirements.",
        ),
    ),
    HeuristicRule(
        category="CONFIGURATION_ERROR",
        severity="HIGH",
        rollback_recommended=True,
        pattern=re.compile(r"(?i)(Invalid APP_DB_URL|Missing required env|environment variable .* not set|configuration error|IllegalStateException: .*key|Bad configuration)"),
        title="Invalid or missing runtime environment configuration",
        explanation="Evidence indicates the service rejected an invalid or missing configuration parameter at startup or during health checks.",
        fix_title="Correct environment configuration or roll back to prior healthy release",
        fix_steps=(
            "Inspect environment target_config variables (e.g., APP_DB_URL and required secrets).",
            "Roll back to the previous verified healthy digest if the config schema changed in this release.",
            "Re-run deployment health verification after restoring valid configuration.",
        ),
        patch_hint="APP_DB_URL=postgres://db-host:5432/orders",
    ),
    HeuristicRule(
        category="DOCKER_BUILD_FAILURE",
        severity="HIGH",
        rollback_recommended=False,
        pattern=re.compile(r"(?i)(failed to solve|Dockerfile:\d+|COPY failed|pull access denied|manifest unknown|error building image)"),
        title="Docker image build failed",
        explanation="The container image build stage failed while resolving a base image, copying artifacts, or executing a RUN instruction.",
        fix_title="Fix Dockerfile instruction and verify base image reference",
        fix_steps=(
            "Verify the base image tag/digest exists and is reachable from the build host.",
            "Check COPY/ADD source paths relative to the Docker build context.",
            "Run `docker build` locally and lint with Hadolint before re-triggering CI.",
        ),
    ),
    HeuristicRule(
        category="DEPENDENCY_RESOLUTION_FAILURE",
        severity="MEDIUM",
        rollback_recommended=False,
        pattern=re.compile(r"(?i)(Could not resolve dependencies|Could not find artifact|ETARGET|No matching version found|404 Not Found - GET https://registry|ModuleNotFoundError|Cannot find package)"),
        title="Package or artifact dependency resolution failed",
        explanation="The build tool could not resolve a declared package version from the configured artifact registry.",
        fix_title="Pin a valid dependency version in the project manifest",
        fix_steps=(
            "Inspect the failing dependency coordinate in pom.xml / package.json / pyproject.toml.",
            "Replace the non-existent or yanked version with a verified published release.",
            "Re-run the pipeline and verify lockfile integrity.",
        ),
    ),
    HeuristicRule(
        category="BUILD_COMPILATION_ERROR",
        severity="MEDIUM",
        rollback_recommended=False,
        pattern=re.compile(r"(?i)(COMPILATION ERROR|cannot find symbol|SyntaxError|TS\d{4}:|javac|error: incompatible types)"),
        title="Source compilation or type-check error",
        explanation="The compiler or type checker reported syntax or symbol errors during the build stage.",
        fix_title="Fix compilation errors in the offending commit",
        fix_steps=(
            "Review the compiler file path and line number cited in the build log.",
            "Run the local build/typecheck command to confirm a clean compile before pushing.",
        ),
    ),
    HeuristicRule(
        category="TEST_FAILURE",
        severity="MEDIUM",
        rollback_recommended=False,
        pattern=re.compile(r"(?i)(AssertionError|AssertionFailedError|Tests run:.*Failures: [1-9]|not ok \d+|FAIL\s+tests/|SIMULATE_UNIT_TEST_FAILURE|expected .* to equal|Expected:.*Actual:)"),
        title="Automated test suite assertion failure",
        explanation="One or more automated tests failed assertions during the CI test stage.",
        fix_title="Inspect failing test case and fix regression",
        fix_steps=(
            "Reproduce the failing test locally using the project test runner.",
            "Verify whether the regression is in production code or an outdated test expectation.",
            "Push the fix and re-run the pipeline.",
        ),
    ),
    HeuristicRule(
        category="NETWORK_CONNECTIVITY",
        severity="HIGH",
        rollback_recommended=True,
        pattern=re.compile(r"(?i)(Connection refused|ECONNREFUSED|ETIMEDOUT|UnknownHostException|Name or service not known|dial tcp .* i/o timeout)"),
        title="Upstream network or database connectivity failure",
        explanation="The service failed to establish a network connection to a required dependency.",
        fix_title="Verify service network attachment, DNS name, and target port",
        fix_steps=(
            "Confirm the container is attached to the expected Docker network and target service is healthy.",
            "Check firewall/security-group rules and connection string host/port values.",
        ),
    ),
    HeuristicRule(
        category="HEALTH_CHECK_FAILURE",
        severity="HIGH",
        rollback_recommended=True,
        pattern=re.compile(r"(?i)(HTTP 503|HTTP 500|status.*DOWN|health check failed|Probe .* healthy=false|readiness probe failed)"),
        title="Post-deployment HTTP health check failed",
        explanation="Health probes against the newly deployed container returned non-2xx responses or timed out.",
        fix_title="Roll back to last known healthy digest and inspect startup logs",
        fix_steps=(
            "Approve rollback to the last verified healthy sha256 image digest.",
            "Inspect container stdout/stderr and /health diagnostics for failing dependency checks.",
        ),
    ),
    HeuristicRule(
        category="DEPLOYMENT_FAILURE",
        severity="HIGH",
        rollback_recommended=True,
        pattern=re.compile(r"(?i)(Container is not running|CrashLoopBackOff|restarts=[1-9]|Container inspection failed|Error response from daemon)"),
        title="Container failed to start or entered crash loop",
        explanation="The target runtime container exited unexpectedly or failed during container start.",
        fix_title="Roll back release and check container entrypoint/runtime errors",
        fix_steps=(
            "Roll back to the last verified healthy digest.",
            "Inspect container exit code and startup logs via the control plane.",
        ),
    ),
]


def analyze_with_rules(
    subject_type: str,
    evidence: list[EvidenceItemInput],
    fallback_reason: str | None = None,
) -> RCAPayload:
    """Deterministic, evidence-cited rule-based RCA classifier (ADR-009)."""
    default_ids = [item.evidence_id for item in evidence[:2]]

    for rule in HEURISTIC_RULES:
        matched_ids = [item.evidence_id for item in evidence if rule.pattern.search(item.excerpt)]
        if matched_ids:
            rollback = rule.rollback_recommended if subject_type == "DEPLOYMENT" else (
                rule.rollback_recommended and rule.category in {"RESOURCE_EXHAUSTION", "CONFIGURATION_ERROR"}
            )
            limitations = [
                "AI Heuristic Assessment generated by deterministic rule-based fallback analyzer.",
            ]
            if fallback_reason:
                limitations.append(f"Fallback trigger: {fallback_reason}")

            return RCAPayload(
                summary=f"{rule.title} (matched across {', '.join(matched_ids)}).",
                failure_category=rule.category,
                severity=rule.severity,
                rollback_recommended=rollback,
                probable_causes=[
                    ProbableCause(
                        title=rule.title,
                        explanation=rule.explanation,
                        confidence=0.82,
                        evidence_ids=matched_ids,
                    )
                ],
                suggested_fixes=[
                    SuggestedFix(
                        title=rule.fix_title,
                        steps=list(rule.fix_steps),
                        patch_hint=rule.patch_hint,
                    )
                ],
                limitations=limitations,
            )

    limitations = [
        "No high-confidence failure signature matched the provided excerpts.",
        "Review full gzipped build/container logs for additional context.",
    ]
    if fallback_reason:
        limitations.append(f"Fallback trigger: {fallback_reason}")

    return RCAPayload(
        summary="Failure detected but root cause could not be classified unambiguously from available excerpts.",
        failure_category="UNKNOWN",
        severity="MEDIUM",
        rollback_recommended=subject_type == "DEPLOYMENT",
        probable_causes=[
            ProbableCause(
                title="Unclassified failure in provided evidence",
                explanation="The evidence excerpts do not match a known deterministic failure pattern.",
                confidence=0.40,
                evidence_ids=default_ids,
            )
        ],
        suggested_fixes=[
            SuggestedFix(
                title="Inspect full execution and container logs",
                steps=[
                    "Download the complete build or container log artifact.",
                    "Compare commit diff and environment configuration against the prior healthy release.",
                ],
                patch_hint=None,
            )
        ],
        limitations=limitations,
    )
