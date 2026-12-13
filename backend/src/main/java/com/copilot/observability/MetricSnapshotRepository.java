package com.copilot.observability;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface MetricSnapshotRepository extends JpaRepository<MetricSnapshotEntity, UUID> {

    List<MetricSnapshotEntity> findByDeploymentIdOrderByObservedAtDesc(UUID deploymentId);

    List<MetricSnapshotEntity> findTop50ByProjectIdOrderByObservedAtDesc(UUID projectId);

    List<MetricSnapshotEntity> findTop30ByWorkspaceIdOrderByObservedAtDesc(UUID workspaceId);
}
