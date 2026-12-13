package com.copilot.investigation;

import com.copilot.common.util.UuidV7;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "ai_analyses")
public class AiAnalysisEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "investigation_id", nullable = false, updatable = false)
    private UUID investigationId;

    @Column(name = "analysis_mode", nullable = false, length = 32)
    private String analysisMode;

    @Column(name = "provider", nullable = false, length = 64)
    private String provider;

    @Column(name = "model", nullable = false, length = 128)
    private String model;

    @Column(name = "prompt_version", nullable = false, length = 32)
    private String promptVersion;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "structured_json", nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> structuredJson;

    @Column(name = "prompt_tokens", nullable = false)
    private int promptTokens;

    @Column(name = "completion_tokens", nullable = false)
    private int completionTokens;

    @Column(name = "estimated_cost_usd", nullable = false, precision = 10, scale = 6)
    private BigDecimal estimatedCostUsd;

    @Column(name = "latency_ms", nullable = false)
    private int latencyMs;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected AiAnalysisEntity() {}

    public AiAnalysisEntity(
            UUID investigationId,
            String analysisMode,
            String provider,
            String model,
            String promptVersion,
            Map<String, Object> structuredJson,
            int promptTokens,
            int completionTokens,
            BigDecimal estimatedCostUsd,
            int latencyMs
    ) {
        this.id = UuidV7.generate();
        this.investigationId = investigationId;
        this.analysisMode = analysisMode;
        this.provider = provider;
        this.model = model;
        this.promptVersion = promptVersion;
        this.structuredJson = structuredJson;
        this.promptTokens = promptTokens;
        this.completionTokens = completionTokens;
        this.estimatedCostUsd = estimatedCostUsd;
        this.latencyMs = latencyMs;
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getInvestigationId() {
        return investigationId;
    }

    public String getAnalysisMode() {
        return analysisMode;
    }

    public String getProvider() {
        return provider;
    }

    public String getModel() {
        return model;
    }

    public String getPromptVersion() {
        return promptVersion;
    }

    public Map<String, Object> getStructuredJson() {
        return structuredJson;
    }

    public int getPromptTokens() {
        return promptTokens;
    }

    public int getCompletionTokens() {
        return completionTokens;
    }

    public BigDecimal getEstimatedCostUsd() {
        return estimatedCostUsd;
    }

    public int getLatencyMs() {
        return latencyMs;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
