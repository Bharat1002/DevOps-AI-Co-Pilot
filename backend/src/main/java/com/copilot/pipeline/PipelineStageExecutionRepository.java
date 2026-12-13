package com.copilot.pipeline;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PipelineStageExecutionRepository extends JpaRepository<PipelineStageExecutionEntity, UUID> {

    List<PipelineStageExecutionEntity> findByExecutionIdOrderByStageOrderAsc(UUID executionId);

    Optional<PipelineStageExecutionEntity> findByExecutionIdAndStageName(UUID executionId, String stageName);
}
