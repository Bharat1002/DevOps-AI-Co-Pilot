package com.copilot.investigation;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface AssistantQueryRepository extends JpaRepository<AssistantQueryEntity, UUID> {

    Page<AssistantQueryEntity> findByWorkspaceIdOrderByCreatedAtDesc(UUID workspaceId, Pageable pageable);
}
