package com.copilot.integration;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface IntegrationRepository extends JpaRepository<IntegrationEntity, UUID> {

    List<IntegrationEntity> findByWorkspaceIdOrderByCreatedAtDesc(UUID workspaceId);

    Optional<IntegrationEntity> findByIdAndWorkspaceId(UUID id, UUID workspaceId);

    boolean existsByWorkspaceIdAndNameIgnoreCase(UUID workspaceId, String name);

    Optional<IntegrationEntity> findFirstByWorkspaceIdAndProviderAndStatusOrderByCreatedAtDesc(
            UUID workspaceId,
            IntegrationProvider provider,
            String status
    );
}
