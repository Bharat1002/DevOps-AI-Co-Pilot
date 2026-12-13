package com.copilot.observability;

import com.copilot.deployment.DeploymentEntity;
import com.copilot.deployment.DeploymentRepository;
import com.copilot.deployment.DeploymentStatus;
import com.copilot.investigation.InvestigationRepository;
import com.copilot.pipeline.PipelineExecutionEntity;
import com.copilot.pipeline.PipelineExecutionRepository;
import com.copilot.workspace.ProjectEntity;
import com.copilot.workspace.WorkspaceAuthorizationService;
import com.copilot.workspace.WorkspaceRole;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class DoraMetricsService {

    public record DoraMetricsResponse(
            UUID projectId,
            int windowDays,
            long totalDeployments,
            long healthyDeployments,
            long failedOrDegradedDeployments,
            double deploymentFrequencyPerDay,
            double changeFailureRatePercent,
            double meanLeadTimeSeconds,
            double meanTimeToRecoverySeconds
    ) {}

    public record MetricsSummaryResponse(
            UUID projectId,
            long totalDeployments,
            long activeInvestigations,
            List<MetricSnapshotView> recentSnapshots
    ) {}

    public record MetricSnapshotView(
            UUID id,
            String metricName,
            double metricValue,
            String unit,
            String windowLabel,
            Instant observedAt
    ) {}

    private final DeploymentRepository deploymentRepository;
    private final PipelineExecutionRepository executionRepository;
    private final MetricSnapshotRepository snapshotRepository;
    private final InvestigationRepository investigationRepository;
    private final WorkspaceAuthorizationService authService;

    public DoraMetricsService(
            DeploymentRepository deploymentRepository,
            PipelineExecutionRepository executionRepository,
            MetricSnapshotRepository snapshotRepository,
            InvestigationRepository investigationRepository,
            WorkspaceAuthorizationService authService
    ) {
        this.deploymentRepository = deploymentRepository;
        this.executionRepository = executionRepository;
        this.snapshotRepository = snapshotRepository;
        this.investigationRepository = investigationRepository;
        this.authService = authService;
    }

    @Transactional(readOnly = true)
    public DoraMetricsResponse calculateDora(UUID projectId, UUID actorUserId, int days) {
        authService.requireProjectAccess(projectId, actorUserId, WorkspaceRole.VIEWER);
        int windowDays = Math.clamp(days, 1, 365);
        Instant since = Instant.now().minus(windowDays, ChronoUnit.DAYS);

        List<DeploymentEntity> deployments = deploymentRepository
                .findByProjectIdOrderByCreatedAtDesc(projectId, PageRequest.of(0, 500))
                .getContent()
                .stream()
                .filter(d -> !d.getCreatedAt().isBefore(since))
                .sorted(Comparator.comparing(DeploymentEntity::getCreatedAt))
                .toList();

        long total = deployments.size();
        long healthy = deployments.stream()
                .filter(d -> d.getStatus() == DeploymentStatus.HEALTHY || d.getStatus() == DeploymentStatus.SUPERSEDED)
                .count();
        long failed = deployments.stream()
                .filter(d -> d.getStatus() == DeploymentStatus.FAILED
                        || d.getStatus() == DeploymentStatus.DEGRADED
                        || d.getStatus() == DeploymentStatus.ROLLED_BACK)
                .count();

        double deployFreq = total == 0 ? 0.0 : round2((double) total / windowDays);
        double cfr = total == 0 ? 0.0 : round2(((double) failed / total) * 100.0);

        // Lead time: pipeline execution created_at -> deployment verified_at
        List<Long> leadTimesSec = deployments.stream()
                .filter(d -> d.getVerifiedAt() != null)
                .map(d -> {
                    Instant start = d.getCreatedAt();
                    if (d.getExecutionId() != null) {
                        PipelineExecutionEntity exec = executionRepository.findById(d.getExecutionId()).orElse(null);
                        if (exec != null) {
                            start = exec.getCreatedAt();
                        }
                    }
                    return Math.max(0L, Duration.between(start, d.getVerifiedAt()).getSeconds());
                })
                .toList();
        double meanLeadTime = leadTimesSec.isEmpty() ? 0.0
                : round2(leadTimesSec.stream().mapToLong(Long::longValue).average().orElse(0.0));

        // MTTR: failed/degraded/rolled_back deploy -> next verified HEALTHY/SUPERSEDED deploy in same environment
        Map<UUID, List<DeploymentEntity>> byEnv = deployments.stream()
                .collect(Collectors.groupingBy(DeploymentEntity::getEnvironmentId));
        long recoverySumSec = 0;
        long recoveryCount = 0;
        for (List<DeploymentEntity> envDeploys : byEnv.values()) {
            Instant incidentStart = null;
            for (DeploymentEntity d : envDeploys) {
                boolean isFailure = d.getStatus() == DeploymentStatus.FAILED
                        || d.getStatus() == DeploymentStatus.DEGRADED
                        || d.getStatus() == DeploymentStatus.ROLLED_BACK;
                boolean isHealthy = (d.getStatus() == DeploymentStatus.HEALTHY
                        || d.getStatus() == DeploymentStatus.SUPERSEDED) && d.getVerifiedAt() != null;
                if (isFailure && incidentStart == null) {
                    incidentStart = d.getCreatedAt();
                } else if (isHealthy && incidentStart != null) {
                    recoverySumSec += Math.max(0L, Duration.between(incidentStart, d.getVerifiedAt()).getSeconds());
                    recoveryCount++;
                    incidentStart = null;
                }
            }
        }
        double mttr = recoveryCount == 0 ? 0.0 : round2((double) recoverySumSec / recoveryCount);

        return new DoraMetricsResponse(projectId, windowDays, total, healthy, failed, deployFreq, cfr, meanLeadTime, mttr);
    }

    @Transactional(readOnly = true)
    public MetricsSummaryResponse summary(UUID projectId, UUID actorUserId) {
        ProjectEntity project = authService.requireProjectAccess(projectId, actorUserId, WorkspaceRole.VIEWER);
        long totalDeploys = deploymentRepository
                .findByProjectIdOrderByCreatedAtDesc(projectId, PageRequest.of(0, 1))
                .getTotalElements();
        long totalInvestigations = investigationRepository
                .findByProject(project.getWorkspaceId(), projectId, PageRequest.of(0, 1))
                .getTotalElements();
        List<MetricSnapshotView> snapshots = snapshotRepository
                .findTop50ByProjectIdOrderByObservedAtDesc(projectId)
                .stream()
                .map(s -> new MetricSnapshotView(
                        s.getId(), s.getMetricName(), s.getMetricValue(),
                        s.getUnit() != null ? s.getUnit() : "", s.getWindowLabel(), s.getObservedAt()))
                .toList();
        return new MetricsSummaryResponse(projectId, totalDeploys, totalInvestigations, snapshots);
    }

    private double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
