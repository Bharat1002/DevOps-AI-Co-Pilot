package com.copilot.investigation;

import com.copilot.audit.AuditService;
import com.copilot.common.error.ApiException;
import com.copilot.common.redaction.RedactionService;
import com.copilot.common.web.CorrelationIdFilter;
import com.copilot.common.web.PageResponse;
import com.copilot.integration.RepositoryEntity;
import com.copilot.integration.RepositoryRepository;
import com.copilot.workspace.WorkspaceAuthorizationService;
import com.copilot.workspace.WorkspaceRole;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class ConfigDraftService {

    public record GenerateConfigDraftCommand(
            String artifactType,
            List<String> fileTree,
            Map<String, String> manifestSnippets,
            @Nullable String existingContent
    ) {}

    public record ConfigDraftView(
            UUID id,
            UUID workspaceId,
            UUID repositoryId,
            String artifactType,
            Map<String, Object> detectedStack,
            String generatedContent,
            List<String> diffLines,
            String lintEngine,
            boolean lintPassed,
            List<Map<String, Object>> lintFindings,
            String status,
            int tokensUsed,
            Instant createdAt
    ) {}

    private final RepositoryRepository repositoryRepository;
    private final AiConfigDraftRepository draftRepository;
    private final WorkspaceAuthorizationService workspaceAuth;
    private final RedactionService redactionService;
    private final AiServiceClient aiServiceClient;
    private final WorkspaceTokenQuotaService tokenQuotaService;
    private final AuditService auditService;
    private final String defaultRegistryUrl;

    public ConfigDraftService(
            RepositoryRepository repositoryRepository,
            AiConfigDraftRepository draftRepository,
            WorkspaceAuthorizationService workspaceAuth,
            RedactionService redactionService,
            AiServiceClient aiServiceClient,
            WorkspaceTokenQuotaService tokenQuotaService,
            AuditService auditService,
            @Value("${copilot.registry.url:registry:5000}") String defaultRegistryUrl
    ) {
        this.repositoryRepository = repositoryRepository;
        this.draftRepository = draftRepository;
        this.workspaceAuth = workspaceAuth;
        this.redactionService = redactionService;
        this.aiServiceClient = aiServiceClient;
        this.tokenQuotaService = tokenQuotaService;
        this.auditService = auditService;
        this.defaultRegistryUrl = defaultRegistryUrl;
    }

    @Transactional
    public ConfigDraftView generateDraft(UUID repositoryId, UUID userId, GenerateConfigDraftCommand command) {
        RepositoryEntity repo = repositoryRepository.findById(repositoryId)
                .orElseThrow(() -> ApiException.notFound("Repository not found: " + repositoryId));
        workspaceAuth.requireRole(repo.getWorkspaceId(), userId, WorkspaceRole.DEVELOPER);

        String normalizedType = command.artifactType().trim().toUpperCase(Locale.ROOT);
        if (!normalizedType.equals("DOCKERFILE") && !normalizedType.equals("JENKINSFILE")) {
            throw ApiException.badRequest("invalid-artifact-type", "artifactType must be DOCKERFILE or JENKINSFILE");
        }

        if (!tokenQuotaService.hasRemainingQuota(repo.getWorkspaceId())) {
            throw ApiException.conflict("token-quota-exceeded", "Workspace daily AI token quota exceeded.");
        }

        Map<String, String> redactedSnippets = new LinkedHashMap<>();
        if (command.manifestSnippets() != null) {
            command.manifestSnippets().forEach((k, v) ->
                    redactedSnippets.put(k, redactionService.redact(v)));
        }
        String redactedExisting = command.existingContent() != null
                ? redactionService.redact(command.existingContent())
                : null;

        List<String> fileTree = command.fileTree() != null ? command.fileTree() : List.of();
        String correlationId = CorrelationIdFilter.currentCorrelationId(null);

        AiServiceClient.ConfigGenerateResponseDto aiResponse = aiServiceClient.generateConfig(
                repo.getWorkspaceId().toString(),
                correlationId,
                new AiServiceClient.ConfigGenerateRequestDto(
                        normalizedType,
                        repo.getOwner() + "/" + repo.getName(),
                        fileTree,
                        redactedSnippets,
                        redactedExisting,
                        defaultRegistryUrl
                )
        );

        tokenQuotaService.recordTokens(repo.getWorkspaceId(), aiResponse.tokens_used());

        List<Map<String, Object>> findingsJson = aiResponse.lint_findings() == null
                ? List.of()
                : aiResponse.lint_findings().stream()
                .map(f -> Map.<String, Object>of(
                        "code", f.code(),
                        "severity", f.severity(),
                        "line", f.line(),
                        "message", f.message()
                ))
                .toList();

        String status = aiResponse.lint_passed() ? "VALIDATED" : "DRAFT";
        AiConfigDraftEntity saved = draftRepository.save(new AiConfigDraftEntity(
                repo.getWorkspaceId(),
                repo.getId(),
                userId,
                normalizedType,
                aiResponse.detected_stack() != null ? aiResponse.detected_stack() : Map.of(),
                aiResponse.generated_content(),
                aiResponse.lint_passed(),
                findingsJson,
                status,
                aiResponse.tokens_used()
        ));

        auditService.record(
                repo.getWorkspaceId(),
                userId,
                "CONFIG_DRAFT_GENERATED",
                "AI_CONFIG_DRAFT",
                saved.getId().toString(),
                AuditService.OUTCOME_SUCCESS,
                Map.of(
                        "repositoryId", repo.getId().toString(),
                        "artifactType", normalizedType,
                        "lintPassed", saved.isLintPassed(),
                        "lintEngine", aiResponse.lint_engine() != null ? aiResponse.lint_engine() : "static"
                )
        );

        return toView(saved, aiResponse.diff_lines(), aiResponse.lint_engine());
    }

    @Transactional(readOnly = true)
    public PageResponse<ConfigDraftView> listDrafts(UUID repositoryId, UUID userId, int page, int size) {
        RepositoryEntity repo = repositoryRepository.findById(repositoryId)
                .orElseThrow(() -> ApiException.notFound("Repository not found: " + repositoryId));
        workspaceAuth.requireRole(repo.getWorkspaceId(), userId, WorkspaceRole.VIEWER);

        int boundedSize = Math.min(Math.max(size, 1), 50);
        return PageResponse.from(
                draftRepository.findByRepositoryIdOrderByCreatedAtDesc(
                        repositoryId,
                        PageRequest.of(Math.max(page, 0), boundedSize)
                ).map(e -> toView(e, List.of(), "static"))
        );
    }

    @Transactional
    public ConfigDraftView discardDraft(UUID repositoryId, UUID draftId, UUID userId) {
        RepositoryEntity repo = repositoryRepository.findById(repositoryId)
                .orElseThrow(() -> ApiException.notFound("Repository not found: " + repositoryId));
        workspaceAuth.requireRole(repo.getWorkspaceId(), userId, WorkspaceRole.DEVELOPER);

        AiConfigDraftEntity draft = draftRepository.findByIdAndRepositoryId(draftId, repositoryId)
                .orElseThrow(() -> ApiException.notFound("Config draft not found: " + draftId));
        draft.setStatus("DISCARDED");
        AiConfigDraftEntity saved = draftRepository.save(draft);

        auditService.record(
                repo.getWorkspaceId(),
                userId,
                "CONFIG_DRAFT_DISCARDED",
                "AI_CONFIG_DRAFT",
                saved.getId().toString(),
                AuditService.OUTCOME_SUCCESS,
                Map.of("repositoryId", repositoryId.toString())
        );

        return toView(saved, List.of(), "static");
    }

    private ConfigDraftView toView(AiConfigDraftEntity entity, List<String> diffLines, @Nullable String lintEngine) {
        return new ConfigDraftView(
                entity.getId(),
                entity.getWorkspaceId(),
                entity.getRepositoryId(),
                entity.getArtifactType(),
                entity.getDetectedStackJson(),
                entity.getGeneratedContent(),
                diffLines != null ? diffLines : List.of(),
                lintEngine != null ? lintEngine : "static",
                entity.isLintPassed(),
                entity.getLintFindingsJson(),
                entity.getStatus(),
                entity.getTokensUsed(),
                entity.getCreatedAt()
        );
    }
}
