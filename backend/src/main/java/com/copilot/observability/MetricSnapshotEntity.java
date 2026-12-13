package com.copilot.observability;

import com.copilot.common.util.UuidV7;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "metric_snapshots")
public class MetricSnapshotEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private UUID workspaceId;

    @Column(name = "project_id", nullable = false, updatable = false)
    private UUID projectId;

    @Nullable
    @Column(name = "deployment_id")
    private UUID deploymentId;

    @Column(name = "metric_name", nullable = false, length = 128)
    private String metricName;

    @Column(name = "metric_value", nullable = false)
    private double metricValue;

    @Nullable
    @Column(name = "unit", length = 32)
    private String unit;

    @Column(name = "window_label", nullable = false, length = 32)
    private String windowLabel;

    @Column(name = "observed_at", nullable = false, updatable = false)
    private Instant observedAt;

    protected MetricSnapshotEntity() {}

    public MetricSnapshotEntity(
            UUID workspaceId,
            UUID projectId,
            @Nullable UUID deploymentId,
            String metricName,
            double metricValue,
            @Nullable String unit,
            String windowLabel
    ) {
        this.id = UuidV7.generate();
        this.workspaceId = workspaceId;
        this.projectId = projectId;
        this.deploymentId = deploymentId;
        this.metricName = metricName;
        this.metricValue = metricValue;
        this.unit = unit;
        this.windowLabel = windowLabel;
        this.observedAt = Instant.now();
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

    public @Nullable UUID getDeploymentId() {
        return deploymentId;
    }

    public String getMetricName() {
        return metricName;
    }

    public double getMetricValue() {
        return metricValue;
    }

    public @Nullable String getUnit() {
        return unit;
    }

    public String getWindowLabel() {
        return windowLabel;
    }

    public Instant getObservedAt() {
        return observedAt;
    }
}
