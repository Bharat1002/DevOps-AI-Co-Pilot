from app.schemas.risk import RiskFactor, RiskLevel, RiskScoreRequest, RiskScoreResponse


def score_deployment_risk(request: RiskScoreRequest) -> RiskScoreResponse:
    """Stage A transparent weighted heuristic deployment risk scorer (Section 8.4)."""
    factors: list[RiskFactor] = []

    # 1. Commit breadth (files changed): up to 20 points
    file_points = min(20, request.files_changed * 2)
    if file_points > 0:
        factors.append(
            RiskFactor(
                name="Commit File Breadth",
                points=file_points,
                explanation=f"{request.files_changed} file(s) modified in this change.",
            )
        )

    # 2. Diff line churn: up to 20 points
    churn_points = min(20, request.lines_changed // 25)
    if churn_points > 0:
        factors.append(
            RiskFactor(
                name="Diff Line Churn",
                points=churn_points,
                explanation=f"{request.lines_changed} lines added/removed.",
            )
        )

    # 3. Recent branch failure rate (last 5 runs): up to 30 points
    failure_points = min(30, int(round(request.recent_branch_failure_rate * 30)))
    if failure_points > 0:
        pct = int(round(request.recent_branch_failure_rate * 100))
        factors.append(
            RiskFactor(
                name="Recent Branch Failure Streak",
                points=failure_points,
                explanation=f"{pct}% failure rate across recent runs on this branch.",
            )
        )

    # 4. Build duration delta vs 14-day median: up to 10 points
    duration_points = 0
    if request.build_duration_delta_percent > 20.0:
        duration_points = min(10, int((request.build_duration_delta_percent - 20.0) // 10) + 2)
        factors.append(
            RiskFactor(
                name="Build Duration Regression",
                points=duration_points,
                explanation=f"Build duration increased by {request.build_duration_delta_percent:.1f}% vs baseline.",
            )
        )

    # 5. Configuration / infra manifest changes: +10 points
    config_points = 10 if request.has_config_changes else 0
    if config_points > 0:
        factors.append(
            RiskFactor(
                name="Configuration / Manifest Change",
                points=config_points,
                explanation="Deployment touches environment config, Dockerfile, or pipeline manifests.",
            )
        )

    base_score = file_points + churn_points + failure_points + duration_points + config_points

    # 6. Environment criticality multiplier
    env_bonus = 0
    if request.environment == "PROD":
        env_bonus = min(20, max(10, int(round(base_score * 0.25))))
        factors.append(
            RiskFactor(
                name="Production Target Criticality",
                points=env_bonus,
                explanation="Target environment is PROD; elevated blast-radius weighting applied.",
            )
        )
    elif request.environment == "STAGING":
        env_bonus = 5
        factors.append(
            RiskFactor(
                name="Staging Environment Weight",
                points=env_bonus,
                explanation="Pre-production verification environment.",
            )
        )

    total = min(100, base_score + env_bonus)

    level: RiskLevel
    if total >= 85:
        level = "CRITICAL"
        recommendation = "Hold deployment; require senior DevOps review and canary/rollback plan ready."
    elif total >= 65:
        level = "HIGH"
        recommendation = "Verify staging health probes and prepare verified prior sha256 rollback digest."
    elif total >= 35:
        level = "MEDIUM"
        recommendation = "Monitor post-deploy health checks and Prometheus 5xx metrics closely."
    else:
        level = "LOW"
        recommendation = "Low heuristic risk; proceed with standard automated health verification."

    return RiskScoreResponse(
        risk_score=total,
        risk_level=level,
        factors=factors,
        recommendation=recommendation,
    )
