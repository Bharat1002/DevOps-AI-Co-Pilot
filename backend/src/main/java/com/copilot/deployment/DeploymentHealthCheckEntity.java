package com.copilot.deployment;

import com.copilot.common.util.UuidV7;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "deployment_health_checks")
public class DeploymentHealthCheckEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "deployment_id", nullable = false, updatable = false)
    private UUID deploymentId;

    @Column(name = "probe_url", nullable = false, length = 512)
    private String probeUrl;

    @Nullable
    @Column(name = "http_status")
    private Integer httpStatus;

    @Nullable
    @Column(name = "latency_ms")
    private Integer latencyMs;

    @Nullable
    @Column(name = "container_status", length = 64)
    private String containerStatus;

    @Column(name = "restart_count", nullable = false)
    private int restartCount;

    @Column(name = "healthy", nullable = false)
    private boolean healthy;

    @Nullable
    @Column(name = "error_excerpt")
    private String errorExcerpt;

    @Column(name = "checked_at", nullable = false, updatable = false)
    private Instant checkedAt;

    protected DeploymentHealthCheckEntity() {}

    public DeploymentHealthCheckEntity(
            UUID deploymentId,
            String probeUrl,
            @Nullable Integer httpStatus,
            @Nullable Integer latencyMs,
            @Nullable String containerStatus,
            int restartCount,
            boolean healthy,
            @Nullable String errorExcerpt
    ) {
        this.id = UuidV7.generate();
        this.deploymentId = deploymentId;
        this.probeUrl = probeUrl;
        this.httpStatus = httpStatus;
        this.latencyMs = latencyMs;
        this.containerStatus = containerStatus;
        this.restartCount = restartCount;
        this.healthy = healthy;
        this.errorExcerpt = errorExcerpt;
        this.checkedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getDeploymentId() {
        return deploymentId;
    }

    public String getProbeUrl() {
        return probeUrl;
    }

    public @Nullable Integer getHttpStatus() {
        return httpStatus;
    }

    public @Nullable Integer getLatencyMs() {
        return latencyMs;
    }

    public @Nullable String getContainerStatus() {
        return containerStatus;
    }

    public int getRestartCount() {
        return restartCount;
    }

    public boolean isHealthy() {
        return healthy;
    }

    public @Nullable String getErrorExcerpt() {
        return errorExcerpt;
    }

    public Instant getCheckedAt() {
        return checkedAt;
    }
}
