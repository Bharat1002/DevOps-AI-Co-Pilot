package com.copilot.investigation;

import com.copilot.auth.AuthenticatedUser;
import com.copilot.common.web.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/assistant")
@Tag(name = "AI Assistant", description = "Control-plane-mediated, read-only, workspace-scoped natural-language assistant")
public class AssistantController {

    public record AskAssistantRequest(
            @NotBlank @Size(min = 2, max = 1500) String question
    ) {}

    private final AssistantService assistantService;

    public AssistantController(AssistantService assistantService) {
        this.assistantService = assistantService;
    }

    @PostMapping("/query")
    @PreAuthorize("@workspaceAuth.hasWorkspaceRole(#workspaceId, 'VIEWER')")
    @Operation(summary = "Ask a workspace-scoped read-only operational question")
    public AssistantService.AssistantQueryView ask(
            @PathVariable UUID workspaceId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody AskAssistantRequest request
    ) {
        return assistantService.ask(workspaceId, user.userId(), request.question());
    }

    @GetMapping("/history")
    @PreAuthorize("@workspaceAuth.hasWorkspaceRole(#workspaceId, 'VIEWER')")
    @Operation(summary = "List previous assistant queries for this workspace")
    public PageResponse<AssistantService.AssistantQueryView> history(
            @PathVariable UUID workspaceId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return assistantService.history(workspaceId, page, size);
    }
}
