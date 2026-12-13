package com.copilot.investigation;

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
@Table(name = "investigations")
public class InvestigationEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private UUID workspaceId;

    @Nullable
    @Column(name = "execution_id")
    private UUID executionId;

    @Nullable
    @Column(name = "deployment_id")
    private UUID deploymentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private InvestigationStatus status = InvestigationStatus.PENDING;

    @Nullable
    @Column(name = "failure_category", length = 64)
    private String failureCategory;

    @Nullable
    @Column(name = "severity", length = 32)
    private String severity;

    @Nullable
    @Column(name = "error_fingerprint", length = 64)
    private String errorFingerprint;

    @Column(name = "rollback_recommended", nullable = false)
    private boolean rollbackRecommended = false;

    @Version
    @Column(name = "version", nullable = false)
    private long version = 0L;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Nullable
    @Column(name = "completed_at")
    private Instant completedAt;

    protected InvestigationEntity() {}

    public InvestigationEntity(
            UUID workspaceId,
            @Nullable UUID executionId,
            @Nullable UUID deploymentId
    ) {
        this.id = UuidV7.generate();
        this.workspaceId = workspaceId;
        this.executionId = executionId;
        this.deploymentId = deploymentId;
        this.status = InvestigationStatus.PENDING;
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getWorkspaceId() {
        return workspaceId;
    }

    public @Nullable UUID getExecutionId() {
        return executionId;
    }

    public @Nullable UUID getDeploymentId() {
        return deploymentId;
    }

    public InvestigationStatus getStatus() {
        return status;
    }

    public void setStatus(InvestigationStatus status) {
        this.status = status;
    }

    public @Nullable String getFailureCategory() {
        return failureCategory;
    }

    public void setFailureCategory(@Nullable String failureCategory) {
        this.failureCategory = failureCategory;
    }

    public @Nullable String getSeverity() {
        return severity;
    }

    public void setSeverity(@Nullable String severity) {
        this.severity = severity;
    }

    public @Nullable String getErrorFingerprint() {
        return errorFingerprint;
    }

    public void setErrorFingerprint(@Nullable String errorFingerprint) {
        this.errorFingerprint = errorFingerprint;
    }

    public boolean isRollbackRecommended() {
        return rollbackRecommended;
    }

    public void setRollbackRecommended(boolean rollbackRecommended) {
        this.rollbackRecommended = rollbackRecommended;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public @Nullable Instant getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(@Nullable Instant completedAt) {
        this.completedAt = completedAt;
    }
}
