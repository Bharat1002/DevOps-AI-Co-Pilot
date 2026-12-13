package com.copilot.deployment;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DeploymentRepository extends JpaRepository<DeploymentEntity, UUID> {

    Page<DeploymentEntity> findByProjectIdOrderByCreatedAtDesc(UUID projectId, Pageable pageable);

    List<DeploymentEntity> findTop20ByWorkspaceIdOrderByCreatedAtDesc(UUID workspaceId);

    List<DeploymentEntity> findByEnvironmentIdAndStatusOrderByCreatedAtDesc(UUID environmentId, DeploymentStatus status);

    Optional<DeploymentEntity> findFirstByEnvironmentIdAndStatusAndIdNotOrderByCreatedAtDesc(
            UUID environmentId,
            DeploymentStatus status,
            UUID excludeId
    );
}
