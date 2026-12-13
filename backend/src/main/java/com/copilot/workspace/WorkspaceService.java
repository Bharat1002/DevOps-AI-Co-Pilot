package com.copilot.workspace;

import com.copilot.audit.AuditService;
import com.copilot.auth.UserEntity;
import com.copilot.auth.UserRepository;
import com.copilot.common.error.ApiException;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class WorkspaceService {

    public record WorkspaceSummary(
            UUID id,
            String name,
            String slug,
            UUID ownerUserId,
            WorkspaceRole role,
            Instant createdAt
    ) {}

    public record WorkspaceMemberView(
            UUID userId,
            String email,
            String displayName,
            WorkspaceRole role,
            Instant joinedAt
    ) {}

    public record ProjectView(
            UUID id,
            UUID workspaceId,
            String name,
            String slug,
            @Nullable String description,
            Instant createdAt
    ) {}

    private final WorkspaceRepository workspaceRepository;
    private final WorkspaceMemberRepository memberRepository;
    private final ProjectRepository projectRepository;
    private final UserRepository userRepository;
    private final AuditService auditService;

    public WorkspaceService(
            WorkspaceRepository workspaceRepository,
            WorkspaceMemberRepository memberRepository,
            ProjectRepository projectRepository,
            UserRepository userRepository,
            AuditService auditService
    ) {
        this.workspaceRepository = workspaceRepository;
        this.memberRepository = memberRepository;
        this.projectRepository = projectRepository;
        this.userRepository = userRepository;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<WorkspaceSummary> listForUser(UUID userId) {
        List<WorkspaceMemberEntity> memberships = memberRepository.findByIdUserId(userId);
        if (memberships.isEmpty()) {
            return List.of();
        }
        Map<UUID, WorkspaceRole> roleByWorkspace = memberships.stream()
                .collect(java.util.stream.Collectors.toMap(
                        WorkspaceMemberEntity::getWorkspaceId,
                        WorkspaceMemberEntity::getRole
                ));
        List<UUID> workspaceIds = List.copyOf(roleByWorkspace.keySet());
        return workspaceRepository.findAllByIdInOrderByCreatedAtDesc(workspaceIds).stream()
                .map(ws -> new WorkspaceSummary(
                        ws.getId(),
                        ws.getName(),
                        ws.getSlug(),
                        ws.getOwnerUserId(),
                        roleByWorkspace.get(ws.getId()),
                        ws.getCreatedAt()
                ))
                .toList();
    }

    @Transactional
    public WorkspaceSummary createWorkspace(UUID actorUserId, String name, String slug) {
        String normalizedSlug = normalizeSlug(slug);
        if (workspaceRepository.existsBySlugIgnoreCase(normalizedSlug)) {
            throw ApiException.conflict("workspace-slug-exists", "Workspace slug already exists: " + normalizedSlug);
        }

        WorkspaceEntity workspace = workspaceRepository.save(new WorkspaceEntity(name.trim(), normalizedSlug, actorUserId));
        memberRepository.save(new WorkspaceMemberEntity(workspace.getId(), actorUserId, WorkspaceRole.ADMIN));

        auditService.record(
                workspace.getId(),
                actorUserId,
                "WORKSPACE_CREATED",
                "WORKSPACE",
                workspace.getId().toString(),
                AuditService.OUTCOME_SUCCESS,
                Map.of("slug", normalizedSlug, "name", workspace.getName())
        );

        return new WorkspaceSummary(
                workspace.getId(),
                workspace.getName(),
                workspace.getSlug(),
                workspace.getOwnerUserId(),
                WorkspaceRole.ADMIN,
                workspace.getCreatedAt()
        );
    }

    @Transactional(readOnly = true)
    public List<WorkspaceMemberView> listMembers(UUID workspaceId) {
        List<WorkspaceMemberEntity> members = memberRepository.findByIdWorkspaceIdOrderByCreatedAtAsc(workspaceId);
        List<UUID> userIds = members.stream().map(WorkspaceMemberEntity::getUserId).toList();
        Map<UUID, UserEntity> usersById = userRepository.findAllById(userIds).stream()
                .collect(java.util.stream.Collectors.toMap(UserEntity::getId, u -> u));

        return members.stream()
                .map(m -> {
                    UserEntity u = usersById.get(m.getUserId());
                    return new WorkspaceMemberView(
                            m.getUserId(),
                            u != null ? u.getEmail() : "",
                            u != null ? u.getDisplayName() : "",
                            m.getRole(),
                            m.getCreatedAt()
                    );
                })
                .toList();
    }

    @Transactional
    public WorkspaceMemberView addMember(UUID workspaceId, UUID actorUserId, String email, WorkspaceRole role) {
        UserEntity target = userRepository.findByEmailIgnoreCase(email.trim())
                .orElseThrow(() -> ApiException.notFound("User not found for email: " + email));

        WorkspaceMemberId memberId = new WorkspaceMemberId(workspaceId, target.getId());
        if (memberRepository.existsById(memberId)) {
            throw ApiException.conflict("member-already-exists", "User is already a member of this workspace.");
        }

        WorkspaceMemberEntity saved = memberRepository.save(new WorkspaceMemberEntity(workspaceId, target.getId(), role));
        auditService.record(
                workspaceId,
                actorUserId,
                "WORKSPACE_MEMBER_ADDED",
                "WORKSPACE_MEMBER",
                target.getId().toString(),
                AuditService.OUTCOME_SUCCESS,
                Map.of("targetEmail", target.getEmail(), "role", role.name())
        );

        return new WorkspaceMemberView(
                target.getId(),
                target.getEmail(),
                target.getDisplayName(),
                saved.getRole(),
                saved.getCreatedAt()
        );
    }

    @Transactional
    public WorkspaceMemberView updateMemberRole(
            UUID workspaceId,
            UUID actorUserId,
            UUID targetUserId,
            WorkspaceRole newRole
    ) {
        WorkspaceMemberEntity member = memberRepository.findByIdWorkspaceIdAndIdUserId(workspaceId, targetUserId)
                .orElseThrow(() -> ApiException.notFound("Workspace member not found."));

        WorkspaceRole previousRole = member.getRole();
        member.setRole(newRole);
        WorkspaceMemberEntity saved = memberRepository.save(member);

        UserEntity target = userRepository.findById(targetUserId)
                .orElseThrow(() -> ApiException.notFound("User not found."));

        auditService.record(
                workspaceId,
                actorUserId,
                "WORKSPACE_MEMBER_ROLE_UPDATED",
                "WORKSPACE_MEMBER",
                targetUserId.toString(),
                AuditService.OUTCOME_SUCCESS,
                Map.of("previousRole", previousRole.name(), "newRole", newRole.name())
        );

        return new WorkspaceMemberView(
                target.getId(),
                target.getEmail(),
                target.getDisplayName(),
                saved.getRole(),
                saved.getCreatedAt()
        );
    }

    @Transactional(readOnly = true)
    public List<ProjectView> listProjects(UUID workspaceId) {
        return projectRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId).stream()
                .map(this::toProjectView)
                .toList();
    }

    @Transactional
    public ProjectView createProject(
            UUID workspaceId,
            UUID actorUserId,
            String name,
            String slug,
            @Nullable String description
    ) {
        String normalizedSlug = normalizeSlug(slug);
        if (projectRepository.existsByWorkspaceIdAndSlugIgnoreCase(workspaceId, normalizedSlug)) {
            throw ApiException.conflict("project-slug-exists", "Project slug already exists in workspace: " + normalizedSlug);
        }

        ProjectEntity project = projectRepository.save(
                new ProjectEntity(workspaceId, name.trim(), normalizedSlug, description)
        );
        auditService.record(
                workspaceId,
                actorUserId,
                "PROJECT_CREATED",
                "PROJECT",
                project.getId().toString(),
                AuditService.OUTCOME_SUCCESS,
                Map.of("slug", normalizedSlug, "name", project.getName())
        );
        return toProjectView(project);
    }

    private ProjectView toProjectView(ProjectEntity entity) {
        return new ProjectView(
                entity.getId(),
                entity.getWorkspaceId(),
                entity.getName(),
                entity.getSlug(),
                entity.getDescription(),
                entity.getCreatedAt()
        );
    }

    private String normalizeSlug(String slug) {
        String normalized = slug.trim().toLowerCase(Locale.ROOT);
        if (!normalized.matches("^[a-z0-9][a-z0-9-]{1,62}[a-z0-9]$")) {
            throw ApiException.badRequest(
                    "invalid-slug",
                    "Slug must be 3-64 lowercase alphanumeric characters or hyphens."
            );
        }
        return normalized;
    }
}
