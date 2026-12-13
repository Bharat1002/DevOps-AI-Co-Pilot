package com.copilot.outbox;

import com.copilot.common.util.UuidV7;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "outbox_events")
public class OutboxEventEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "aggregate_type", nullable = false, updatable = false, length = 64)
    private String aggregateType;

    @Column(name = "aggregate_id", nullable = false, updatable = false)
    private UUID aggregateId;

    @Column(name = "event_type", nullable = false, updatable = false, length = 64)
    private String eventType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload_json", nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> payloadJson;

    @Nullable
    @Column(name = "correlation_id", length = 64)
    private String correlationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private OutboxStatus status = OutboxStatus.PENDING;

    @Column(name = "retry_count", nullable = false)
    private int retryCount = 0;

    @Column(name = "max_retries", nullable = false)
    private int maxRetries = 5;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Nullable
    @Column(name = "locked_by", length = 128)
    private String lockedBy;

    @Nullable
    @Column(name = "locked_at")
    private Instant lockedAt;

    @Nullable
    @Column(name = "last_error")
    private String lastError;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Nullable
    @Column(name = "processed_at")
    private Instant processedAt;

    protected OutboxEventEntity() {}

    public OutboxEventEntity(
            String aggregateType,
            UUID aggregateId,
            String eventType,
            Map<String, Object> payloadJson,
            @Nullable String correlationId
    ) {
        this.id = UuidV7.generate();
        this.aggregateType = aggregateType;
        this.aggregateId = aggregateId;
        this.eventType = eventType;
        this.payloadJson = payloadJson;
        this.correlationId = correlationId;
        this.status = OutboxStatus.PENDING;
        this.retryCount = 0;
        this.maxRetries = 5;
        Instant now = Instant.now();
        this.nextAttemptAt = now;
        this.createdAt = now;
    }

    public UUID getId() {
        return id;
    }

    public String getAggregateType() {
        return aggregateType;
    }

    public UUID getAggregateId() {
        return aggregateId;
    }

    public String getEventType() {
        return eventType;
    }

    public Map<String, Object> getPayloadJson() {
        return payloadJson;
    }

    public @Nullable String getCorrelationId() {
        return correlationId;
    }

    public OutboxStatus getStatus() {
        return status;
    }

    public int getRetryCount() {
        return retryCount;
    }

    public int getMaxRetries() {
        return maxRetries;
    }

    public Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    public @Nullable String getLockedBy() {
        return lockedBy;
    }

    public @Nullable Instant getLockedAt() {
        return lockedAt;
    }

    public @Nullable String getLastError() {
        return lastError;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public @Nullable Instant getProcessedAt() {
        return processedAt;
    }

    public void markProcessing(String workerId, Instant now) {
        this.status = OutboxStatus.PROCESSING;
        this.lockedBy = workerId;
        this.lockedAt = now;
    }

    public void markPublished(Instant now) {
        this.status = OutboxStatus.PUBLISHED;
        this.lockedBy = null;
        this.lockedAt = null;
        this.lastError = null;
        this.processedAt = now;
    }

    public void markRetryOrDeadLetter(String errorMessage, Instant nextAttemptAt, Instant now) {
        this.retryCount += 1;
        this.lockedBy = null;
        this.lockedAt = null;
        this.lastError = errorMessage != null && errorMessage.length() > 2000
                ? errorMessage.substring(0, 2000)
                : errorMessage;
        if (this.retryCount >= this.maxRetries) {
            this.status = OutboxStatus.DEAD_LETTER;
            this.processedAt = now;
        } else {
            this.status = OutboxStatus.RETRY_SCHEDULED;
            this.nextAttemptAt = nextAttemptAt;
        }
    }
}
