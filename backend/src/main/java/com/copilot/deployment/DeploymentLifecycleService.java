package com.copilot.deployment;

import com.copilot.audit.AuditService;
import com.copilot.common.error.ApiException;
import com.copilot.common.web.PageResponse;
import com.copilot.investigation.EvidenceBundlerService;
import com.copilot.observability.PrometheusClientService;
import com.copilot.workspace.ProjectEntity;
import com.copilot.workspace.ProjectRepository;
import com.copilot.workspace.WorkspaceAuthorizationService;
import com.copilot.workspace.WorkspaceRole;
import io.micrometer.core.instrument.MeterRegistry;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class DeploymentLifecycleService {

    private static final Logger log = LoggerFactory.getLogger(DeploymentLifecycleService.class);
    private static final Set<String> VALID_ENV_NAMES = Set.of("DEV", "STAGING", "PROD");

    public record EnvironmentView(
            UUID id,
            UUID workspaceId,
            UUID projectId,
            String name,
            String targetType,
            Map<String, Object> targetConfig,
            boolean requiresApproval,
            Instant createdAt
    ) {}

    public record HealthCheckView(
            UUID id,
            String probeUrl,
            @Nullable Integer httpStatus,
            @Nullable Integer latencyMs,
            @Nullable String containerStatus,
            int restartCount,
            boolean healthy,
            @Nullable String errorExcerpt,
            Instant checkedAt
    ) {}

    public record DeploymentView(
            UUID id,
            UUID workspaceId,
            UUID projectId,
            UUID environmentId,
            @Nullable UUID executionId,
            String imageRepository,
            String imageTag,
            String imageDigest,
            @Nullable String containerId,
            DeploymentStatus status,
            @Nullable UUID rollbackOfId,
            @Nullable UUID initiatedByUserId,
            @Nullable Instant deployedAt,
            @Nullable Instant verifiedAt,
            Instant createdAt,
            List<HealthCheckView> healthChecks
    ) {}

    private final EnvironmentRepository environmentRepository;
    private final DeploymentRepository deploymentRepository;
    private final DeploymentHealthCheckRepository healthCheckRepository;
    private final ProjectRepository projectRepository;
    private final DeploymentAdapter deploymentAdapter;
    private final DeploymentHealthProber healthProber;
    private final PrometheusClientService prometheusClient;
    private final EvidenceBundlerService evidenceBundler;
    private final WorkspaceAuthorizationService authService;
    private final AuditService auditService;
    private final TransactionTemplate txTemplate;
    private final MeterRegistry meterRegistry;

    public DeploymentLifecycleService(
            EnvironmentRepository environmentRepository,
            DeploymentRepository deploymentRepository,
            DeploymentHealthCheckRepository healthCheckRepository,
            ProjectRepository projectRepository,
            DeploymentAdapter deploymentAdapter,
            DeploymentHealthProber healthProber,
            PrometheusClientService prometheusClient,
            EvidenceBundlerService evidenceBundler,
            WorkspaceAuthorizationService authService,
            AuditService auditService,
            PlatformTransactionManager txManager,
            MeterRegistry meterRegistry
    ) {
        this.environmentRepository = environmentRepository;
        this.deploymentRepository = deploymentRepository;
        this.healthCheckRepository = healthCheckRepository;
        this.projectRepository = projectRepository;
        this.deploymentAdapter = deploymentAdapter;
        this.healthProber = healthProber;
        this.prometheusClient = prometheusClient;
        this.evidenceBundler = evidenceBundler;
        this.authService = authService;
        this.auditService = auditService;
        this.txTemplate = new TransactionTemplate(txManager);
        this.meterRegistry = meterRegistry;
    }

    @Transactional(readOnly = true)
    public List<EnvironmentView> listEnvironments(UUID projectId, UUID actorUserId) {
        authService.requireProjectAccess(projectId, actorUserId, WorkspaceRole.VIEWER);
        return environmentRepository.findByProjectIdOrderByCreatedAtAsc(projectId).stream()
                .map(this::toEnvView)
                .toList();
    }

    @Transactional
    public EnvironmentView createEnvironment(
            UUID projectId,
            UUID actorUserId,
            String name,
            @Nullable Map<String, Object> targetConfig,
            boolean requiresApproval
    ) {
        ProjectEntity project = authService.requireProjectAccess(projectId, actorUserId, WorkspaceRole.DEVOPS_ENGINEER);
        String normalizedName = name.trim().toUpperCase(Locale.ROOT);
        if (!VALID_ENV_NAMES.contains(normalizedName)) {
            throw ApiException.badRequest("invalid-environment-name", "Environment name must be DEV, STAGING, or PROD.");
        }
        if (environmentRepository.existsByProjectIdAndNameIgnoreCase(projectId, normalizedName)) {
            throw ApiException.conflict("environment-exists", "Environment already exists: " + normalizedName);
        }

        EnvironmentEntity saved = environmentRepository.save(new EnvironmentEntity(
                project.getWorkspaceId(),
                projectId,
                normalizedName,
                "DOCKER",
                targetConfig != null ? Map.copyOf(targetConfig) : Map.of(),
                requiresApproval
        ));

        auditService.record(
                project.getWorkspaceId(),
                actorUserId,
                "ENVIRONMENT_CREATED",
                "ENVIRONMENT",
                saved.getId().toString(),
                AuditService.OUTCOME_SUCCESS,
                Map.of("name", normalizedName, "projectId", projectId.toString())
        );

        return toEnvView(saved);
    }

    @Transactional(readOnly = true)
    public PageResponse<DeploymentView> listDeployments(UUID projectId, UUID actorUserId, int page, int size) {
        authService.requireProjectAccess(projectId, actorUserId, WorkspaceRole.VIEWER);
        var result = deploymentRepository
                .findByProjectIdOrderByCreatedAtDesc(projectId, PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, 100)))
                .map(d -> toDeploymentView(d, List.of()));
        return PageResponse.from(result);
    }

    @Transactional(readOnly = true)
    public DeploymentView getDeployment(UUID deploymentId, UUID actorUserId) {
        DeploymentEntity deployment = deploymentRepository.findById(deploymentId)
                .orElseThrow(() -> ApiException.notFound("Deployment not found."));
        authService.requireRole(deployment.getWorkspaceId(), actorUserId, WorkspaceRole.VIEWER);
        List<HealthCheckView> checks = healthCheckRepository.findByDeploymentIdOrderByCheckedAtDesc(deploymentId).stream()
                .map(this::toHealthView)
                .toList();
        return toDeploymentView(deployment, checks);
    }

    public DeploymentView deployImage(
            UUID projectId,
            UUID environmentId,
            @Nullable UUID executionId,
            @Nullable UUID actorUserId,
            String imageRepository,
            String imageTag,
            String imageDigest,
            @Nullable Map<String, String> envOverrides,
            @Nullable UUID rollbackOfId
    ) {
        ProjectEntity project;
        if (actorUserId != null) {
            project = authService.requireProjectAccess(projectId, actorUserId, WorkspaceRole.DEVOPS_ENGINEER);
        } else {
            project = projectRepository.findById(projectId)
                    .orElseThrow(() -> ApiException.notFound("Project not found."));
        }

        EnvironmentEntity env = environmentRepository.findById(environmentId)
                .filter(e -> e.getProjectId().equals(projectId))
                .orElseThrow(() -> ApiException.notFound("Environment not found for project."));

        // Acquire single-active-deployment lock in DB (partial unique index uq_active_deployment_per_env)
        DeploymentEntity deployment;
        try {
            deployment = txTemplate.execute(status -> {
                DeploymentEntity entity = new DeploymentEntity(
                        project.getWorkspaceId(),
                        project.getId(),
                        env.getId(),
                        executionId,
                        imageRepository.trim(),
                        imageTag.trim(),
                        imageDigest.trim(),
                        rollbackOfId,
                        actorUserId
                );
                entity.transitionTo(DeploymentStatus.DEPLOYING, Instant.now());
                return deploymentRepository.saveAndFlush(entity);
            });
        } catch (DataIntegrityViolationException ex) {
            throw ApiException.conflict(
                    "deployment-in-progress",
                    "Another deployment or rollback is already active in environment " + env.getName()
            );
        }

        if (deployment == null) {
            throw new IllegalStateException("Failed to persist deployment record");
        }

        String containerName = "copilot-" + project.getSlug() + "-" + env.getName().toLowerCase(Locale.ROOT);
        prometheusClient.captureDeploymentSnapshots(
                project.getWorkspaceId(), project.getId(), deployment.getId(), containerName, "PRE_DEPLOY_15M");

        DeploymentAdapter.DeploySpec spec = buildDeploySpec(project, env, deployment, containerName, envOverrides);
        DeploymentAdapter.DeployResult deployResult;
        try {
            deployResult = deploymentAdapter.deploy(spec);
        } catch (Exception ex) {
            log.warn("Container deploy failed for deployment {}: {}", deployment.getId(), ex.getMessage());
            DeploymentEntity failed = markDeploymentFailed(deployment.getId(), null, ex.getMessage(), actorUserId);
            return toDeploymentView(failed, List.of());
        }

        // Transition DEPLOYING -> VERIFYING
        UUID deploymentId = deployment.getId();
        txTemplate.executeWithoutResult(status -> {
            DeploymentEntity fresh = deploymentRepository.findById(deploymentId).orElseThrow();
            fresh.setContainerId(deployResult.containerId());
            fresh.transitionTo(DeploymentStatus.VERIFYING, Instant.now());
            deploymentRepository.save(fresh);
        });

        // Probe HTTP /health + container restart count
        DeploymentHealthProber.ProbeSummary probeSummary = healthProber.verifyDeployment(
                deploymentId, deployResult.containerId(), deployResult.probeUrl());

        prometheusClient.captureDeploymentSnapshots(
                project.getWorkspaceId(), project.getId(), deploymentId, containerName, "POST_DEPLOY_15M");

        if (probeSummary.healthy()) {
            DeploymentEntity healthy = txTemplate.execute(status -> {
                Instant now = Instant.now();
                DeploymentEntity fresh = deploymentRepository.findById(deploymentId).orElseThrow();
                fresh.transitionTo(DeploymentStatus.HEALTHY, now);
                deploymentRepository.save(fresh);

                // Supersede prior healthy deployments in this environment (or mark rollbackOfId ROLLED_BACK)
                if (rollbackOfId != null) {
                    deploymentRepository.findById(rollbackOfId).ifPresent(replaced -> {
                        replaced.transitionTo(DeploymentStatus.ROLLED_BACK, now);
                        deploymentRepository.save(replaced);
                    });
                }
                List<DeploymentEntity> priorHealthy = deploymentRepository
                        .findByEnvironmentIdAndStatusOrderByCreatedAtDesc(env.getId(), DeploymentStatus.HEALTHY);
                for (DeploymentEntity prior : priorHealthy) {
                    if (!prior.getId().equals(deploymentId) && !prior.getId().equals(rollbackOfId)) {
                        prior.transitionTo(DeploymentStatus.SUPERSEDED, now);
                        deploymentRepository.save(prior);
                    }
                }

                auditService.record(
                        project.getWorkspaceId(),
                        actorUserId,
                        rollbackOfId != null ? "DEPLOYMENT_ROLLBACK_HEALTHY" : "DEPLOYMENT_HEALTHY",
                        "DEPLOYMENT",
                        deploymentId.toString(),
                        AuditService.OUTCOME_SUCCESS,
                        Map.of("environment", env.getName(), "imageDigest", fresh.getImageDigest())
                );
                return fresh;
            });
            meterRegistry.counter("copilot_deployments_total", "outcome", "HEALTHY").increment();
            return toDeploymentView(healthy, probeSummary.checks().stream().map(this::toHealthView).toList());
        } else {
            String containerLogs = "";
            try {
                containerLogs = deploymentAdapter.fetchContainerLogs(deployResult.containerId(), 200);
            } catch (Exception ex) {
                log.debug("Unable to fetch container logs for {}: {}", deployResult.containerId(), ex.getMessage());
            }
            DeploymentEntity failed = markDeploymentFailed(deploymentId, containerLogs, probeSummary.failureSummary(), actorUserId);
            return toDeploymentView(failed, probeSummary.checks().stream().map(this::toHealthView).toList());
        }
    }

    private DeploymentEntity markDeploymentFailed(
            UUID deploymentId,
            @Nullable String containerLogs,
            String failureSummary,
            @Nullable UUID actorUserId
    ) {
        DeploymentEntity failed = txTemplate.execute(status -> {
            DeploymentEntity fresh = deploymentRepository.findById(deploymentId).orElseThrow();
            fresh.transitionTo(DeploymentStatus.FAILED, Instant.now());
            fresh = deploymentRepository.save(fresh);

            auditService.record(
                    fresh.getWorkspaceId(),
                    actorUserId,
                    "DEPLOYMENT_FAILED",
                    "DEPLOYMENT",
                    deploymentId.toString(),
                    AuditService.OUTCOME_FAILURE,
                    Map.of("imageDigest", fresh.getImageDigest(), "reason", failureSummary)
            );
            evidenceBundler.bundleForFailedDeployment(fresh, containerLogs, failureSummary);
            return fresh;
        });
        meterRegistry.counter("copilot_deployments_total", "outcome", "FAILED").increment();
        return failed;
    }

    @SuppressWarnings("unchecked")
    private DeploymentAdapter.DeploySpec buildDeploySpec(
            ProjectEntity project,
            EnvironmentEntity env,
            DeploymentEntity deployment,
            String containerName,
            @Nullable Map<String, String> envOverrides
    ) {
        Map<String, Object> cfg = env.getTargetConfigJson();
        int containerPort = asInt(cfg.get("containerPort"), 3000);
        int hostPort = asInt(cfg.get("hostPort"), switch (env.getName()) {
            case "DEV" -> 3101;
            case "STAGING" -> 3102;
            default -> 3103;
        });
        String healthPath = cfg.get("healthPath") instanceof String s && !s.isBlank() ? s : "/health";

        Map<String, String> envVars = new LinkedHashMap<>();
        if (cfg.get("env") instanceof Map<?, ?> map) {
            map.forEach((k, v) -> {
                if (k != null && v != null) {
                    envVars.put(k.toString(), v.toString());
                }
            });
        }
        if (envOverrides != null) {
            envVars.putAll(envOverrides);
        }

        String imageRef = deployment.getImageDigest().startsWith("sha256:")
                ? deployment.getImageRepository() + "@" + deployment.getImageDigest()
                : deployment.getImageRepository() + ":" + deployment.getImageTag();

        return new DeploymentAdapter.DeploySpec(
                project.getWorkspaceId(),
                project.getId(),
                project.getSlug(),
                env.getName(),
                imageRef,
                containerName,
                containerPort,
                hostPort,
                healthPath,
                envVars
        );
    }

    private int asInt(@Nullable Object value, int defaultValue) {
        if (value instanceof Number n) return n.intValue();
        if (value instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) {}
        }
        return defaultValue;
    }

    private EnvironmentView toEnvView(EnvironmentEntity e) {
        return new EnvironmentView(
                e.getId(), e.getWorkspaceId(), e.getProjectId(), e.getName(),
                e.getTargetType(), e.getTargetConfigJson(), e.isRequiresApproval(), e.getCreatedAt()
        );
    }

    private HealthCheckView toHealthView(DeploymentHealthCheckEntity h) {
        return new HealthCheckView(
                h.getId(), h.getProbeUrl(), h.getHttpStatus(), h.getLatencyMs(),
                h.getContainerStatus(), h.getRestartCount(), h.isHealthy(), h.getErrorExcerpt(), h.getCheckedAt()
        );
    }

    private DeploymentView toDeploymentView(DeploymentEntity d, List<HealthCheckView> checks) {
        return new DeploymentView(
                d.getId(), d.getWorkspaceId(), d.getProjectId(), d.getEnvironmentId(), d.getExecutionId(),
                d.getImageRepository(), d.getImageTag(), d.getImageDigest(), d.getContainerId(), d.getStatus(),
                d.getRollbackOfId(), d.getInitiatedByUserId(), d.getDeployedAt(), d.getVerifiedAt(), d.getCreatedAt(),
                checks
        );
    }
}
