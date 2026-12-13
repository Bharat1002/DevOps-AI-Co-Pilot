package com.copilot.integration;

import com.copilot.audit.AuditService;
import com.copilot.common.error.ApiException;
import com.copilot.workspace.ProjectEntity;
import com.copilot.workspace.WorkspaceAuthorizationService;
import com.copilot.workspace.WorkspaceRole;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class RepositoryService {

    public record RepositoryView(
            UUID id,
            UUID workspaceId,
            UUID projectId,
            UUID integrationId,
            @Nullable String externalRepoId,
            String owner,
            String name,
            String defaultBranch,
            Instant createdAt
    ) {}

    public record PipelineMappingView(
            UUID id,
            UUID workspaceId,
            UUID repositoryId,
            String branchPattern,
            String jenkinsJobName,
            @Nullable UUID autoDeployEnvId,
            boolean enabled,
            Instant createdAt
    ) {}

    private final RepositoryRepository repositoryRepository;
    private final IntegrationRepository integrationRepository;
    private final PipelineMappingRepository mappingRepository;
    private final WorkspaceAuthorizationService authService;
    private final AuditService auditService;

    public RepositoryService(
            RepositoryRepository repositoryRepository,
            IntegrationRepository integrationRepository,
            PipelineMappingRepository mappingRepository,
            WorkspaceAuthorizationService authService,
            AuditService auditService
    ) {
        this.repositoryRepository = repositoryRepository;
        this.integrationRepository = integrationRepository;
        this.mappingRepository = mappingRepository;
        this.authService = authService;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<RepositoryView> listByProject(UUID projectId, UUID actorUserId) {
        authService.requireProjectAccess(projectId, actorUserId, WorkspaceRole.VIEWER);
        return repositoryRepository.findByProjectIdOrderByCreatedAtDesc(projectId).stream()
                .map(this::toRepoView)
                .toList();
    }

    @Transactional
    public RepositoryView importRepository(
            UUID projectId,
            UUID actorUserId,
            UUID integrationId,
            String owner,
            String name,
            @Nullable String defaultBranch,
            @Nullable String externalRepoId
    ) {
        ProjectEntity project = authService.requireProjectAccess(projectId, actorUserId, WorkspaceRole.DEVELOPER);
        IntegrationEntity integration = integrationRepository.findByIdAndWorkspaceId(integrationId, project.getWorkspaceId())
                .orElseThrow(() -> ApiException.notFound("GitHub integration not found in workspace."));
        if (integration.getProvider() != IntegrationProvider.GITHUB) {
            throw ApiException.badRequest("invalid-integration-provider", "Repository import requires a GITHUB integration.");
        }
        String cleanOwner = owner.trim();
        String cleanName = name.trim();
        if (repositoryRepository.existsByProjectIdAndOwnerIgnoreCaseAndNameIgnoreCase(projectId, cleanOwner, cleanName)) {
            throw ApiException.conflict("repository-already-imported", "Repository already exists in this project.");
        }

        String branch = (defaultBranch != null && !defaultBranch.isBlank()) ? defaultBranch.trim() : "main";
        RepositoryEntity saved = repositoryRepository.save(new RepositoryEntity(
                project.getWorkspaceId(),
                project.getId(),
                integration.getId(),
                externalRepoId,
                cleanOwner,
                cleanName,
                branch
        ));

        auditService.record(
                project.getWorkspaceId(),
                actorUserId,
                "REPOSITORY_IMPORTED",
                "REPOSITORY",
                saved.getId().toString(),
                AuditService.OUTCOME_SUCCESS,
                Map.of("fullName", cleanOwner + "/" + cleanName, "projectId", project.getId().toString())
        );

        return toRepoView(saved);
    }

    @Transactional(readOnly = true)
    public List<PipelineMappingView> listMappings(UUID repositoryId, UUID actorUserId) {
        RepositoryEntity repo = repositoryRepository.findById(repositoryId)
                .orElseThrow(() -> ApiException.notFound("Repository not found."));
        authService.requireRole(repo.getWorkspaceId(), actorUserId, WorkspaceRole.VIEWER);
        return mappingRepository.findByRepositoryIdOrderByCreatedAtDesc(repositoryId).stream()
                .map(this::toMappingView)
                .toList();
    }

    @Transactional
    public PipelineMappingView createMapping(
            UUID repositoryId,
            UUID actorUserId,
            String branchPattern,
            String jenkinsJobName,
            @Nullable UUID autoDeployEnvId,
            boolean enabled
    ) {
        RepositoryEntity repo = repositoryRepository.findById(repositoryId)
                .orElseThrow(() -> ApiException.notFound("Repository not found."));
        authService.requireRole(repo.getWorkspaceId(), actorUserId, WorkspaceRole.DEVOPS_ENGINEER);

        PipelineMappingEntity saved = mappingRepository.save(new PipelineMappingEntity(
                repo.getWorkspaceId(),
                repo.getId(),
                branchPattern.trim(),
                jenkinsJobName.trim(),
                autoDeployEnvId,
                enabled
        ));

        auditService.record(
                repo.getWorkspaceId(),
                actorUserId,
                "PIPELINE_MAPPING_CREATED",
                "PIPELINE_MAPPING",
                saved.getId().toString(),
                AuditService.OUTCOME_SUCCESS,
                Map.of("branchPattern", saved.getBranchPattern(), "jenkinsJobName", saved.getJenkinsJobName())
        );

        return toMappingView(saved);
    }

    private RepositoryView toRepoView(RepositoryEntity e) {
        return new RepositoryView(
                e.getId(),
                e.getWorkspaceId(),
                e.getProjectId(),
                e.getIntegrationId(),
                e.getExternalRepoId(),
                e.getOwner(),
                e.getName(),
                e.getDefaultBranch(),
                e.getCreatedAt()
        );
    }

    private PipelineMappingView toMappingView(PipelineMappingEntity e) {
        return new PipelineMappingView(
                e.getId(),
                e.getWorkspaceId(),
                e.getRepositoryId(),
                e.getBranchPattern(),
                e.getJenkinsJobName(),
                e.getAutoDeployEnvId(),
                e.isEnabled(),
                e.getCreatedAt()
        );
    }
}
