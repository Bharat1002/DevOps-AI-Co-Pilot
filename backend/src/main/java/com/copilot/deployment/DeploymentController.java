package com.copilot.deployment;

import com.copilot.auth.AuthenticatedUser;
import com.copilot.common.web.PageResponse;
import com.copilot.investigation.AiServiceClient;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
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

    public record RollbackDeploymentRequest(
            @NotNull UUID targetDeploymentId,
            @NotBlank @Size(max = 128) String confirmationToken,
            @NotBlank @Size(min = 5, max = 500) String reason
    ) {}

    private final DeploymentLifecycleService deploymentService;
    private final DeploymentRollbackService rollbackService;
    private final DeploymentReportService reportService;

    public DeploymentController(
            DeploymentLifecycleService deploymentService,
            DeploymentRollbackService rollbackService,
            DeploymentReportService reportService
    ) {
        this.deploymentService = deploymentService;
        this.rollbackService = rollbackService;
        this.reportService = reportService;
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

    @GetMapping("/deployments/{deploymentId}/risk")
    @Operation(summary = "Compute Stage A explainable deployment risk score")
    public AiServiceClient.RiskScoreResponseDto getDeploymentRisk(
            @PathVariable UUID deploymentId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return reportService.assessRisk(deploymentId, user.userId());
    }

    @GetMapping("/deployments/{deploymentId}/report")
    @Operation(summary = "Download deployment report as JSON or Markdown (?format=markdown)")
    public ResponseEntity<?> getDeploymentReport(
            @PathVariable UUID deploymentId,
            @RequestParam(defaultValue = "json") String format,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        DeploymentReportService.DeploymentReport report = reportService.generateReport(deploymentId, user.userId());
        if ("markdown".equalsIgnoreCase(format) || "md".equalsIgnoreCase(format)) {
            String markdown = reportService.renderMarkdown(report);
            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType("text/markdown; charset=utf-8"))
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            "attachment; filename=\"deployment-report-" + deploymentId + ".md\"")
                    .body(markdown);
        }
        return ResponseEntity.ok(report);
    }

    @GetMapping("/deployments/{deploymentId}/rollback-candidates")
    @Operation(summary = "List verified prior healthy deployments eligible as rollback targets")
    public List<DeploymentLifecycleService.DeploymentView> listRollbackCandidates(
            @PathVariable UUID deploymentId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return rollbackService.listRollbackCandidates(deploymentId, user.userId());
    }

    @PostMapping("/deployments/{deploymentId}/rollback")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Execute an approval-gated rollback to a verified prior sha256 digest (DEVOPS_ENGINEER+)")
    public DeploymentLifecycleService.DeploymentView rollback(
            @PathVariable UUID deploymentId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader(value = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
            @Valid @RequestBody RollbackDeploymentRequest request
    ) {
        return rollbackService.executeRollback(
                deploymentId,
                request.targetDeploymentId(),
                request.confirmationToken(),
                request.reason(),
                user.userId(),
                idempotencyKey
        );
    }
}
