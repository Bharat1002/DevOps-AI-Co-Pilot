package com.copilot.deployment;

import com.copilot.common.util.UuidV7;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "environments")
public class EnvironmentEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private UUID workspaceId;

    @Column(name = "project_id", nullable = false, updatable = false)
    private UUID projectId;

    @Column(name = "name", nullable = false, length = 32)
    private String name;

    @Column(name = "target_type", nullable = false, length = 32)
    private String targetType = "DOCKER";

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "target_config_json", nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> targetConfigJson;

    @Column(name = "requires_approval", nullable = false)
    private boolean requiresApproval = false;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected EnvironmentEntity() {}

    public EnvironmentEntity(
            UUID workspaceId,
            UUID projectId,
            String name,
            String targetType,
            Map<String, Object> targetConfigJson,
            boolean requiresApproval
    ) {
        this.id = UuidV7.generate();
        this.workspaceId = workspaceId;
        this.projectId = projectId;
        this.name = name;
        this.targetType = targetType;
        this.targetConfigJson = targetConfigJson;
        this.requiresApproval = requiresApproval;
        this.createdAt = Instant.now();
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

    public String getName() {
        return name;
    }

    public String getTargetType() {
        return targetType;
    }

    public Map<String, Object> getTargetConfigJson() {
        return targetConfigJson;
    }

    public boolean isRequiresApproval() {
        return requiresApproval;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
