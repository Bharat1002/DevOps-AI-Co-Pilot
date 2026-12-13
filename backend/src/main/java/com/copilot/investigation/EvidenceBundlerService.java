package com.copilot.investigation;

import com.copilot.common.redaction.RedactionService;
import com.copilot.deployment.DeploymentEntity;
import com.copilot.deployment.DeploymentHealthCheckEntity;
import com.copilot.deployment.DeploymentHealthCheckRepository;
import com.copilot.observability.MetricSnapshotEntity;
import com.copilot.observability.MetricSnapshotRepository;
import com.copilot.outbox.OutboxService;
import com.copilot.pipeline.LogArtifactService;
import com.copilot.pipeline.PipelineExecutionEntity;
import com.copilot.pipeline.PipelineStageExecutionEntity;
import com.copilot.pipeline.PipelineStageExecutionRepository;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Extracts bounded (<=16 KB), error-anchor-windowed, L1-redacted evidence bundles
 * and atomically enqueues ANALYZE_INVESTIGATION into the transactional outbox (Section 8.1).
 */
@Service
public class EvidenceBundlerService {

    public static final int MAX_BUNDLE_BYTES = 16_384; // 16 KB hard cap
    private static final Pattern ERROR_ANCHOR = Pattern.compile(
            "(?i)(ERROR|FATAL|Exception|Caused by:|FAILED|OOMKilled|exit code|AssertionError|Connection refused|503|DOWN|SIMULATE_UNIT_TEST_FAILURE|Invalid APP_DB_URL)"
    );

    private final InvestigationRepository investigationRepository;
    private final InvestigationEvidenceRepository evidenceRepository;
    private final PipelineStageExecutionRepository stageRepository;
    private final DeploymentHealthCheckRepository healthCheckRepository;
    private final MetricSnapshotRepository metricSnapshotRepository;
    private final LogArtifactService logArtifactService;
    private final RedactionService redactionService;
    private final OutboxService outboxService;

    public EvidenceBundlerService(
            InvestigationRepository investigationRepository,
            InvestigationEvidenceRepository evidenceRepository,
            PipelineStageExecutionRepository stageRepository,
            DeploymentHealthCheckRepository healthCheckRepository,
            MetricSnapshotRepository metricSnapshotRepository,
            LogArtifactService logArtifactService,
            RedactionService redactionService,
            OutboxService outboxService
    ) {
        this.investigationRepository = investigationRepository;
        this.evidenceRepository = evidenceRepository;
        this.stageRepository = stageRepository;
        this.healthCheckRepository = healthCheckRepository;
        this.metricSnapshotRepository = metricSnapshotRepository;
        this.logArtifactService = logArtifactService;
        this.redactionService = redactionService;
        this.outboxService = outboxService;
    }

    @Transactional
    public InvestigationEntity bundleForFailedExecution(
            PipelineExecutionEntity execution,
            @Nullable String inlineLogFallback
    ) {
        InvestigationEntity investigation = new InvestigationEntity(execution.getWorkspaceId(), execution.getId(), null);
        investigation.setStatus(InvestigationStatus.COLLECTING_EVIDENCE);
        investigation = investigationRepository.save(investigation);

        int remainingBytes = MAX_BUNDLE_BYTES;
        List<InvestigationEvidenceEntity> items = new ArrayList<>();

        // 1. Commit metadata excerpt
        String commitExcerpt = redactionService.redact(
                "Branch: " + execution.getBranch()
                        + "\nCommit: " + execution.getCommitSha()
                        + "\nMessage: " + (execution.getCommitMessage() != null ? execution.getCommitMessage() : "(none)")
        );
        remainingBytes = appendItem(items, investigation.getId(), "ev-commit-001", "COMMIT_DIFF",
                "execution:" + execution.getId(), commitExcerpt, remainingBytes);

        // 2. Pipeline console log (anchor-windowed + L1 redacted)
        String rawLog = "";
        if (execution.getLogArtifactPath() != null) {
            rawLog = logArtifactService.readExecutionLog(execution.getLogArtifactPath());
        }
        if (rawLog.isBlank() && inlineLogFallback != null) {
            rawLog = inlineLogFallback;
        }
        if (rawLog.isBlank()) {
            List<PipelineStageExecutionEntity> stages = stageRepository
                    .findByExecutionIdOrderByStageOrderAsc(execution.getId());
            StringBuilder stageSummary = new StringBuilder();
            for (PipelineStageExecutionEntity stage : stages) {
                stageSummary.append("Stage ").append(stage.getStageName())
                        .append(" status=").append(stage.getStatus());
                if (stage.getErrorSummary() != null) {
                    stageSummary.append(" error=").append(stage.getErrorSummary());
                }
                stageSummary.append("\n");
            }
            rawLog = stageSummary.toString();
        }

        String windowedLog = extractAnchorWindow(redactionService.redact(rawLog), Math.min(remainingBytes, 12_000));
        if (!windowedLog.isBlank()) {
            remainingBytes = appendItem(items, investigation.getId(), "ev-log-001", "PIPELINE_LOG",
                    "jenkins:build#" + execution.getJenkinsBuildNumber(), windowedLog, remainingBytes);
        }

        evidenceRepository.saveAll(items);

        String fingerprint = computeErrorFingerprint("EXECUTION:" + execution.getBranch(), windowedLog);
        investigation.setErrorFingerprint(fingerprint);
        investigation.setStatus(InvestigationStatus.PENDING);
        investigation = investigationRepository.save(investigation);

        enqueueAnalyzeEvent(investigation, "PIPELINE_EXECUTION");
        return investigation;
    }

    @Transactional
    public InvestigationEntity bundleForFailedDeployment(
            DeploymentEntity deployment,
            @Nullable String containerLogs,
            @Nullable String failureMessage
    ) {
        InvestigationEntity investigation = new InvestigationEntity(
                deployment.getWorkspaceId(),
                deployment.getExecutionId(),
                deployment.getId()
        );
        investigation.setStatus(InvestigationStatus.COLLECTING_EVIDENCE);
        investigation = investigationRepository.save(investigation);

        int remainingBytes = MAX_BUNDLE_BYTES;
        List<InvestigationEvidenceEntity> items = new ArrayList<>();

        // 1. Health check evidence
        List<DeploymentHealthCheckEntity> checks = healthCheckRepository
                .findByDeploymentIdOrderByCheckedAtDesc(deployment.getId());
        StringBuilder healthText = new StringBuilder();
        healthText.append("Image: ").append(deployment.getImageRepository())
                .append("@").append(deployment.getImageDigest()).append("\n");
        if (failureMessage != null && !failureMessage.isBlank()) {
            healthText.append("Error: ").append(failureMessage).append("\n");
        }
        for (DeploymentHealthCheckEntity c : checks) {
            healthText.append("Probe ").append(c.getProbeUrl())
                    .append(" http=").append(c.getHttpStatus())
                    .append(" container=").append(c.getContainerStatus())
                    .append(" restarts=").append(c.getRestartCount())
                    .append(" healthy=").append(c.isHealthy());
            if (c.getErrorExcerpt() != null) {
                healthText.append(" detail=").append(c.getErrorExcerpt());
            }
            healthText.append("\n");
        }
        String redactedHealth = redactionService.redact(healthText.toString());
        remainingBytes = appendItem(items, investigation.getId(), "ev-health-001", "HEALTH_CHECK",
                "deployment:" + deployment.getId(), redactedHealth, Math.min(remainingBytes, 4_000));

        // 2. Container logs (windowed + L1 redacted)
        String redactedLogs = "";
        if (containerLogs != null && !containerLogs.isBlank()) {
            redactedLogs = extractAnchorWindow(redactionService.redact(containerLogs), Math.min(remainingBytes, 8_000));
            remainingBytes = appendItem(items, investigation.getId(), "ev-container-001", "CONTAINER_LOG",
                    "container:" + deployment.getContainerId(), redactedLogs, remainingBytes);
        }

        // 3. Prometheus metric snapshots (if captured)
        List<MetricSnapshotEntity> snapshots = metricSnapshotRepository
                .findByDeploymentIdOrderByObservedAtDesc(deployment.getId());
        if (!snapshots.isEmpty()) {
            StringBuilder metricsText = new StringBuilder();
            for (MetricSnapshotEntity snap : snapshots) {
                metricsText.append(snap.getWindowLabel()).append(" ")
                        .append(snap.getMetricName()).append("=")
                        .append(snap.getMetricValue())
                        .append(snap.getUnit() != null ? " " + snap.getUnit() : "")
                        .append("\n");
            }
            appendItem(items, investigation.getId(), "ev-prom-001", "PROMETHEUS_METRIC",
                    "prometheus:deployment:" + deployment.getId(),
                    redactionService.redact(metricsText.toString()),
                    remainingBytes);
        }

        evidenceRepository.saveAll(items);

        String fingerprint = computeErrorFingerprint("DEPLOYMENT:" + deployment.getEnvironmentId(),
                redactedHealth + "\n" + redactedLogs);
        investigation.setErrorFingerprint(fingerprint);
        investigation.setStatus(InvestigationStatus.PENDING);
        investigation = investigationRepository.save(investigation);

        enqueueAnalyzeEvent(investigation, "DEPLOYMENT");
        return investigation;
    }

    public String extractAnchorWindow(String text, int maxBytes) {
        if (text == null || text.isBlank() || maxBytes <= 0) {
            return "";
        }
        byte[] rawBytes = text.getBytes(StandardCharsets.UTF_8);
        if (rawBytes.length <= maxBytes) {
            return text;
        }

        String[] lines = text.split("\\r?\\n");
        TreeSet<Integer> selected = new TreeSet<>();

        // First 30 lines (build header)
        for (int i = 0; i < Math.min(30, lines.length); i++) {
            selected.add(i);
        }
        // +/- 40 lines around high-signal error anchors
        for (int i = 0; i < lines.length; i++) {
            if (ERROR_ANCHOR.matcher(lines[i]).find()) {
                int start = Math.max(0, i - 40);
                int end = Math.min(lines.length - 1, i + 40);
                for (int j = start; j <= end; j++) {
                    selected.add(j);
                }
            }
        }
        // Last 80 lines
        for (int i = Math.max(0, lines.length - 80); i < lines.length; i++) {
            selected.add(i);
        }

        StringBuilder result = new StringBuilder();
        int prevLine = -1;
        for (int idx : selected) {
            if (prevLine != -1 && idx > prevLine + 1) {
                result.append("... [").append(idx - prevLine - 1).append(" lines omitted] ...\n");
            }
            String line = lines[idx] + "\n";
            if (result.length() + line.length() > maxBytes) {
                break;
            }
            result.append(line);
            prevLine = idx;
        }
        return truncateUtf8(result.toString(), maxBytes);
    }

    private int appendItem(
            List<InvestigationEvidenceEntity> items,
            UUID investigationId,
            String code,
            String sourceType,
            String sourceRef,
            String excerpt,
            int remainingBytes
    ) {
        if (remainingBytes <= 0 || excerpt.isBlank()) {
            return remainingBytes;
        }
        String bounded = truncateUtf8(excerpt, remainingBytes);
        items.add(new InvestigationEvidenceEntity(investigationId, code, sourceType, sourceRef, bounded));
        return Math.max(0, remainingBytes - bounded.getBytes(StandardCharsets.UTF_8).length);
    }

    private void enqueueAnalyzeEvent(InvestigationEntity investigation, String subjectType) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("investigationId", investigation.getId().toString());
        payload.put("workspaceId", investigation.getWorkspaceId().toString());
        payload.put("subjectType", subjectType);
        if (investigation.getExecutionId() != null) {
            payload.put("executionId", investigation.getExecutionId().toString());
        }
        if (investigation.getDeploymentId() != null) {
            payload.put("deploymentId", investigation.getDeploymentId().toString());
        }
        outboxService.enqueue("INVESTIGATION", investigation.getId(), OutboxService.EVENT_ANALYZE_INVESTIGATION, payload);
    }

    private String computeErrorFingerprint(String prefix, String text) {
        String topErrorLine = "";
        for (String line : text.split("\\r?\\n")) {
            if (ERROR_ANCHOR.matcher(line).find()) {
                // Normalize volatile numbers/UUIDs so identical failures produce the same fingerprint
                topErrorLine = line
                        .replaceAll("[0-9a-fA-F]{8}-[0-9a-fA-F-]{27}", "<UUID>")
                        .replaceAll("\\b\\d+\\b", "<N>")
                        .trim();
                break;
            }
        }
        String material = prefix + "|" + (topErrorLine.isEmpty() ? "GENERIC_FAILURE" : topErrorLine);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(material.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private String truncateUtf8(String value, int maxBytes) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= maxBytes) {
            return value;
        }
        return new String(bytes, 0, maxBytes, StandardCharsets.UTF_8);
    }
}
