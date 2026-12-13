package com.copilot.integration;

import com.copilot.auth.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Repositories & Mappings", description = "Imported GitHub repositories and branch-to-Jenkins pipeline mappings")
public class RepositoryController {

    public record ImportRepositoryRequest(
            @NotNull UUID integrationId,
            @NotBlank @Size(max = 128) String owner,
            @NotBlank @Size(max = 128) String name,
            @Nullable @Size(max = 128) String defaultBranch,
            @Nullable @Size(max = 128) String externalRepoId
    ) {}

    public record CreateMappingRequest(
            @NotBlank @Size(max = 255) String branchPattern,
            @NotBlank @Size(max = 255) String jenkinsJobName,
            @Nullable UUID autoDeployEnvId,
            @Nullable Boolean enabled
    ) {}

    private final RepositoryService repositoryService;

    public RepositoryController(RepositoryService repositoryService) {
        this.repositoryService = repositoryService;
    }

    @GetMapping("/projects/{projectId}/repositories")
    @Operation(summary = "List imported repositories for a project")
    public List<RepositoryService.RepositoryView> listRepositories(
            @PathVariable UUID projectId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return repositoryService.listByProject(projectId, user.userId());
    }

    @PostMapping("/projects/{projectId}/repositories/import")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Import a GitHub repository into a project (DEVELOPER+)")
    public RepositoryService.RepositoryView importRepository(
            @PathVariable UUID projectId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody ImportRepositoryRequest request
    ) {
        return repositoryService.importRepository(
                projectId,
                user.userId(),
                request.integrationId(),
                request.owner(),
                request.name(),
                request.defaultBranch(),
                request.externalRepoId()
        );
    }

    @GetMapping("/repositories/{repositoryId}/mappings")
    @Operation(summary = "List branch-to-Jenkins pipeline mappings for a repository")
    public List<RepositoryService.PipelineMappingView> listMappings(
            @PathVariable UUID repositoryId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return repositoryService.listMappings(repositoryId, user.userId());
    }

    @PostMapping("/repositories/{repositoryId}/mappings")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a branch-pattern to Jenkins job mapping (DEVOPS_ENGINEER+)")
    public RepositoryService.PipelineMappingView createMapping(
            @PathVariable UUID repositoryId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody CreateMappingRequest request
    ) {
        return repositoryService.createMapping(
                repositoryId,
                user.userId(),
                request.branchPattern(),
                request.jenkinsJobName(),
                request.autoDeployEnvId(),
                request.enabled() == null || request.enabled()
        );
    }
}
