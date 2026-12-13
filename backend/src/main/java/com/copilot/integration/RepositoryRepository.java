package com.copilot.integration;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RepositoryRepository extends JpaRepository<RepositoryEntity, UUID> {

    List<RepositoryEntity> findByProjectIdOrderByCreatedAtDesc(UUID projectId);

    boolean existsByProjectIdAndOwnerIgnoreCaseAndNameIgnoreCase(UUID projectId, String owner, String name);

    List<RepositoryEntity> findByOwnerIgnoreCaseAndNameIgnoreCase(String owner, String name);

    Optional<RepositoryEntity> findByIdAndWorkspaceId(UUID id, UUID workspaceId);
}
