package com.copilot.investigation;

import com.copilot.audit.AuditService;
import com.copilot.common.web.CorrelationIdFilter;
import com.copilot.common.web.PageResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class AssistantService {

    private static final Logger log = LoggerFactory.getLogger(AssistantService.class);

    public record AssistantQueryView(
            UUID id,
            UUID workspaceId,
            String question,
            List<Map<String, Object>> toolsInvoked,
            String answerMarkdown,
            List<Map<String, Object>> citedResources,
            int tokensUsed,
            int latencyMs,
            Instant createdAt
    ) {}

    private final AiServiceClient aiServiceClient;
    private final AssistantToolExecutor toolExecutor;
    private final AssistantQueryRepository queryRepository;
    private final AuditService auditService;

    public AssistantService(
            AiServiceClient aiServiceClient,
            AssistantToolExecutor toolExecutor,
            AssistantQueryRepository queryRepository,
            AuditService auditService
    ) {
        this.aiServiceClient = aiServiceClient;
        this.toolExecutor = toolExecutor;
        this.queryRepository = queryRepository;
        this.auditService = auditService;
    }

    @Transactional
    public AssistantQueryView ask(UUID workspaceId, UUID userId, String question) {
        long startNs = System.nanoTime();
        String correlationId = CorrelationIdFilter.currentCorrelationId(null);

        List<AiServiceClient.AssistantToolCallDto> plannedCalls;
        try {
            var plan = aiServiceClient.planAssistant(
                    workspaceId.toString(),
                    correlationId,
                    new AiServiceClient.AssistantPlanRequestDto(question, Map.of("workspaceId", workspaceId.toString()))
            );
            plannedCalls = plan.tool_calls() != null ? plan.tool_calls() : List.of();
        } catch (Exception ex) {
            log.warn("AI assistant planner unavailable; using deterministic default read-only lookup: {}", ex.getMessage());
            plannedCalls = List.of(
                    new AiServiceClient.AssistantToolCallDto("list_deployments", Map.of("limit", 10)),
                    new AiServiceClient.AssistantToolCallDto("get_investigation_summary", Map.of("limit", 5))
            );
        }

        // Execute ONLY allowlisted read-only tools strictly scoped to caller's workspaceId
        List<AiServiceClient.AssistantToolResultDto> toolResults = new ArrayList<>();
        List<Map<String, Object>> toolsInvokedLog = new ArrayList<>();
        for (AiServiceClient.AssistantToolCallDto call : plannedCalls.stream().limit(3).toList()) {
            AiServiceClient.AssistantToolResultDto result = toolExecutor.executeTool(workspaceId, call);
            toolResults.add(result);
            Map<String, Object> invMeta = new LinkedHashMap<>();
            invMeta.put("toolName", result.tool_name());
            invMeta.put("recordCount", result.records().size());
            toolsInvokedLog.add(invMeta);
        }

        String answerMarkdown;
        List<Map<String, Object>> citedResources = new ArrayList<>();
        int tokensUsed = 0;

        try {
            var synthesized = aiServiceClient.synthesizeAssistant(
                    workspaceId.toString(),
                    correlationId,
                    new AiServiceClient.AssistantSynthesizeRequestDto(question, toolResults)
            );
            answerMarkdown = synthesized.answer_markdown();
            tokensUsed = synthesized.prompt_tokens() + synthesized.completion_tokens();
            if (synthesized.cited_resources() != null) {
                for (var c : synthesized.cited_resources()) {
                    citedResources.add(Map.of(
                            "resourceType", c.resource_type(),
                            "resourceId", c.resource_id(),
                            "label", c.label()
                    ));
                }
            }
        } catch (Exception ex) {
            log.warn("AI assistant synthesizer unavailable; returning local structured summary: {}", ex.getMessage());
            StringBuilder fallback = new StringBuilder("### Workspace Operational Summary (Local Fallback)\n");
            for (var r : toolResults) {
                fallback.append("- `").append(r.tool_name()).append("`: ")
                        .append(r.records().size()).append(" record(s) found in your workspace.\n");
            }
            answerMarkdown = fallback.toString();
        }

        int latencyMs = Math.max(1, (int) ((System.nanoTime() - startNs) / 1_000_000L));
        AssistantQueryEntity saved = queryRepository.save(new AssistantQueryEntity(
                workspaceId,
                userId,
                question.trim(),
                toolsInvokedLog,
                answerMarkdown,
                citedResources,
                tokensUsed,
                latencyMs
        ));

        auditService.record(
                workspaceId,
                userId,
                "ASSISTANT_QUERY_EXECUTED",
                "ASSISTANT_QUERY",
                saved.getId().toString(),
                AuditService.OUTCOME_SUCCESS,
                Map.of("toolsInvoked", toolsInvokedLog.size(), "tokensUsed", tokensUsed)
        );

        return toView(saved);
    }

    @Transactional(readOnly = true)
    public PageResponse<AssistantQueryView> history(UUID workspaceId, int page, int size) {
        var result = queryRepository
                .findByWorkspaceIdOrderByCreatedAtDesc(workspaceId, PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, 50)))
                .map(this::toView);
        return PageResponse.from(result);
    }

    private AssistantQueryView toView(AssistantQueryEntity e) {
        return new AssistantQueryView(
                e.getId(),
                e.getWorkspaceId(),
                e.getQuestionText(),
                e.getToolsInvokedJson(),
                e.getAnswerMarkdown(),
                e.getCitedResourceIdsJson(),
                e.getTokensUsed(),
                e.getLatencyMs(),
                e.getCreatedAt()
        );
    }
}
