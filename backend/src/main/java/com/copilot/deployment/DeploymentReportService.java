package com.copilot.deployment;

import com.copilot.common.error.ApiException;
import com.copilot.common.web.CorrelationIdFilter;
import com.copilot.investigation.AiAnalysisEntity;
import com.copilot.investigation.AiAnalysisRepository;
import com.copilot.investigation.AiServiceClient;
import com.copilot.investigation.InvestigationEntity;
import com.copilot.investigation.InvestigationRepository;
import com.copilot.observability.MetricSnapshotEntity;
import com.copilot.observability.MetricSnapshotRepository;
import com.copilot.workspace.WorkspaceAuthorizationService;
import com.copilot.workspace.WorkspaceRole;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class DeploymentReportService {

    private static final Logger log = LoggerFactory.getLogger(DeploymentReportService.class);

    public record DeploymentReport(
            UUID deploymentId,
            UUID projectId,
            String environmentName,
            String imageRepository,
            String imageTag,
            String imageDigest,
            DeploymentStatus status,
            @Nullable Instant deployedAt,
            @Nullable Instant verifiedAt,
            Instant generatedAt,
            AiServiceClient.RiskScoreResponseDto riskAssessment,
            List<DeploymentHealthCheckEntity> healthChecks,
            List<MetricSnapshotEntity> metricSnapshots,
            @Nullable String investigationCategory,
            @Nullable String investigationSummary,
            boolean rollbackRecommended
    ) {}

    private final DeploymentRepository deploymentRepository;
    private final EnvironmentRepository environmentRepository;
    private final DeploymentHealthCheckRepository healthCheckRepository;
    private final MetricSnapshotRepository metricSnapshotRepository;
    private final InvestigationRepository investigationRepository;
    private final AiAnalysisRepository aiAnalysisRepository;
    private final AiServiceClient aiServiceClient;
    private final WorkspaceAuthorizationService authService;

    public DeploymentReportService(
            DeploymentRepository deploymentRepository,
            EnvironmentRepository environmentRepository,
            DeploymentHealthCheckRepository healthCheckRepository,
            MetricSnapshotRepository metricSnapshotRepository,
            InvestigationRepository investigationRepository,
            AiAnalysisRepository aiAnalysisRepository,
            AiServiceClient aiServiceClient,
            WorkspaceAuthorizationService authService
    ) {
        this.deploymentRepository = deploymentRepository;
        this.environmentRepository = environmentRepository;
        this.healthCheckRepository = healthCheckRepository;
        this.metricSnapshotRepository = metricSnapshotRepository;
        this.investigationRepository = investigationRepository;
        this.aiAnalysisRepository = aiAnalysisRepository;
        this.aiServiceClient = aiServiceClient;
        this.authService = authService;
    }

    @Transactional(readOnly = true)
    public AiServiceClient.RiskScoreResponseDto assessRisk(UUID deploymentId, UUID actorUserId) {
        DeploymentEntity deployment = deploymentRepository.findById(deploymentId)
                .orElseThrow(() -> ApiException.notFound("Deployment not found."));
        authService.requireRole(deployment.getWorkspaceId(), actorUserId, WorkspaceRole.VIEWER);
        EnvironmentEntity env = environmentRepository.findById(deployment.getEnvironmentId())
                .orElseThrow(() -> ApiException.notFound("Environment not found."));
        return computeRiskScore(deployment, env);
    }

    @Transactional(readOnly = true)
    public DeploymentReport generateReport(UUID deploymentId, UUID actorUserId) {
        DeploymentEntity deployment = deploymentRepository.findById(deploymentId)
                .orElseThrow(() -> ApiException.notFound("Deployment not found."));
        authService.requireRole(deployment.getWorkspaceId(), actorUserId, WorkspaceRole.VIEWER);

        EnvironmentEntity env = environmentRepository.findById(deployment.getEnvironmentId())
                .orElseThrow(() -> ApiException.notFound("Environment not found."));
        List<DeploymentHealthCheckEntity> healthChecks = healthCheckRepository
                .findByDeploymentIdOrderByCheckedAtDesc(deploymentId);
        List<MetricSnapshotEntity> snapshots = metricSnapshotRepository
                .findByDeploymentIdOrderByObservedAtDesc(deploymentId);

        InvestigationEntity latestInv = investigationRepository
                .findByDeploymentIdOrderByCreatedAtDesc(deploymentId)
                .stream()
                .findFirst()
                .orElse(null);

        String invCategory = latestInv != null ? latestInv.getFailureCategory() : null;
        boolean rollbackRecommended = latestInv != null && latestInv.isRollbackRecommended();
        String invSummary = null;
        if (latestInv != null) {
            AiAnalysisEntity analysis = aiAnalysisRepository
                    .findFirstByInvestigationIdOrderByCreatedAtDesc(latestInv.getId())
                    .orElse(null);
            if (analysis != null) {
                invSummary = String.valueOf(analysis.getStructuredJson().getOrDefault("summary", ""));
            }
        }

        AiServiceClient.RiskScoreResponseDto risk = computeRiskScore(deployment, env);

        return new DeploymentReport(
                deployment.getId(),
                deployment.getProjectId(),
                env.getName(),
                deployment.getImageRepository(),
                deployment.getImageTag(),
                deployment.getImageDigest(),
                deployment.getStatus(),
                deployment.getDeployedAt(),
                deployment.getVerifiedAt(),
                Instant.now(),
                risk,
                healthChecks,
                snapshots,
                invCategory,
                invSummary,
                rollbackRecommended
        );
    }

    public String renderMarkdown(DeploymentReport report) {
        StringBuilder md = new StringBuilder();
        md.append("# Deployment Report — ").append(report.environmentName()).append("\n\n");
        md.append("- **Deployment ID:** `").append(report.deploymentId()).append("`\n");
        md.append("- **Image:** `").append(report.imageRepository()).append(":").append(report.imageTag()).append("`\n");
        md.append("- **Immutable Digest:** `").append(report.imageDigest()).append("`\n");
        md.append("- **Status:** `").append(report.status()).append("`\n");
        md.append("- **Generated At:** ").append(report.generatedAt()).append("\n\n");

        md.append("## Stage A Risk Assessment\n");
        md.append("- **Score:** ").append(report.riskAssessment().risk_score()).append("/100 (`")
                .append(report.riskAssessment().risk_level()).append("`)\n");
        md.append("- **Recommendation:** ").append(report.riskAssessment().recommendation()).append("\n");
        for (var factor : report.riskAssessment().factors()) {
            md.append("  - **").append(factor.name()).append("** (+").append(factor.points()).append("): ")
                    .append(factor.explanation()).append("\n");
        }
        md.append("\n");

        if (report.investigationCategory() != null || report.investigationSummary() != null) {
            md.append("## AI Investigation Summary (AI Heuristic Assessment)\n");
            md.append("- **Category:** `").append(report.investigationCategory()).append("`\n");
            md.append("- **Rollback Recommended:** ").append(report.rollbackRecommended()).append("\n");
            if (report.investigationSummary() != null) {
                md.append("- **Summary:** ").append(report.investigationSummary()).append("\n");
            }
            md.append("\n");
        }

        md.append("## Health Checks (").append(report.healthChecks().size()).append(")\n");
        if (report.healthChecks().isEmpty()) {
            md.append("_No health probes recorded._\n\n");
        } else {
            for (var h : report.healthChecks()) {
                md.append("- `").append(h.getProbeUrl()).append("` — HTTP ")
                        .append(h.getHttpStatus()).append(", healthy=").append(h.isHealthy())
                        .append(", restarts=").append(h.getRestartCount()).append("\n");
            }
            md.append("\n");
        }

        md.append("## Prometheus Metric Snapshots (").append(report.metricSnapshots().size()).append(")\n");
        if (report.metricSnapshots().isEmpty()) {
            md.append("_No metric snapshots captured._\n");
        } else {
            for (var s : report.metricSnapshots()) {
                md.append("- `").append(s.getWindowLabel()).append("` **").append(s.getMetricName())
                        .append("**: ").append(s.getMetricValue()).append(" ")
                        .append(s.getUnit() != null ? s.getUnit() : "").append("\n");
            }
        }
        return md.toString();
    }

    private AiServiceClient.RiskScoreResponseDto computeRiskScore(DeploymentEntity deployment, EnvironmentEntity env) {
        List<DeploymentEntity> recent = deploymentRepository
                .findByProjectIdOrderByCreatedAtDesc(deployment.getProjectId(), PageRequest.of(0, 5))
                .getContent();
        long failedRecent = recent.stream()
                .filter(d -> d.getStatus() == DeploymentStatus.FAILED
                        || d.getStatus() == DeploymentStatus.DEGRADED
                        || d.getStatus() == DeploymentStatus.ROLLED_BACK)
                .count();
        double failureRate = recent.isEmpty() ? 0.0 : (double) failedRecent / recent.size();
        boolean hasConfigChanges = deployment.getImageTag().toLowerCase().contains("config")
                || deployment.getImageTag().toLowerCase().contains("cfg");

        var req = new AiServiceClient.RiskScoreRequestDto(
                4,
                120,
                failureRate,
                0.0,
                env.getName(),
                hasConfigChanges
        );

        try {
            return aiServiceClient.scoreRisk(
                    deployment.getWorkspaceId().toString(),
                    CorrelationIdFilter.currentCorrelationId(null),
                    req
            );
        } catch (Exception ex) {
            log.debug("AI risk scorer unavailable; computing deterministic local Stage A score: {}", ex.getMessage());
            int score = Math.min(100,
                    (int) Math.round(failureRate * 30)
                            + (hasConfigChanges ? 10 : 0)
                            + ("PROD".equals(env.getName()) ? 20 : "STAGING".equals(env.getName()) ? 5 : 0)
                            + 12);
            String level = score >= 85 ? "CRITICAL" : score >= 65 ? "HIGH" : score >= 35 ? "MEDIUM" : "LOW";
            return new AiServiceClient.RiskScoreResponseDto(
                    "STAGE_A_HEURISTIC",
                    score,
                    level,
                    List.of(new AiServiceClient.RiskFactorDto(
                            "Local Heuristic Baseline",
                            score,
                            "Computed from recent project failure rate and environment tier."
                    )),
                    "Monitor post-deploy health probes and Prometheus error rates."
            );
        }
    }
}
