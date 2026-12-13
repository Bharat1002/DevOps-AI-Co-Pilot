package com.copilot.audit;

import com.copilot.common.util.UuidV7;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "audit_events")
public class AuditEventEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private UUID workspaceId;

    @Nullable
    @Column(name = "actor_user_id", updatable = false)
    private UUID actorUserId;

    @Column(name = "action", nullable = false, updatable = false, length = 120)
    private String action;

    @Column(name = "resource_type", nullable = false, updatable = false, length = 64)
    private String resourceType;

    @Nullable
    @Column(name = "resource_id", updatable = false, length = 128)
    private String resourceId;

    @Column(name = "outcome", nullable = false, updatable = false, length = 32)
    private String outcome;

    @Nullable
    @Column(name = "correlation_id", updatable = false, length = 64)
    private String correlationId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "metadata_json", nullable = false, updatable = false, columnDefinition = "jsonb")
    private Map<String, Object> metadataJson;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected AuditEventEntity() {}

    public AuditEventEntity(
            UUID workspaceId,
            @Nullable UUID actorUserId,
            String action,
            String resourceType,
            @Nullable String resourceId,
            String outcome,
            @Nullable String correlationId,
            Map<String, Object> metadataJson
    ) {
        this.id = UuidV7.generate();
        this.workspaceId = workspaceId;
        this.actorUserId = actorUserId;
        this.action = action;
        this.resourceType = resourceType;
        this.resourceId = resourceId;
        this.outcome = outcome;
        this.correlationId = correlationId;
        this.metadataJson = metadataJson;
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getWorkspaceId() {
        return workspaceId;
    }

    public @Nullable UUID getActorUserId() {
        return actorUserId;
    }

    public String getAction() {
        return action;
    }

    public String getResourceType() {
        return resourceType;
    }

    public @Nullable String getResourceId() {
        return resourceId;
    }

    public String getOutcome() {
        return outcome;
    }

    public @Nullable String getCorrelationId() {
        return correlationId;
    }

    public Map<String, Object> getMetadataJson() {
        return metadataJson;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
