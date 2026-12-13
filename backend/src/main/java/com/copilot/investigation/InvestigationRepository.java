package com.copilot.investigation;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface InvestigationRepository extends JpaRepository<InvestigationEntity, UUID> {

    List<InvestigationEntity> findByWorkspaceIdOrderByCreatedAtDesc(UUID workspaceId);

    List<InvestigationEntity> findByDeploymentIdOrderByCreatedAtDesc(UUID deploymentId);

    List<InvestigationEntity> findByExecutionIdOrderByCreatedAtDesc(UUID executionId);

    long countByWorkspaceIdAndErrorFingerprintAndCreatedAtAfter(
            UUID workspaceId,
            String errorFingerprint,
            Instant after
    );

    @Query("""
            SELECT i FROM InvestigationEntity i
            WHERE i.workspaceId = :workspaceId
              AND (
                i.deploymentId IN (SELECT d.id FROM com.copilot.deployment.DeploymentEntity d WHERE d.projectId = :projectId)
                OR i.executionId IN (
                    SELECT pe.id FROM com.copilot.pipeline.PipelineExecutionEntity pe
                    JOIN com.copilot.integration.RepositoryEntity r ON r.id = pe.repositoryId
                    WHERE r.projectId = :projectId
                )
              )
            ORDER BY i.createdAt DESC
            """)
    Page<InvestigationEntity> findByProject(
            @Param("workspaceId") UUID workspaceId,
            @Param("projectId") UUID projectId,
            Pageable pageable
    );
}
