package com.copilot.deployment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EnvironmentRepository extends JpaRepository<EnvironmentEntity, UUID> {

    List<EnvironmentEntity> findByProjectIdOrderByCreatedAtAsc(UUID projectId);

    boolean existsByProjectIdAndNameIgnoreCase(UUID projectId, String name);

    Optional<EnvironmentEntity> findByProjectIdAndNameIgnoreCase(UUID projectId, String name);
}
