package com.copilot.integration;

import com.copilot.common.util.UuidV7;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "pipeline_mappings")
public class PipelineMappingEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private UUID workspaceId;

    @Column(name = "repository_id", nullable = false, updatable = false)
    private UUID repositoryId;

    @Column(name = "branch_pattern", nullable = false, length = 255)
    private String branchPattern;

    @Column(name = "jenkins_job_name", nullable = false, length = 255)
    private String jenkinsJobName;

    @Nullable
    @Column(name = "auto_deploy_env_id")
    private UUID autoDeployEnvId;

    @Column(name = "enabled", nullable = false)
    private boolean enabled = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected PipelineMappingEntity() {}

    public PipelineMappingEntity(
            UUID workspaceId,
            UUID repositoryId,
            String branchPattern,
            String jenkinsJobName,
            @Nullable UUID autoDeployEnvId,
            boolean enabled
    ) {
        this.id = UuidV7.generate();
        this.workspaceId = workspaceId;
        this.repositoryId = repositoryId;
        this.branchPattern = branchPattern;
        this.jenkinsJobName = jenkinsJobName;
        this.autoDeployEnvId = autoDeployEnvId;
        this.enabled = enabled;
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getWorkspaceId() {
        return workspaceId;
    }

    public UUID getRepositoryId() {
        return repositoryId;
    }

    public String getBranchPattern() {
        return branchPattern;
    }

    public String getJenkinsJobName() {
        return jenkinsJobName;
    }

    public @Nullable UUID getAutoDeployEnvId() {
        return autoDeployEnvId;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
