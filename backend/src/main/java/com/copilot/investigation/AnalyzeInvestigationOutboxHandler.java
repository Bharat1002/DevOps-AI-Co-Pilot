package com.copilot.investigation;

import com.copilot.outbox.OutboxEventEntity;
import com.copilot.outbox.OutboxEventHandler;
import com.copilot.outbox.OutboxService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Component
public class AnalyzeInvestigationOutboxHandler implements OutboxEventHandler {

    private static final Logger log = LoggerFactory.getLogger(AnalyzeInvestigationOutboxHandler.class);

    private final InvestigationRepository investigationRepository;
    private final InvestigationEvidenceRepository evidenceRepository;
    private final AiAnalysisRepository aiAnalysisRepository;
    private final AiServiceClient aiServiceClient;
    private final WorkspaceTokenQuotaService quotaService;
    private final LocalRuleBasedFallbackService localFallbackService;
    private final JsonMapper jsonMapper;

    public AnalyzeInvestigationOutboxHandler(
            InvestigationRepository investigationRepository,
            InvestigationEvidenceRepository evidenceRepository,
            AiAnalysisRepository aiAnalysisRepository,
            AiServiceClient aiServiceClient,
            WorkspaceTokenQuotaService quotaService,
            LocalRuleBasedFallbackService localFallbackService,
            JsonMapper jsonMapper
    ) {
        this.investigationRepository = investigationRepository;
        this.evidenceRepository = evidenceRepository;
        this.aiAnalysisRepository = aiAnalysisRepository;
        this.aiServiceClient = aiServiceClient;
        this.quotaService = quotaService;
        this.localFallbackService = localFallbackService;
        this.jsonMapper = jsonMapper;
    }

    @Override
    public String eventType() {
        return OutboxService.EVENT_ANALYZE_INVESTIGATION;
    }

    @Override
    @Transactional
    public void handle(OutboxEventEntity event) {
        Map<String, Object> payload = event.getPayloadJson();
        UUID investigationId = UUID.fromString(String.valueOf(payload.get("investigationId")));
        String subjectType = String.valueOf(payload.getOrDefault("subjectType", "PIPELINE_EXECUTION"));

        InvestigationEntity investigation = investigationRepository.findById(investigationId).orElse(null);
        if (investigation == null) {
            return;
        }
        if (investigation.getStatus() == InvestigationStatus.COMPLETED
                || investigation.getStatus() == InvestigationStatus.COMPLETED_FALLBACK) {
            return;
        }

        List<InvestigationEvidenceEntity> evidence = evidenceRepository
                .findByInvestigationIdOrderByEvidenceCodeAsc(investigationId);
        if (evidence.isEmpty()) {
            investigation.setStatus(InvestigationStatus.FAILED);
            investigation.setCompletedAt(Instant.now());
            investigationRepository.save(investigation);
            return;
        }

        investigation.setStatus(InvestigationStatus.ANALYZING);
        investigationRepository.save(investigation);

        List<AiServiceClient.EvidenceInput> evidenceInputs = evidence.stream()
                .map(e -> new AiServiceClient.EvidenceInput(
                        e.getEvidenceCode(),
                        e.getSourceType(),
                        e.getSourceRef(),
                        e.getRedactedExcerpt()
                ))
                .toList();

        Set<String> validCodes = evidence.stream()
                .map(InvestigationEvidenceEntity::getEvidenceCode)
                .collect(Collectors.toSet());

        String correlationId = event.getCorrelationId() != null ? event.getCorrelationId() : investigationId.toString();

        AiServiceClient.AnalyzeResponse response;
        if (!quotaService.hasRemainingQuota(investigation.getWorkspaceId())) {
            log.warn("Workspace {} exceeded daily AI token quota; using deterministic fallback",
                    investigation.getWorkspaceId());
            response = localFallbackService.analyzeLocally(
                    investigation, subjectType, evidence, "Workspace daily token quota reached");
        } else {
            try {
                var req = new AiServiceClient.AnalyzeRequest(
                        investigationId.toString(),
                        subjectType,
                        payload,
                        evidenceInputs
                );
                AiServiceClient.AnalyzeResponse candidate = aiServiceClient.analyzeInvestigation(
                        investigation.getWorkspaceId().toString(),
                        correlationId,
                        req
                );
                if (!citationsValid(candidate.rca(), validCodes)) {
                    log.warn("Control plane rejected AI response with invalid citations for investigation {}; using fallback",
                            investigationId);
                    response = localFallbackService.analyzeLocally(
                            investigation, subjectType, evidence, "Control-plane citation validation failed");
                } else {
                    response = candidate;
                    quotaService.recordTokens(
                            investigation.getWorkspaceId(),
                            (long) response.prompt_tokens() + response.completion_tokens()
                    );
                }
            } catch (Exception ex) {
                log.warn("AI service unreachable for investigation {}; degrading cleanly to COMPLETED_FALLBACK: {}",
                        investigationId, ex.getMessage());
                response = localFallbackService.analyzeLocally(
                        investigation, subjectType, evidence, ex.getMessage() != null ? ex.getMessage() : "AI service error");
            }
        }

        Map<String, Object> structuredMap = jsonMapper.convertValue(response.rca(), new TypeReference<>() {});
        aiAnalysisRepository.save(new AiAnalysisEntity(
                investigationId,
                response.analysis_mode(),
                response.provider(),
                response.model(),
                response.prompt_version(),
                structuredMap,
                response.prompt_tokens(),
                response.completion_tokens(),
                BigDecimal.valueOf(response.estimated_cost_usd()),
                response.latency_ms()
        ));

        boolean isFallback = "RULE_BASED_FALLBACK".equals(response.analysis_mode());
        investigation.setStatus(isFallback ? InvestigationStatus.COMPLETED_FALLBACK : InvestigationStatus.COMPLETED);
        investigation.setFailureCategory(response.rca().failure_category());
        investigation.setSeverity(response.rca().severity());
        investigation.setRollbackRecommended(response.rca().rollback_recommended());
        investigation.setCompletedAt(Instant.now());
        investigationRepository.save(investigation);

        log.info("Completed investigation {} status={} category={} rollback={}",
                investigationId, investigation.getStatus(), investigation.getFailureCategory(),
                investigation.isRollbackRecommended());
    }

    private boolean citationsValid(AiServiceClient.RcaPayloadDto rca, Set<String> validCodes) {
        if (rca == null || rca.probable_causes() == null || rca.probable_causes().isEmpty()) {
            return false;
        }
        for (var cause : rca.probable_causes()) {
            if (cause.evidence_ids() == null || cause.evidence_ids().isEmpty()) {
                return false;
            }
            for (String code : cause.evidence_ids()) {
                if (!validCodes.contains(code)) {
                    return false;
                }
            }
        }
        return true;
    }
}
