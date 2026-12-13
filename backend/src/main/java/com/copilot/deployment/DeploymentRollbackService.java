package com.copilot.deployment;

import com.copilot.common.error.ApiException;
import com.copilot.common.idempotency.IdempotencyService;
import com.copilot.workspace.WorkspaceAuthorizationService;
import com.copilot.workspace.WorkspaceRole;
import io.micrometer.core.instrument.MeterRegistry;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Approval-gated one-click rollback service (Section 5.2, 7.2, M7).
 * Enforces DEVOPS_ENGINEER/ADMIN RBAC, explicit human confirmation token,
 * immutable sha256 digest target verification, and Idempotency-Key protection.
 */
@Service
public class DeploymentRollbackService {

    private final DeploymentRepository deploymentRepository;
    private final DeploymentLifecycleService lifecycleService;
    private final WorkspaceAuthorizationService authService;
    private final IdempotencyService idempotencyService;
    private final MeterRegistry meterRegistry;

    public DeploymentRollbackService(
            DeploymentRepository deploymentRepository,
            DeploymentLifecycleService lifecycleService,
            WorkspaceAuthorizationService authService,
            IdempotencyService idempotencyService,
            MeterRegistry meterRegistry
    ) {
        this.deploymentRepository = deploymentRepository;
        this.lifecycleService = lifecycleService;
        this.authService = authService;
        this.idempotencyService = idempotencyService;
        this.meterRegistry = meterRegistry;
    }

    @Transactional(readOnly = true)
    public List<DeploymentLifecycleService.DeploymentView> listRollbackCandidates(UUID deploymentId, UUID actorUserId) {
        DeploymentEntity current = deploymentRepository.findById(deploymentId)
                .orElseThrow(() -> ApiException.notFound("Deployment not found."));
        authService.requireRole(current.getWorkspaceId(), actorUserId, WorkspaceRole.VIEWER);

        List<DeploymentEntity> candidates = new java.util.ArrayList<>();
        candidates.addAll(deploymentRepository.findByEnvironmentIdAndStatusOrderByCreatedAtDesc(
                current.getEnvironmentId(), DeploymentStatus.HEALTHY));
        candidates.addAll(deploymentRepository.findByEnvironmentIdAndStatusOrderByCreatedAtDesc(
                current.getEnvironmentId(), DeploymentStatus.SUPERSEDED));

        return candidates.stream()
                .filter(d -> !d.getId().equals(deploymentId) && d.getVerifiedAt() != null)
                .map(d -> new DeploymentLifecycleService.DeploymentView(
                        d.getId(), d.getWorkspaceId(), d.getProjectId(), d.getEnvironmentId(), d.getExecutionId(),
                        d.getImageRepository(), d.getImageTag(), d.getImageDigest(), d.getContainerId(), d.getStatus(),
                        d.getRollbackOfId(), d.getInitiatedByUserId(), d.getDeployedAt(), d.getVerifiedAt(),
                        d.getCreatedAt(), List.of()))
                .toList();
    }

    public DeploymentLifecycleService.DeploymentView executeRollback(
            UUID currentDeploymentId,
            UUID targetDeploymentId,
            String confirmationToken,
            String reason,
            UUID actorUserId,
            @Nullable String idempotencyKey
    ) {
        DeploymentEntity current = deploymentRepository.findById(currentDeploymentId)
                .orElseThrow(() -> ApiException.notFound("Current deployment not found."));
        // Strict RBAC guard: only DEVOPS_ENGINEER or ADMIN can execute rollbacks
        authService.requireRole(current.getWorkspaceId(), actorUserId, WorkspaceRole.DEVOPS_ENGINEER);

        if (confirmationToken == null || !confirmationToken.trim().toUpperCase().startsWith("ROLLBACK")) {
            throw ApiException.badRequest(
                    "invalid-confirmation-token",
                    "Explicit human confirmation token starting with 'ROLLBACK' is required."
            );
        }
        if (reason == null || reason.trim().length() < 5) {
            throw ApiException.badRequest("invalid-rollback-reason", "Rollback reason must be at least 5 characters.");
        }

        DeploymentEntity target = deploymentRepository.findById(targetDeploymentId)
                .orElseThrow(() -> ApiException.notFound("Target rollback deployment not found."));
        if (!target.getEnvironmentId().equals(current.getEnvironmentId())
                || !target.getProjectId().equals(current.getProjectId())) {
            throw ApiException.badRequest(
                    "mismatched-rollback-target",
                    "Rollback target must belong to the same project and environment."
            );
        }
        if (target.getVerifiedAt() == null
                || (target.getStatus() != DeploymentStatus.HEALTHY && target.getStatus() != DeploymentStatus.SUPERSEDED)) {
            throw ApiException.badRequest(
                    "unverified-rollback-target",
                    "Rollback target must be a previously verified healthy deployment."
            );
        }

        Map<String, Object> fingerprint = Map.of(
                "currentDeploymentId", currentDeploymentId.toString(),
                "targetDeploymentId", targetDeploymentId.toString(),
                "reason", reason.trim()
        );

        var outcome = idempotencyService.execute(
                current.getWorkspaceId(),
                actorUserId,
                idempotencyKey,
                "POST /api/v1/deployments/" + currentDeploymentId + "/rollback",
                fingerprint,
                201,
                DeploymentLifecycleService.DeploymentView.class,
                () -> {
                    meterRegistry.counter("copilot_rollbacks_total").increment();
                    return lifecycleService.deployImage(
                            current.getProjectId(),
                            current.getEnvironmentId(),
                            target.getExecutionId(),
                            actorUserId,
                            target.getImageRepository(),
                            target.getImageTag(),
                            target.getImageDigest(),
                            null,
                            currentDeploymentId
                    );
                }
        );

        return outcome.body();
    }
}
