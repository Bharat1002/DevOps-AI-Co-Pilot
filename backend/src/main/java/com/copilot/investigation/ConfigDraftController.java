package com.copilot.investigation;

import com.copilot.auth.AuthenticatedUser;
import com.copilot.common.web.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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
@RequestMapping("/api/v1/repositories/{repositoryId}/config-drafts")
@Tag(name = "AI Config Drafts", description = "Generate and lint best-practice Dockerfile and Jenkinsfile drafts")
public class ConfigDraftController {

    public record GenerateConfigDraftRequest(
            @NotBlank String artifactType,
            @Nullable List<String> fileTree,
            @Nullable Map<String, String> manifestSnippets,
            @Nullable String existingContent
    ) {}

    private final ConfigDraftService configDraftService;

    public ConfigDraftController(ConfigDraftService configDraftService) {
        this.configDraftService = configDraftService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Draft and statically lint a Dockerfile or Jenkinsfile for a repository")
    public ConfigDraftService.ConfigDraftView generate(
            @PathVariable UUID repositoryId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody GenerateConfigDraftRequest request
    ) {
        return configDraftService.generateDraft(
                repositoryId,
                user.userId(),
                new ConfigDraftService.GenerateConfigDraftCommand(
                        request.artifactType(),
                        request.fileTree() != null ? request.fileTree() : List.of(),
                        request.manifestSnippets() != null ? request.manifestSnippets() : Map.of(),
                        request.existingContent()
                )
        );
    }

    @GetMapping
    @Operation(summary = "List generated config drafts for a repository")
    public PageResponse<ConfigDraftService.ConfigDraftView> list(
            @PathVariable UUID repositoryId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return configDraftService.listDrafts(repositoryId, user.userId(), page, size);
    }

    @PostMapping("/{draftId}/discard")
    @Operation(summary = "Discard a previously generated config draft")
    public ConfigDraftService.ConfigDraftView discard(
            @PathVariable UUID repositoryId,
            @PathVariable UUID draftId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return configDraftService.discardDraft(repositoryId, draftId, user.userId());
    }
}
