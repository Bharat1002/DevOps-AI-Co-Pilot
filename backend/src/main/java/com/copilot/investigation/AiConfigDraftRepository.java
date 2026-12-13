package com.copilot.investigation;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface AiConfigDraftRepository extends JpaRepository<AiConfigDraftEntity, UUID> {

    Page<AiConfigDraftEntity> findByRepositoryIdOrderByCreatedAtDesc(UUID repositoryId, Pageable pageable);

    Optional<AiConfigDraftEntity> findByIdAndRepositoryId(UUID id, UUID repositoryId);
}
