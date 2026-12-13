package com.copilot.deployment;

import com.copilot.common.util.UuidV7;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "deployments")
public class DeploymentEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private UUID workspaceId;

    @Column(name = "project_id", nullable = false, updatable = false)
    private UUID projectId;

    @Column(name = "environment_id", nullable = false, updatable = false)
    private UUID environmentId;

    @Nullable
    @Column(name = "execution_id")
    private UUID executionId;

    @Column(name = "image_repository", nullable = false, length = 255)
    private String imageRepository;

    @Column(name = "image_tag", nullable = false, length = 128)
    private String imageTag;

    @Column(name = "image_digest", nullable = false, length = 128)
    private String imageDigest;

    @Nullable
    @Column(name = "container_id", length = 128)
    private String containerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private DeploymentStatus status;

    @Nullable
    @Column(name = "rollback_of_id")
    private UUID rollbackOfId;

    @Nullable
    @Column(name = "initiated_by_user_id")
    private UUID initiatedByUserId;

    @Version
    @Column(name = "version", nullable = false)
    private long version = 0L;

    @Nullable
    @Column(name = "deployed_at")
    private Instant deployedAt;

    @Nullable
    @Column(name = "verified_at")
    private Instant verifiedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected DeploymentEntity() {}

    public DeploymentEntity(
            UUID workspaceId,
            UUID projectId,
            UUID environmentId,
            @Nullable UUID executionId,
            String imageRepository,
            String imageTag,
            String imageDigest,
            @Nullable UUID rollbackOfId,
            @Nullable UUID initiatedByUserId
    ) {
        this.id = UuidV7.generate();
        this.workspaceId = workspaceId;
        this.projectId = projectId;
        this.environmentId = environmentId;
        this.executionId = executionId;
        this.imageRepository = imageRepository;
        this.imageTag = imageTag;
        this.imageDigest = imageDigest;
        this.status = DeploymentStatus.PENDING;
        this.rollbackOfId = rollbackOfId;
        this.initiatedByUserId = initiatedByUserId;
        this.createdAt = Instant.now();
    }

    public boolean transitionTo(DeploymentStatus target, Instant when) {
        if (!this.status.canTransitionTo(target)) {
            return false;
        }
        this.status = target;
        if (target == DeploymentStatus.VERIFYING && this.deployedAt == null) {
            this.deployedAt = when;
        }
        if (target == DeploymentStatus.HEALTHY && this.verifiedAt == null) {
            this.verifiedAt = when;
        }
        return true;
    }

    public UUID getId() {
        return id;
    }

    public UUID getWorkspaceId() {
        return workspaceId;
    }

    public UUID getProjectId() {
        return projectId;
    }

    public UUID getEnvironmentId() {
        return environmentId;
    }

    public @Nullable UUID getExecutionId() {
        return executionId;
    }

    public String getImageRepository() {
        return imageRepository;
    }

    public String getImageTag() {
        return imageTag;
    }

    public String getImageDigest() {
        return imageDigest;
    }

    public @Nullable String getContainerId() {
        return containerId;
    }

    public void setContainerId(@Nullable String containerId) {
        this.containerId = containerId;
    }

    public DeploymentStatus getStatus() {
        return status;
    }

    public @Nullable UUID getRollbackOfId() {
        return rollbackOfId;
    }

    public @Nullable UUID getInitiatedByUserId() {
        return initiatedByUserId;
    }

    public long getVersion() {
        return version;
    }

    public @Nullable Instant getDeployedAt() {
        return deployedAt;
    }

    public @Nullable Instant getVerifiedAt() {
        return verifiedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
