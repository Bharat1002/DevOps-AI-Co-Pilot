package com.copilot.integration;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface PipelineMappingRepository extends JpaRepository<PipelineMappingEntity, UUID> {

    List<PipelineMappingEntity> findByRepositoryIdOrderByCreatedAtDesc(UUID repositoryId);

    List<PipelineMappingEntity> findByRepositoryIdAndEnabledTrueOrderByCreatedAtAsc(UUID repositoryId);
}
