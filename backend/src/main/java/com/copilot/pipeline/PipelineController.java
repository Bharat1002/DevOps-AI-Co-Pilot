package com.copilot.pipeline;

import com.copilot.auth.AuthenticatedUser;
import com.copilot.common.web.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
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

import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Pipelines", description = "Pipeline trigger, execution history, stage status, logs, and reruns")
public class PipelineController {

    public record TriggerPipelineRequest(
            @NotBlank @Size(max = 255) String branch,
            @Nullable @Size(max = 64) String commitSha,
            @Nullable @Size(max = 1000) String commitMessage
    ) {}

    private final PipelineService pipelineService;

    public PipelineController(PipelineService pipelineService) {
        this.pipelineService = pipelineService;
    }

    @PostMapping("/repositories/{repositoryId}/pipelines/trigger")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Manually trigger a mapped Jenkins pipeline (DEVELOPER+, Idempotency-Key supported)")
    public PipelineService.ExecutionView trigger(
            @PathVariable UUID repositoryId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader(value = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
            @Valid @RequestBody TriggerPipelineRequest request
    ) {
        return pipelineService.triggerManual(
                repositoryId,
                user.userId(),
                request.branch(),
                request.commitSha(),
                request.commitMessage(),
                idempotencyKey
        );
    }

    @GetMapping("/projects/{projectId}/pipeline-executions")
    @Operation(summary = "List pipeline executions for a project")
    public PageResponse<PipelineService.ExecutionView> listByProject(
            @PathVariable UUID projectId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return pipelineService.listByProject(projectId, user.userId(), page, size);
    }

    @GetMapping("/pipeline-executions/{executionId}")
    @Operation(summary = "Get a pipeline execution including stage timeline")
    public PipelineService.ExecutionView getExecution(
            @PathVariable UUID executionId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return pipelineService.getExecution(executionId, user.userId());
    }

    @GetMapping("/pipeline-executions/{executionId}/logs")
    @Operation(summary = "Read stored gzipped console logs for a pipeline execution")
    public PipelineService.ExecutionLogResponse getLogs(
            @PathVariable UUID executionId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return pipelineService.getExecutionLogs(executionId, user.userId());
    }

    @PostMapping("/pipeline-executions/{executionId}/rerun")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Rerun an existing pipeline execution (DEVELOPER+, Idempotency-Key supported)")
    public PipelineService.ExecutionView rerun(
            @PathVariable UUID executionId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader(value = "Idempotency-Key", required = false) @Nullable String idempotencyKey
    ) {
        return pipelineService.rerun(executionId, user.userId(), idempotencyKey);
    }
}
