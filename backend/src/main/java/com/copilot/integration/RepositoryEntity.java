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
@Table(name = "repositories")
public class RepositoryEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private UUID workspaceId;

    @Column(name = "project_id", nullable = false, updatable = false)
    private UUID projectId;

    @Column(name = "integration_id", nullable = false)
    private UUID integrationId;

    @Nullable
    @Column(name = "external_repo_id", length = 128)
    private String externalRepoId;

    @Column(name = "owner", nullable = false, length = 128)
    private String owner;

    @Column(name = "name", nullable = false, length = 128)
    private String name;

    @Column(name = "default_branch", nullable = false, length = 128)
    private String defaultBranch;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected RepositoryEntity() {}

    public RepositoryEntity(
            UUID workspaceId,
            UUID projectId,
            UUID integrationId,
            @Nullable String externalRepoId,
            String owner,
            String name,
            String defaultBranch
    ) {
        this.id = UuidV7.generate();
        this.workspaceId = workspaceId;
        this.projectId = projectId;
        this.integrationId = integrationId;
        this.externalRepoId = externalRepoId;
        this.owner = owner;
        this.name = name;
        this.defaultBranch = defaultBranch;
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

    public UUID getIntegrationId() {
        return integrationId;
    }

    public @Nullable String getExternalRepoId() {
        return externalRepoId;
    }

    public String getOwner() {
        return owner;
    }

    public String getName() {
        return name;
    }

    public String getDefaultBranch() {
        return defaultBranch;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
