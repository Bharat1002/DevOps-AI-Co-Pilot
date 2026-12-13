package com.copilot.investigation;

import com.copilot.common.util.UuidV7;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "ai_config_drafts")
public class AiConfigDraftEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private UUID workspaceId;

    @Column(name = "repository_id", nullable = false, updatable = false)
    private UUID repositoryId;

    @Nullable
    @Column(name = "requested_by_user_id")
    private UUID requestedByUserId;

    @Column(name = "artifact_type", nullable = false, length = 32)
    private String artifactType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "detected_stack_json", nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> detectedStackJson;

    @Column(name = "generated_content", nullable = false)
    private String generatedContent;

    @Column(name = "lint_passed", nullable = false)
    private boolean lintPassed;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "lint_findings_json", nullable = false, columnDefinition = "jsonb")
    private List<Map<String, Object>> lintFindingsJson;

    @Column(name = "status", nullable = false, length = 32)
    private String status;

    @Column(name = "tokens_used", nullable = false)
    private int tokensUsed;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected AiConfigDraftEntity() {}

    public AiConfigDraftEntity(
            UUID workspaceId,
            UUID repositoryId,
            @Nullable UUID requestedByUserId,
            String artifactType,
            Map<String, Object> detectedStackJson,
            String generatedContent,
            boolean lintPassed,
            List<Map<String, Object>> lintFindingsJson,
            String status,
            int tokensUsed
    ) {
        this.id = UuidV7.generate();
        this.workspaceId = workspaceId;
        this.repositoryId = repositoryId;
        this.requestedByUserId = requestedByUserId;
        this.artifactType = artifactType;
        this.detectedStackJson = detectedStackJson;
        this.generatedContent = generatedContent;
        this.lintPassed = lintPassed;
        this.lintFindingsJson = lintFindingsJson;
        this.status = status;
        this.tokensUsed = tokensUsed;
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

    public @Nullable UUID getRequestedByUserId() {
        return requestedByUserId;
    }

    public String getArtifactType() {
        return artifactType;
    }

    public Map<String, Object> getDetectedStackJson() {
        return detectedStackJson;
    }

    public String getGeneratedContent() {
        return generatedContent;
    }

    public boolean isLintPassed() {
        return lintPassed;
    }

    public List<Map<String, Object>> getLintFindingsJson() {
        return lintFindingsJson;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public int getTokensUsed() {
        return tokensUsed;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
