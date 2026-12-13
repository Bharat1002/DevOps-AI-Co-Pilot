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
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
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
@RequestMapping("/api/v1/workspaces/{workspaceId}/integrations")
@Tag(name = "Integrations", description = "Encrypted GitHub & Jenkins integration vault")
public class IntegrationController {

    public record CreateIntegrationRequest(
            @NotNull IntegrationProvider provider,
            @NotBlank @Size(min = 2, max = 120) String name,
            @NotBlank @Size(max = 512) String baseUrl,
            @NotBlank @Size(max = 4096) String secret,
            @Nullable @Size(max = 4096) String webhookSecret
    ) {}

    private final IntegrationService integrationService;

    public IntegrationController(IntegrationService integrationService) {
        this.integrationService = integrationService;
    }

    @GetMapping
    @PreAuthorize("@workspaceAuth.hasWorkspaceRole(#workspaceId, 'VIEWER')")
    @Operation(summary = "List integrations in a workspace (secrets are never returned)")
    public List<IntegrationService.IntegrationView> list(@PathVariable UUID workspaceId) {
        return integrationService.list(workspaceId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@workspaceAuth.hasWorkspaceRole(#workspaceId, 'ADMIN')")
    @Operation(summary = "Create an encrypted GitHub or Jenkins integration (ADMIN only)")
    public IntegrationService.IntegrationView create(
            @PathVariable UUID workspaceId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody CreateIntegrationRequest request
    ) {
        return integrationService.create(
                workspaceId,
                user.userId(),
                request.provider(),
                request.name(),
                request.baseUrl(),
                request.secret(),
                request.webhookSecret()
        );
    }

    @PostMapping("/{integrationId}/test")
    @PreAuthorize("@workspaceAuth.hasWorkspaceRole(#workspaceId, 'ADMIN')")
    @Operation(summary = "Test connectivity of a stored integration (ADMIN only)")
    public IntegrationService.IntegrationTestResult test(
            @PathVariable UUID workspaceId,
            @PathVariable UUID integrationId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return integrationService.testConnection(workspaceId, integrationId, user.userId());
    }

    @DeleteMapping("/{integrationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@workspaceAuth.hasWorkspaceRole(#workspaceId, 'ADMIN')")
    @Operation(summary = "Delete an integration (ADMIN only)")
    public void delete(
            @PathVariable UUID workspaceId,
            @PathVariable UUID integrationId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        integrationService.delete(workspaceId, integrationId, user.userId());
    }
}
