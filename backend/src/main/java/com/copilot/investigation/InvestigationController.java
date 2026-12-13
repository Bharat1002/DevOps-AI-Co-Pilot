package com.copilot.investigation;

import com.copilot.auth.AuthenticatedUser;
import com.copilot.common.web.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Investigations", description = "Evidence-grounded AI root-cause analysis (RCA) and fallback triage")
public class InvestigationController {

    private final InvestigationService investigationService;

    public InvestigationController(InvestigationService investigationService) {
        this.investigationService = investigationService;
    }

    @PostMapping("/pipeline-executions/{executionId}/investigations")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Trigger an AI investigation for a pipeline execution (DEVELOPER+)")
    public InvestigationService.InvestigationDetailView investigateExecution(
            @PathVariable UUID executionId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return investigationService.triggerForExecution(executionId, user.userId());
    }

    @PostMapping("/deployments/{deploymentId}/investigations")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Trigger an AI investigation for a deployment (DEVELOPER+)")
    public InvestigationService.InvestigationDetailView investigateDeployment(
            @PathVariable UUID deploymentId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return investigationService.triggerForDeployment(deploymentId, user.userId());
    }

    @GetMapping("/investigations/{investigationId}")
    @Operation(summary = "Get structured RCA, cited evidence excerpts, and incident similarity count")
    public InvestigationService.InvestigationDetailView getInvestigation(
            @PathVariable UUID investigationId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return investigationService.getInvestigation(investigationId, user.userId());
    }

    @GetMapping("/projects/{projectId}/investigations")
    @Operation(summary = "List investigations for a project")
    public PageResponse<InvestigationService.InvestigationDetailView> listByProject(
            @PathVariable UUID projectId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return investigationService.listByProject(projectId, user.userId(), page, size);
    }
}
