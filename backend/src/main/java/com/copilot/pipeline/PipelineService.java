package com.copilot.pipeline;

import com.copilot.audit.AuditService;
import com.copilot.common.error.ApiException;
import com.copilot.common.idempotency.IdempotencyService;
import com.copilot.common.web.CorrelationIdFilter;
import com.copilot.common.web.PageResponse;
import com.copilot.integration.PipelineMappingEntity;
import com.copilot.integration.PipelineMappingRepository;
import com.copilot.integration.RepositoryEntity;
import com.copilot.integration.RepositoryRepository;
import com.copilot.outbox.OutboxService;
import com.copilot.workspace.WorkspaceAuthorizationService;
import com.copilot.workspace.WorkspaceRole;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class PipelineService {

    public record StageView(
            UUID id,
            String stageName,
            int stageOrder,
            String status,
            @Nullable Long durationMs,
            @Nullable String errorSummary,
            @Nullable Instant startedAt,
            @Nullable Instant finishedAt
    ) {}

    public record ExecutionView(
            UUID id,
            UUID workspaceId,
            UUID repositoryId,
            @Nullable UUID mappingId,
            String triggerSource,
            @Nullable UUID triggeredByUserId,
            String commitSha,
            @Nullable String commitMessage,
            String branch,
            @Nullable Long jenkinsQueueId,
            @Nullable Integer jenkinsBuildNumber,
            @Nullable String jenkinsBuildUrl,
            PipelineExecutionStatus status,
            @Nullable String logArtifactPath,
            @Nullable Long logByteSize,
            @Nullable String correlationId,
            @Nullable Instant startedAt,
            @Nullable Instant finishedAt,
            Instant createdAt,
            List<StageView> stages
    ) {}

    public record ExecutionLogResponse(
            UUID executionId,
            long byteSize,
            String content
    ) {}

    private final RepositoryRepository repositoryRepository;
    private final PipelineMappingRepository mappingRepository;
    private final PipelineExecutionRepository executionRepository;
    private final PipelineStageExecutionRepository stageRepository;
    private final OutboxService outboxService;
    private final LogArtifactService logArtifactService;
    private final BranchPatternMatcher branchMatcher;
    private final WorkspaceAuthorizationService authService;
    private final IdempotencyService idempotencyService;
    private final AuditService auditService;

    public PipelineService(
            RepositoryRepository repositoryRepository,
            PipelineMappingRepository mappingRepository,
            PipelineExecutionRepository executionRepository,
            PipelineStageExecutionRepository stageRepository,
            OutboxService outboxService,
            LogArtifactService logArtifactService,
            BranchPatternMatcher branchMatcher,
            WorkspaceAuthorizationService authService,
            IdempotencyService idempotencyService,
            AuditService auditService
    ) {
        this.repositoryRepository = repositoryRepository;
        this.mappingRepository = mappingRepository;
        this.executionRepository = executionRepository;
        this.stageRepository = stageRepository;
        this.outboxService = outboxService;
        this.logArtifactService = logArtifactService;
        this.branchMatcher = branchMatcher;
        this.authService = authService;
        this.idempotencyService = idempotencyService;
        this.auditService = auditService;
    }

    @Transactional
    public ExecutionView triggerManual(
            UUID repositoryId,
            UUID actorUserId,
            String branch,
            @Nullable String commitSha,
            @Nullable String commitMessage,
            @Nullable String idempotencyKey
    ) {
        RepositoryEntity repo = repositoryRepository.findById(repositoryId)
                .orElseThrow(() -> ApiException.notFound("Repository not found."));
        authService.requireRole(repo.getWorkspaceId(), actorUserId, WorkspaceRole.DEVELOPER);

        String targetBranch = branch.trim();
        String targetSha = (commitSha != null && !commitSha.isBlank()) ? commitSha.trim() : "HEAD";

        PipelineMappingEntity mapping = mappingRepository
                .findByRepositoryIdAndEnabledTrueOrderByCreatedAtAsc(repositoryId).stream()
                .filter(m -> branchMatcher.matches(m.getBranchPattern(), targetBranch))
                .findFirst()
                .orElseThrow(() -> ApiException.badRequest(
                        "no-matching-pipeline-mapping",
                        "No enabled pipeline mapping matches branch: " + targetBranch
                ));

        Map<String, Object> reqFingerprint = Map.of(
                "repositoryId", repositoryId.toString(),
                "branch", targetBranch,
                "commitSha", targetSha
        );

        var outcome = idempotencyService.execute(
                repo.getWorkspaceId(),
                actorUserId,
                idempotencyKey,
                "POST /api/v1/repositories/" + repositoryId + "/pipelines/trigger",
                reqFingerprint,
                201,
                ExecutionView.class,
                () -> enqueueExecution(repo, mapping, "MANUAL", actorUserId, targetBranch, targetSha, commitMessage)
        );
        return outcome.body();
    }

    @Transactional
    public ExecutionView rerun(UUID executionId, UUID actorUserId, @Nullable String idempotencyKey) {
        PipelineExecutionEntity original = executionRepository.findById(executionId)
                .orElseThrow(() -> ApiException.notFound("Pipeline execution not found."));
        authService.requireRole(original.getWorkspaceId(), actorUserId, WorkspaceRole.DEVELOPER);

        RepositoryEntity repo = repositoryRepository.findById(original.getRepositoryId())
                .orElseThrow(() -> ApiException.notFound("Repository not found."));
        PipelineMappingEntity mapping = original.getMappingId() != null
                ? mappingRepository.findById(original.getMappingId()).orElse(null)
                : null;
        if (mapping == null) {
            mapping = mappingRepository.findByRepositoryIdAndEnabledTrueOrderByCreatedAtAsc(repo.getId()).stream()
                    .filter(m -> branchMatcher.matches(m.getBranchPattern(), original.getBranch()))
                    .findFirst()
                    .orElseThrow(() -> ApiException.badRequest("no-matching-pipeline-mapping", "No active mapping found for rerun."));
        }

        final PipelineMappingEntity resolvedMapping = mapping;
        var outcome = idempotencyService.execute(
                repo.getWorkspaceId(),
                actorUserId,
                idempotencyKey,
                "POST /api/v1/pipeline-executions/" + executionId + "/rerun",
                Map.of("originalExecutionId", executionId.toString()),
                201,
                ExecutionView.class,
                () -> enqueueExecution(
                        repo,
                        resolvedMapping,
                        "RERUN",
                        actorUserId,
                        original.getBranch(),
                        original.getCommitSha(),
                        original.getCommitMessage()
                )
        );
        return outcome.body();
    }

    @Transactional(readOnly = true)
    public PageResponse<ExecutionView> listByProject(UUID projectId, UUID actorUserId, int page, int size) {
        authService.requireProjectAccess(projectId, actorUserId, WorkspaceRole.VIEWER);
        int safePage = Math.max(page, 0);
        int safeSize = Math.clamp(size, 1, 100);
        var result = executionRepository.findByProjectId(projectId, PageRequest.of(safePage, safeSize))
                .map(exec -> toView(exec, List.of()));
        return PageResponse.from(result);
    }

    @Transactional(readOnly = true)
    public ExecutionView getExecution(UUID executionId, UUID actorUserId) {
        PipelineExecutionEntity execution = executionRepository.findById(executionId)
                .orElseThrow(() -> ApiException.notFound("Pipeline execution not found."));
        authService.requireRole(execution.getWorkspaceId(), actorUserId, WorkspaceRole.VIEWER);
        List<StageView> stages = stageRepository.findByExecutionIdOrderByStageOrderAsc(executionId).stream()
                .map(s -> new StageView(
                        s.getId(),
                        s.getStageName(),
                        s.getStageOrder(),
                        s.getStatus(),
                        s.getDurationMs(),
                        s.getErrorSummary(),
                        s.getStartedAt(),
                        s.getFinishedAt()
                ))
                .toList();
        return toView(execution, stages);
    }

    @Transactional(readOnly = true)
    public ExecutionLogResponse getExecutionLogs(UUID executionId, UUID actorUserId) {
        PipelineExecutionEntity execution = executionRepository.findById(executionId)
                .orElseThrow(() -> ApiException.notFound("Pipeline execution not found."));
        authService.requireRole(execution.getWorkspaceId(), actorUserId, WorkspaceRole.VIEWER);

        if (execution.getLogArtifactPath() == null) {
            return new ExecutionLogResponse(executionId, 0L, "");
        }
        String content = logArtifactService.readExecutionLog(execution.getLogArtifactPath());
        long byteSize = execution.getLogByteSize() != null ? execution.getLogByteSize() : content.length();
        return new ExecutionLogResponse(executionId, byteSize, content);
    }

    private ExecutionView enqueueExecution(
            RepositoryEntity repo,
            PipelineMappingEntity mapping,
            String triggerSource,
            UUID actorUserId,
            String branch,
            String commitSha,
            @Nullable String commitMessage
    ) {
        String correlationId = CorrelationIdFilter.currentCorrelationId(null);
        PipelineExecutionEntity execution = executionRepository.save(new PipelineExecutionEntity(
                repo.getWorkspaceId(),
                repo.getId(),
                mapping.getId(),
                triggerSource,
                actorUserId,
                commitSha,
                commitMessage,
                branch,
                correlationId
        ));

        Map<String, Object> outboxPayload = new LinkedHashMap<>();
        outboxPayload.put("executionId", execution.getId().toString());
        outboxPayload.put("workspaceId", repo.getWorkspaceId().toString());
        outboxPayload.put("repositoryId", repo.getId().toString());
        outboxPayload.put("mappingId", mapping.getId().toString());
        outboxPayload.put("jenkinsJobName", mapping.getJenkinsJobName());
        outboxPayload.put("branch", branch);
        outboxPayload.put("commitSha", commitSha);
        outboxPayload.put("repoFullName", repo.getOwner() + "/" + repo.getName());
        outboxPayload.put("correlationId", correlationId);

        outboxService.enqueue(
                "PIPELINE_EXECUTION",
                execution.getId(),
                OutboxService.EVENT_TRIGGER_JENKINS_BUILD,
                outboxPayload
        );

        auditService.record(
                repo.getWorkspaceId(),
                actorUserId,
                "PIPELINE_" + triggerSource + "_TRIGGERED",
                "PIPELINE_EXECUTION",
                execution.getId().toString(),
                AuditService.OUTCOME_SUCCESS,
                Map.of("branch", branch, "commitSha", commitSha, "jenkinsJobName", mapping.getJenkinsJobName())
        );

        return toView(execution, List.of());
    }

    private ExecutionView toView(PipelineExecutionEntity e, List<StageView> stages) {
        return new ExecutionView(
                e.getId(),
                e.getWorkspaceId(),
                e.getRepositoryId(),
                e.getMappingId(),
                e.getTriggerSource(),
                e.getTriggeredByUserId(),
                e.getCommitSha(),
                e.getCommitMessage(),
                e.getBranch(),
                e.getJenkinsQueueId(),
                e.getJenkinsBuildNumber(),
                e.getJenkinsBuildUrl(),
                e.getStatus(),
                e.getLogArtifactPath(),
                e.getLogByteSize(),
                e.getCorrelationId(),
                e.getStartedAt(),
                e.getFinishedAt(),
                e.getCreatedAt(),
                stages
        );
    }
}
