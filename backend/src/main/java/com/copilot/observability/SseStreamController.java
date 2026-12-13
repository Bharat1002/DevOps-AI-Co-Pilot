package com.copilot.observability;

import com.copilot.auth.AuthenticatedUser;
import com.copilot.pipeline.PipelineService;
import com.copilot.workspace.WorkspaceAuthorizationService;
import com.copilot.workspace.WorkspaceRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Realtime SSE", description = "Cookie-authenticated Server-Sent Events for workspace updates and live build logs")
public class SseStreamController {

    private final SseEventBroker sseBroker;
    private final WorkspaceAuthorizationService authService;
    private final PipelineService pipelineService;

    public SseStreamController(
            SseEventBroker sseBroker,
            WorkspaceAuthorizationService authService,
            PipelineService pipelineService
    ) {
        this.sseBroker = sseBroker;
        this.authService = authService;
        this.pipelineService = pipelineService;
    }

    @GetMapping(value = "/workspaces/{workspaceId}/events/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "Stream live workspace pipeline/deployment/investigation events via SSE")
    public SseEmitter streamWorkspaceEvents(
            @PathVariable UUID workspaceId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        authService.requireRole(workspaceId, user.userId(), WorkspaceRole.VIEWER);
        return sseBroker.subscribeWorkspaceEvents(workspaceId);
    }

    @GetMapping(value = "/pipeline-executions/{executionId}/logs/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "Stream live build console logs for a pipeline execution via SSE")
    public SseEmitter streamExecutionLogs(
            @PathVariable UUID executionId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        PipelineService.ExecutionLogResponse existing = pipelineService.getExecutionLogs(executionId, user.userId());
        return sseBroker.subscribeExecutionLogs(executionId, existing.content());
    }
}
