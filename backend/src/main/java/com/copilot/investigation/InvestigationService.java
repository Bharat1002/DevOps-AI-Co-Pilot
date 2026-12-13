package com.copilot.investigation;

import com.copilot.common.error.ApiException;
import com.copilot.common.web.PageResponse;
import com.copilot.deployment.DeploymentEntity;
import com.copilot.deployment.DeploymentRepository;
import com.copilot.pipeline.PipelineExecutionEntity;
import com.copilot.pipeline.PipelineExecutionRepository;
import com.copilot.workspace.ProjectEntity;
import com.copilot.workspace.WorkspaceAuthorizationService;
import com.copilot.workspace.WorkspaceRole;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class InvestigationService {

    public record EvidenceView(
            UUID id,
            String evidenceCode,
            String sourceType,
            String sourceRef,
            String redactedExcerpt,
            Instant observedAt
    ) {}

    public record AiAnalysisView(
            UUID id,
            String analysisMode,
            String provider,
            String model,
            String promptVersion,
            Map<String, Object> structuredRca,
            int promptTokens,
            int completionTokens,
            BigDecimal estimatedCostUsd,
            int latencyMs,
            Instant createdAt
    ) {}

    public record InvestigationDetailView(
            UUID id,
            UUID workspaceId,
            @Nullable UUID executionId,
            @Nullable UUID deploymentId,
            InvestigationStatus status,
            @Nullable String failureCategory,
            @Nullable String severity,
            @Nullable String errorFingerprint,
            boolean rollbackRecommended,
            long similarIncidents14d,
            Instant createdAt,
            @Nullable Instant completedAt,
            List<EvidenceView> evidence,
            @Nullable AiAnalysisView latestAnalysis
    ) {}

    private final InvestigationRepository investigationRepository;
    private final InvestigationEvidenceRepository evidenceRepository;
    private final AiAnalysisRepository aiAnalysisRepository;
    private final PipelineExecutionRepository executionRepository;
    private final DeploymentRepository deploymentRepository;
    private final EvidenceBundlerService evidenceBundler;
    private final WorkspaceAuthorizationService authService;

    public InvestigationService(
            InvestigationRepository investigationRepository,
            InvestigationEvidenceRepository evidenceRepository,
            AiAnalysisRepository aiAnalysisRepository,
            PipelineExecutionRepository executionRepository,
            DeploymentRepository deploymentRepository,
            EvidenceBundlerService evidenceBundler,
            WorkspaceAuthorizationService authService
    ) {
        this.investigationRepository = investigationRepository;
        this.evidenceRepository = evidenceRepository;
        this.aiAnalysisRepository = aiAnalysisRepository;
        this.executionRepository = executionRepository;
        this.deploymentRepository = deploymentRepository;
        this.evidenceBundler = evidenceBundler;
        this.authService = authService;
    }

    @Transactional
    public InvestigationDetailView triggerForExecution(UUID executionId, UUID actorUserId) {
        PipelineExecutionEntity execution = executionRepository.findById(executionId)
                .orElseThrow(() -> ApiException.notFound("Pipeline execution not found."));
        authService.requireRole(execution.getWorkspaceId(), actorUserId, WorkspaceRole.DEVELOPER);
        InvestigationEntity created = evidenceBundler.bundleForFailedExecution(execution, null);
        return toDetailView(created);
    }

    @Transactional
    public InvestigationDetailView triggerForDeployment(UUID deploymentId, UUID actorUserId) {
        DeploymentEntity deployment = deploymentRepository.findById(deploymentId)
                .orElseThrow(() -> ApiException.notFound("Deployment not found."));
        authService.requireRole(deployment.getWorkspaceId(), actorUserId, WorkspaceRole.DEVELOPER);
        InvestigationEntity created = evidenceBundler.bundleForFailedDeployment(deployment, null, "Manual investigation triggered");
        return toDetailView(created);
    }

    @Transactional(readOnly = true)
    public InvestigationDetailView getInvestigation(UUID investigationId, UUID actorUserId) {
        InvestigationEntity inv = investigationRepository.findById(investigationId)
                .orElseThrow(() -> ApiException.notFound("Investigation not found."));
        authService.requireRole(inv.getWorkspaceId(), actorUserId, WorkspaceRole.VIEWER);
        return toDetailView(inv);
    }

    @Transactional(readOnly = true)
    public PageResponse<InvestigationDetailView> listByProject(UUID projectId, UUID actorUserId, int page, int size) {
        ProjectEntity project = authService.requireProjectAccess(projectId, actorUserId, WorkspaceRole.VIEWER);
        var result = investigationRepository
                .findByProject(project.getWorkspaceId(), projectId, PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, 100)))
                .map(this::toDetailView);
        return PageResponse.from(result);
    }

    private InvestigationDetailView toDetailView(InvestigationEntity inv) {
        List<EvidenceView> evidence = evidenceRepository.findByInvestigationIdOrderByEvidenceCodeAsc(inv.getId()).stream()
                .map(e -> new EvidenceView(
                        e.getId(), e.getEvidenceCode(), e.getSourceType(),
                        e.getSourceRef(), e.getRedactedExcerpt(), e.getObservedAt()
                ))
                .toList();

        AiAnalysisView analysis = aiAnalysisRepository.findFirstByInvestigationIdOrderByCreatedAtDesc(inv.getId())
                .map(a -> new AiAnalysisView(
                        a.getId(), a.getAnalysisMode(), a.getProvider(), a.getModel(), a.getPromptVersion(),
                        a.getStructuredJson(), a.getPromptTokens(), a.getCompletionTokens(),
                        a.getEstimatedCostUsd(), a.getLatencyMs(), a.getCreatedAt()
                ))
                .orElse(null);

        long similarCount = 0L;
        if (inv.getErrorFingerprint() != null) {
            similarCount = investigationRepository.countByWorkspaceIdAndErrorFingerprintAndCreatedAtAfter(
                    inv.getWorkspaceId(),
                    inv.getErrorFingerprint(),
                    Instant.now().minus(14, ChronoUnit.DAYS)
            );
        }

        return new InvestigationDetailView(
                inv.getId(),
                inv.getWorkspaceId(),
                inv.getExecutionId(),
                inv.getDeploymentId(),
                inv.getStatus(),
                inv.getFailureCategory(),
                inv.getSeverity(),
                inv.getErrorFingerprint(),
                inv.isRollbackRecommended(),
                similarCount,
                inv.getCreatedAt(),
                inv.getCompletedAt(),
                evidence,
                analysis
        );
    }
}
