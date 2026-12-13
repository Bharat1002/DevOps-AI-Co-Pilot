package com.copilot.investigation;

import com.copilot.common.util.UuidV7;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "assistant_queries")
public class AssistantQueryEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private UUID workspaceId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "question_text", nullable = false)
    private String questionText;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "tools_invoked_json", nullable = false, columnDefinition = "jsonb")
    private List<Map<String, Object>> toolsInvokedJson;

    @Column(name = "answer_markdown", nullable = false)
    private String answerMarkdown;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "cited_resource_ids_json", nullable = false, columnDefinition = "jsonb")
    private List<Map<String, Object>> citedResourceIdsJson;

    @Column(name = "tokens_used", nullable = false)
    private int tokensUsed;

    @Column(name = "latency_ms", nullable = false)
    private int latencyMs;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected AssistantQueryEntity() {}

    public AssistantQueryEntity(
            UUID workspaceId,
            UUID userId,
            String questionText,
            List<Map<String, Object>> toolsInvokedJson,
            String answerMarkdown,
            List<Map<String, Object>> citedResourceIdsJson,
            int tokensUsed,
            int latencyMs
    ) {
        this.id = UuidV7.generate();
        this.workspaceId = workspaceId;
        this.userId = userId;
        this.questionText = questionText;
        this.toolsInvokedJson = toolsInvokedJson;
        this.answerMarkdown = answerMarkdown;
        this.citedResourceIdsJson = citedResourceIdsJson;
        this.tokensUsed = tokensUsed;
        this.latencyMs = latencyMs;
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getWorkspaceId() {
        return workspaceId;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getQuestionText() {
        return questionText;
    }

    public List<Map<String, Object>> getToolsInvokedJson() {
        return toolsInvokedJson;
    }

    public String getAnswerMarkdown() {
        return answerMarkdown;
    }

    public List<Map<String, Object>> getCitedResourceIdsJson() {
        return citedResourceIdsJson;
    }

    public int getTokensUsed() {
        return tokensUsed;
    }

    public int getLatencyMs() {
        return latencyMs;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
