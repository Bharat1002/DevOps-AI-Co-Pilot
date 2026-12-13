package com.copilot.workspace;

import com.copilot.auth.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/workspaces")
@Tag(name = "Workspaces", description = "Multi-tenant workspaces, members, RBAC, and projects")
public class WorkspaceController {

    public record CreateWorkspaceRequest(
            @NotBlank @Size(min = 2, max = 120) String name,
            @NotBlank @Size(min = 3, max = 64) String slug
    ) {}

    public record AddMemberRequest(
            @NotBlank @Email String email,
            @NotNull WorkspaceRole role
    ) {}

    public record UpdateMemberRoleRequest(
            @NotNull WorkspaceRole role
    ) {}

    public record CreateProjectRequest(
            @NotBlank @Size(min = 2, max = 120) String name,
            @NotBlank @Size(min = 3, max = 64) String slug,
            @Nullable @Size(max = 1000) String description
    ) {}

    private final WorkspaceService workspaceService;

    public WorkspaceController(WorkspaceService workspaceService) {
        this.workspaceService = workspaceService;
    }

    @GetMapping
    @Operation(summary = "List workspaces the authenticated user belongs to")
    public List<WorkspaceService.WorkspaceSummary> listWorkspaces(@AuthenticationPrincipal AuthenticatedUser user) {
        return workspaceService.listForUser(user.userId());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a new workspace (creator becomes ADMIN)")
    public WorkspaceService.WorkspaceSummary createWorkspace(
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody CreateWorkspaceRequest request
    ) {
        return workspaceService.createWorkspace(user.userId(), request.name(), request.slug());
    }

    @GetMapping("/{workspaceId}/members")
    @PreAuthorize("@workspaceAuth.hasWorkspaceRole(#workspaceId, 'VIEWER')")
    @Operation(summary = "List members of a workspace")
    public List<WorkspaceService.WorkspaceMemberView> listMembers(@PathVariable UUID workspaceId) {
        return workspaceService.listMembers(workspaceId);
    }

    @PostMapping("/{workspaceId}/members")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@workspaceAuth.hasWorkspaceRole(#workspaceId, 'ADMIN')")
    @Operation(summary = "Add a user to a workspace (ADMIN only)")
    public WorkspaceService.WorkspaceMemberView addMember(
            @PathVariable UUID workspaceId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody AddMemberRequest request
    ) {
        return workspaceService.addMember(workspaceId, user.userId(), request.email(), request.role());
    }

    @PatchMapping("/{workspaceId}/members/{targetUserId}")
    @PreAuthorize("@workspaceAuth.hasWorkspaceRole(#workspaceId, 'ADMIN')")
    @Operation(summary = "Update a workspace member's role (ADMIN only)")
    public WorkspaceService.WorkspaceMemberView updateMemberRole(
            @PathVariable UUID workspaceId,
            @PathVariable UUID targetUserId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody UpdateMemberRoleRequest request
    ) {
        return workspaceService.updateMemberRole(workspaceId, user.userId(), targetUserId, request.role());
    }

    @GetMapping("/{workspaceId}/projects")
    @PreAuthorize("@workspaceAuth.hasWorkspaceRole(#workspaceId, 'VIEWER')")
    @Operation(summary = "List projects in a workspace")
    public List<WorkspaceService.ProjectView> listProjects(@PathVariable UUID workspaceId) {
        return workspaceService.listProjects(workspaceId);
    }

    @PostMapping("/{workspaceId}/projects")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@workspaceAuth.hasWorkspaceRole(#workspaceId, 'DEVOPS_ENGINEER')")
    @Operation(summary = "Create a project in a workspace (DEVOPS_ENGINEER or ADMIN)")
    public WorkspaceService.ProjectView createProject(
            @PathVariable UUID workspaceId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody CreateProjectRequest request
    ) {
        return workspaceService.createProject(
                workspaceId,
                user.userId(),
                request.name(),
                request.slug(),
                request.description()
        );
    }
}
