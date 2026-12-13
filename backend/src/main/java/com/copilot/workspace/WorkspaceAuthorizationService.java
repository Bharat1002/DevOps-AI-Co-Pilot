package com.copilot.workspace;

import com.copilot.auth.AuthenticatedUser;
import com.copilot.common.error.ApiException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service("workspaceAuth")
public class WorkspaceAuthorizationService {

    private final WorkspaceMemberRepository memberRepository;
    private final ProjectRepository projectRepository;

    public WorkspaceAuthorizationService(
            WorkspaceMemberRepository memberRepository,
            ProjectRepository projectRepository
    ) {
        this.memberRepository = memberRepository;
        this.projectRepository = projectRepository;
    }

    @Transactional(readOnly = true)
    public boolean hasWorkspaceRole(UUID workspaceId, String minRoleName) {
        AuthenticatedUser user = currentUserOrNull();
        if (user == null) {
            return false;
        }
        WorkspaceRole minRole = WorkspaceRole.valueOf(minRoleName);
        return memberRepository.findByIdWorkspaceIdAndIdUserId(workspaceId, user.userId())
                .map(member -> member.getRole().satisfies(minRole))
                .orElse(false);
    }

    @Transactional(readOnly = true)
    public boolean hasProjectRole(UUID projectId, String minRoleName) {
        AuthenticatedUser user = currentUserOrNull();
        if (user == null) {
            return false;
        }
        WorkspaceRole minRole = WorkspaceRole.valueOf(minRoleName);
        return projectRepository.findById(projectId)
                .flatMap(p -> memberRepository.findByIdWorkspaceIdAndIdUserId(p.getWorkspaceId(), user.userId()))
                .map(member -> member.getRole().satisfies(minRole))
                .orElse(false);
    }

    @Transactional(readOnly = true)
    public WorkspaceRole requireRole(UUID workspaceId, UUID userId, WorkspaceRole minRole) {
        return memberRepository.findByIdWorkspaceIdAndIdUserId(workspaceId, userId)
                .filter(member -> member.getRole().satisfies(minRole))
                .map(WorkspaceMemberEntity::getRole)
                .orElseThrow(() -> new AccessDeniedException(
                        "Insufficient workspace permissions; required role: " + minRole));
    }

    @Transactional(readOnly = true)
    public ProjectEntity requireProjectAccess(UUID projectId, UUID userId, WorkspaceRole minRole) {
        ProjectEntity project = projectRepository.findById(projectId)
                .orElseThrow(() -> new AccessDeniedException("Project not found or access denied"));
        requireRole(project.getWorkspaceId(), userId, minRole);
        return project;
    }

    public AuthenticatedUser requireCurrentUser() {
        AuthenticatedUser user = currentUserOrNull();
        if (user == null) {
            throw ApiException.unauthorized("Authentication is required.");
        }
        return user;
    }

    private AuthenticatedUser currentUserOrNull() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof AuthenticatedUser user) {
            return user;
        }
        return null;
    }
}
