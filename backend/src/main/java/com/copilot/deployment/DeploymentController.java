package com.copilot.deployment;

import com.copilot.auth.AuthenticatedUser;
import com.copilot.common.web.PageResponse;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Deployments & Environments", description = "Scoped Docker deployments, health verification, and environment management")
public class DeploymentController {

    public record CreateEnvironmentRequest(
            @NotBlank @Size(max = 32) String name,
            @Nullable Map<String, Object> targetConfig,
            @Nullable Boolean requiresApproval
    ) {}

    public record TriggerDeploymentRequest(
            @NotNull UUID environmentId,
            @Nullable UUID executionId,
            @NotBlank @Size(max = 255) String imageRepository,
            @NotBlank @Size(max = 128) String imageTag,
            @NotBlank @Size(max = 128) String imageDigest,
            @Nullable Map<String, String> envOverrides
    ) {}

    private final DeploymentLifecycleService deploymentService;

    public DeploymentController(DeploymentLifecycleService deploymentService) {
        this.deploymentService = deploymentService;
    }

    @GetMapping("/projects/{projectId}/environments")
    @Operation(summary = "List environments for a project")
    public List<DeploymentLifecycleService.EnvironmentView> listEnvironments(
            @PathVariable UUID projectId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return deploymentService.listEnvironments(projectId, user.userId());
    }

    @PostMapping("/projects/{projectId}/environments")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a target environment (DEV, STAGING, PROD) (DEVOPS_ENGINEER+)")
    public DeploymentLifecycleService.EnvironmentView createEnvironment(
            @PathVariable UUID projectId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody CreateEnvironmentRequest request
    ) {
        return deploymentService.createEnvironment(
                projectId,
                user.userId(),
                request.name(),
                request.targetConfig(),
                Boolean.TRUE.equals(request.requiresApproval())
        );
    }

    @GetMapping("/projects/{projectId}/deployments")
    @Operation(summary = "List deployments for a project")
    public PageResponse<DeploymentLifecycleService.DeploymentView> listDeployments(
            @PathVariable UUID projectId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return deploymentService.listDeployments(projectId, user.userId(), page, size);
    }

    @PostMapping("/projects/{projectId}/deployments")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Deploy an immutable image digest to an environment via docker-socket-proxy (DEVOPS_ENGINEER+)")
    public DeploymentLifecycleService.DeploymentView deploy(
            @PathVariable UUID projectId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody TriggerDeploymentRequest request
    ) {
        return deploymentService.deployImage(
                projectId,
                request.environmentId(),
                request.executionId(),
                user.userId(),
                request.imageRepository(),
                request.imageTag(),
                request.imageDigest(),
                request.envOverrides(),
                null
        );
    }

    @GetMapping("/deployments/{deploymentId}")
    @Operation(summary = "Get deployment details and health probe history")
    public DeploymentLifecycleService.DeploymentView getDeployment(
            @PathVariable UUID deploymentId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return deploymentService.getDeployment(deploymentId, user.userId());
    }
}
