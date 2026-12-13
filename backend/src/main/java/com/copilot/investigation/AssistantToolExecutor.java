package com.copilot.investigation;

import com.copilot.deployment.DeploymentEntity;
import com.copilot.deployment.DeploymentRepository;
import com.copilot.deployment.EnvironmentEntity;
import com.copilot.deployment.EnvironmentRepository;
import com.copilot.observability.MetricSnapshotRepository;
import com.copilot.pipeline.PipelineExecutionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Control-Plane-Mediated Read-Only Tool Executor (ADR-003, Section 8.3).
 * Forces caller's workspace_id on every single query—the AI service never touches
 * PostgreSQL or Prometheus and cannot cross workspace boundaries.
 */
@Service
public class AssistantToolExecutor {

    private static final Set<String> ALLOWLISTED_TOOLS = Set.of(
            "list_pipeline_executions",
            "list_deployments",
            "get_deployment_diff",
            "get_investigation_summary",
            "query_curated_metrics"
    );

    private final DeploymentRepository deploymentRepository;
    private final EnvironmentRepository environmentRepository;
    private final PipelineExecutionRepository executionRepository;
    private final InvestigationRepository investigationRepository;
    private final AiAnalysisRepository analysisRepository;
    private final MetricSnapshotRepository metricSnapshotRepository;

    public AssistantToolExecutor(
            DeploymentRepository deploymentRepository,
            EnvironmentRepository environmentRepository,
            PipelineExecutionRepository executionRepository,
            InvestigationRepository investigationRepository,
            AiAnalysisRepository analysisRepository,
            MetricSnapshotRepository metricSnapshotRepository
    ) {
        this.deploymentRepository = deploymentRepository;
        this.environmentRepository = environmentRepository;
        this.executionRepository = executionRepository;
        this.investigationRepository = investigationRepository;
        this.analysisRepository = analysisRepository;
        this.metricSnapshotRepository = metricSnapshotRepository;
    }

    @Transactional(readOnly = true)
    public AiServiceClient.AssistantToolResultDto executeTool(
            UUID workspaceId,
            AiServiceClient.AssistantToolCallDto call
    ) {
        String toolName = call.tool_name();
        Map<String, Object> args = call.arguments() != null ? call.arguments() : Map.of();

        if (!ALLOWLISTED_TOOLS.contains(toolName)) {
            return new AiServiceClient.AssistantToolResultDto(
                    "list_deployments",
                    Map.of(),
                    List.of(),
                    "Blocked non-allowlisted tool request."
            );
        }

        return switch (toolName) {
            case "list_deployments" -> executeListDeployments(workspaceId, args);
            case "list_pipeline_executions" -> executeListPipelines(workspaceId, args);
            case "get_investigation_summary" -> executeGetInvestigations(workspaceId, args);
            case "query_curated_metrics" -> executeQueryMetrics(workspaceId, args);
            case "get_deployment_diff" -> executeDeploymentDiff(workspaceId, args);
            default -> new AiServiceClient.AssistantToolResultDto(toolName, args, List.of(), "Unsupported tool");
        };
    }

    private AiServiceClient.AssistantToolResultDto executeListDeployments(UUID workspaceId, Map<String, Object> args) {
        String envFilter = asString(args.get("environment"));
        String statusFilter = asString(args.get("status"));

        List<DeploymentEntity> rows = deploymentRepository.findTop20ByWorkspaceIdOrderByCreatedAtDesc(workspaceId);
        Map<UUID, String> envNames = environmentRepository.findAllById(
                        rows.stream().map(DeploymentEntity::getEnvironmentId).collect(Collectors.toSet()))
                .stream()
                .collect(Collectors.toMap(EnvironmentEntity::getId, EnvironmentEntity::getName));

        List<Map<String, Object>> records = rows.stream()
                .filter(d -> envFilter == null || envFilter.equalsIgnoreCase(envNames.getOrDefault(d.getEnvironmentId(), "")))
                .filter(d -> statusFilter == null || statusFilter.equalsIgnoreCase(d.getStatus().name()))
                .limit(20)
                .map(d -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", d.getId().toString());
                    m.put("environment", envNames.getOrDefault(d.getEnvironmentId(), "UNKNOWN"));
                    m.put("imageTag", d.getImageTag());
                    m.put("imageDigest", d.getImageDigest());
                    m.put("status", d.getStatus().name());
                    m.put("createdAt", d.getCreatedAt().toString());
                    return m;
                })
                .toList();

        return new AiServiceClient.AssistantToolResultDto("list_deployments", args, records, null);
    }

    private AiServiceClient.AssistantToolResultDto executeListPipelines(UUID workspaceId, Map<String, Object> args) {
        String statusFilter = asString(args.get("status"));
        String branchFilter = asString(args.get("branch"));

        List<Map<String, Object>> records = executionRepository.findTop20ByWorkspaceIdOrderByCreatedAtDesc(workspaceId)
                .stream()
                .filter(e -> statusFilter == null || statusFilter.equalsIgnoreCase(e.getStatus().name()))
                .filter(e -> branchFilter == null || branchFilter.equalsIgnoreCase(e.getBranch()))
                .limit(20)
                .map(e -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", e.getId().toString());
                    m.put("branch", e.getBranch());
                    m.put("commitSha", e.getCommitSha());
                    m.put("status", e.getStatus().name());
                    m.put("jenkinsBuildNumber", e.getJenkinsBuildNumber());
                    m.put("createdAt", e.getCreatedAt().toString());
                    return m;
                })
                .toList();

        return new AiServiceClient.AssistantToolResultDto("list_pipeline_executions", args, records, null);
    }

    private AiServiceClient.AssistantToolResultDto executeGetInvestigations(UUID workspaceId, Map<String, Object> args) {
        List<Map<String, Object>> records = investigationRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId)
                .stream()
                .limit(5)
                .map(inv -> {
                    String summary = analysisRepository.findFirstByInvestigationIdOrderByCreatedAtDesc(inv.getId())
                            .map(a -> String.valueOf(a.getStructuredJson().getOrDefault("summary", "")))
                            .orElse("Investigation " + inv.getStatus().name());
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", inv.getId().toString());
                    m.put("status", inv.getStatus().name());
                    m.put("failureCategory", inv.getFailureCategory() != null ? inv.getFailureCategory() : "UNKNOWN");
                    m.put("rollbackRecommended", inv.isRollbackRecommended());
                    m.put("summary", summary);
                    return m;
                })
                .toList();

        return new AiServiceClient.AssistantToolResultDto("get_investigation_summary", args, records, null);
    }

    private AiServiceClient.AssistantToolResultDto executeQueryMetrics(UUID workspaceId, Map<String, Object> args) {
        List<Map<String, Object>> records = metricSnapshotRepository.findTop30ByWorkspaceIdOrderByObservedAtDesc(workspaceId)
                .stream()
                .limit(12)
                .map(s -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("metricName", s.getMetricName());
                    m.put("metricValue", s.getMetricValue());
                    m.put("unit", s.getUnit() != null ? s.getUnit() : "");
                    m.put("windowLabel", s.getWindowLabel());
                    m.put("observedAt", s.getObservedAt().toString());
                    return m;
                })
                .toList();

        return new AiServiceClient.AssistantToolResultDto("query_curated_metrics", args, records, null);
    }

    private AiServiceClient.AssistantToolResultDto executeDeploymentDiff(UUID workspaceId, Map<String, Object> args) {
        List<DeploymentEntity> recent = deploymentRepository.findTop20ByWorkspaceIdOrderByCreatedAtDesc(workspaceId);
        List<Map<String, Object>> records = recent.stream()
                .limit(2)
                .map(d -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", d.getId().toString());
                    m.put("imageTag", d.getImageTag());
                    m.put("imageDigest", d.getImageDigest());
                    m.put("status", d.getStatus().name());
                    return m;
                })
                .toList();
        return new AiServiceClient.AssistantToolResultDto("get_deployment_diff", args, records, null);
    }

    private String asString(Object obj) {
        if (obj == null) return null;
        String s = obj.toString().trim();
        return s.isEmpty() ? null : s.toUpperCase(Locale.ROOT);
    }
}
