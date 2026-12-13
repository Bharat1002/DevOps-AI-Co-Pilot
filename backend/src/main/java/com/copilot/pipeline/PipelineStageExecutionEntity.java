package com.copilot.pipeline;

import com.copilot.common.util.UuidV7;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "pipeline_stage_executions")
public class PipelineStageExecutionEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "execution_id", nullable = false, updatable = false)
    private UUID executionId;

    @Column(name = "stage_name", nullable = false, length = 128)
    private String stageName;

    @Column(name = "stage_order", nullable = false)
    private int stageOrder;

    @Column(name = "status", nullable = false, length = 32)
    private String status;

    @Nullable
    @Column(name = "duration_ms")
    private Long durationMs;

    @Nullable
    @Column(name = "error_summary")
    private String errorSummary;

    @Nullable
    @Column(name = "started_at")
    private Instant startedAt;

    @Nullable
    @Column(name = "finished_at")
    private Instant finishedAt;

    protected PipelineStageExecutionEntity() {}

    public PipelineStageExecutionEntity(UUID executionId, String stageName, int stageOrder, String status) {
        this.id = UuidV7.generate();
        this.executionId = executionId;
        this.stageName = stageName;
        this.stageOrder = stageOrder;
        this.status = status;
        this.startedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getExecutionId() {
        return executionId;
    }

    public String getStageName() {
        return stageName;
    }

    public int getStageOrder() {
        return stageOrder;
    }

    public void setStageOrder(int stageOrder) {
        this.stageOrder = stageOrder;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public @Nullable Long getDurationMs() {
        return durationMs;
    }

    public void setDurationMs(@Nullable Long durationMs) {
        this.durationMs = durationMs;
    }

    public @Nullable String getErrorSummary() {
        return errorSummary;
    }

    public void setErrorSummary(@Nullable String errorSummary) {
        this.errorSummary = errorSummary;
    }

    public @Nullable Instant getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(@Nullable Instant startedAt) {
        this.startedAt = startedAt;
    }

    public @Nullable Instant getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(@Nullable Instant finishedAt) {
        this.finishedAt = finishedAt;
    }
}
