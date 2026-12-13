package com.copilot.workspace;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface WorkspaceRepository extends JpaRepository<WorkspaceEntity, UUID> {

    boolean existsBySlugIgnoreCase(String slug);

    List<WorkspaceEntity> findAllByIdInOrderByCreatedAtDesc(List<UUID> ids);
}
