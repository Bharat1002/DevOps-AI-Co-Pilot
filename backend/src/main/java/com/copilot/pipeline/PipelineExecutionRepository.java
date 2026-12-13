package com.copilot.pipeline;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PipelineExecutionRepository extends JpaRepository<PipelineExecutionEntity, UUID> {

    @Query("""
            SELECT pe
            FROM PipelineExecutionEntity pe
            JOIN com.copilot.integration.RepositoryEntity r ON r.id = pe.repositoryId
            WHERE r.projectId = :projectId
            ORDER BY pe.createdAt DESC
            """)
    Page<PipelineExecutionEntity> findByProjectId(@Param("projectId") UUID projectId, Pageable pageable);

    List<PipelineExecutionEntity> findByRepositoryIdOrderByCreatedAtDesc(UUID repositoryId);

    List<PipelineExecutionEntity> findTop20ByWorkspaceIdOrderByCreatedAtDesc(UUID workspaceId);

    List<PipelineExecutionEntity> findByStatusInAndCreatedAtBefore(
            Collection<PipelineExecutionStatus> statuses,
            Instant createdBefore
    );
}
