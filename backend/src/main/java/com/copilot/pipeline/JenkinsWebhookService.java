package com.copilot.pipeline;

import com.copilot.common.error.ApiException;
import com.copilot.investigation.EvidenceBundlerService;
import com.copilot.integration.IntegrationEntity;
import com.copilot.integration.IntegrationProvider;
import com.copilot.integration.IntegrationRepository;
import com.copilot.integration.IntegrationService;
import com.copilot.integration.PipelineMappingEntity;
import com.copilot.integration.PipelineMappingRepository;
import com.copilot.integration.WebhookDeliveryEntity;
import com.copilot.integration.WebhookDeliveryRepository;
import io.micrometer.core.instrument.MeterRegistry;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.UUID;

/**
 * Processes HMAC-SHA256 signed Jenkins stage & execution callbacks (Section 7.4).
 * Enforces ±300s timestamp replay window, delivery-ID idempotency, and terminal-state immutability.
 */
@Service
@EnableConfigurationProperties(JenkinsProperties.class)
public class JenkinsWebhookService {

    public static final long MAX_TIMESTAMP_DRIFT_SECONDS = 300L;

    private static final Logger log = LoggerFactory.getLogger(JenkinsWebhookService.class);

    public record JenkinsCallbackReceipt(
            String status,
            String deliveryId,
            @Nullable UUID executionId,
            @Nullable String executionStatus
    ) {}

    private final JenkinsProperties jenkinsProperties;
    private final WebhookDeliveryRepository deliveryRepository;
    private final PipelineExecutionRepository executionRepository;
    private final PipelineStageExecutionRepository stageRepository;
    private final PipelineMappingRepository mappingRepository;
    private final IntegrationRepository integrationRepository;
    private final IntegrationService integrationService;
    private final JenkinsClientService jenkinsClient;
    private final LogArtifactService logArtifactService;
    private final EvidenceBundlerService evidenceBundler;
    private final HmacSignatureVerifier hmacVerifier;
    private final JsonMapper jsonMapper;
    private final MeterRegistry meterRegistry;

    public JenkinsWebhookService(
            JenkinsProperties jenkinsProperties,
            WebhookDeliveryRepository deliveryRepository,
            PipelineExecutionRepository executionRepository,
            PipelineStageExecutionRepository stageRepository,
            PipelineMappingRepository mappingRepository,
            IntegrationRepository integrationRepository,
            IntegrationService integrationService,
            JenkinsClientService jenkinsClient,
            LogArtifactService logArtifactService,
            EvidenceBundlerService evidenceBundler,
            HmacSignatureVerifier hmacVerifier,
            JsonMapper jsonMapper,
            MeterRegistry meterRegistry
    ) {
        this.jenkinsProperties = jenkinsProperties;
        this.deliveryRepository = deliveryRepository;
        this.executionRepository = executionRepository;
        this.stageRepository = stageRepository;
        this.mappingRepository = mappingRepository;
        this.integrationRepository = integrationRepository;
        this.integrationService = integrationService;
        this.jenkinsClient = jenkinsClient;
        this.logArtifactService = logArtifactService;
        this.evidenceBundler = evidenceBundler;
        this.hmacVerifier = hmacVerifier;
        this.jsonMapper = jsonMapper;
        this.meterRegistry = meterRegistry;
    }

    @Transactional(noRollbackFor = ApiException.class)
    public JenkinsCallbackReceipt processCallback(
            @Nullable String deliveryId,
            @Nullable String timestampHeader,
            @Nullable String signatureHeader,
            byte[] rawBody
    ) {
        if (rawBody.length > GitHubWebhookService.MAX_PAYLOAD_BYTES) {
            recordMetric("REJECTED");
            throw ApiException.payloadTooLarge("Jenkins callback exceeds 1 MB.");
        }
        if (deliveryId == null || deliveryId.isBlank()) {
            recordMetric("REJECTED");
            throw ApiException.badRequest("missing-delivery-id", "Missing X-Copilot-Delivery header.");
        }
        String trimmedDeliveryId = deliveryId.trim();
        String payloadHash = hmacVerifier.sha256Hex(rawBody);

        // Validate timestamp drift (±300s replay protection)
        if (!isValidTimestamp(timestampHeader)) {
            recordRejected(trimmedDeliveryId, payloadHash);
            recordMetric("REJECTED");
            throw ApiException.unauthorized("Missing, malformed, or expired X-Copilot-Timestamp header.");
        }

        // Idempotency guard
        if (deliveryRepository.existsByProviderAndDeliveryId(IntegrationProvider.JENKINS, trimmedDeliveryId)) {
            recordMetric("DUPLICATE");
            return new JenkinsCallbackReceipt("DUPLICATE", trimmedDeliveryId, null, null);
        }

        JsonNode root;
        try {
            root = jsonMapper.readTree(rawBody);
        } catch (Exception ex) {
            recordRejected(trimmedDeliveryId, payloadHash);
            recordMetric("REJECTED");
            throw ApiException.badRequest("invalid-json", "Jenkins callback payload is not valid JSON.");
        }

        String executionIdText = root.path("executionId").asString("");
        UUID executionId;
        try {
            executionId = UUID.fromString(executionIdText);
        } catch (IllegalArgumentException ex) {
            recordRejected(trimmedDeliveryId, payloadHash);
            recordMetric("REJECTED");
            throw ApiException.badRequest("invalid-execution-id", "Invalid or missing executionId.");
        }

        PipelineExecutionEntity execution = executionRepository.findById(executionId).orElse(null);

        // Verify HMAC signature against either workspace Jenkins integration webhook secret OR global secret
        if (!verifyCallbackSignature(execution, rawBody, signatureHeader)) {
            recordRejected(trimmedDeliveryId, payloadHash);
            recordMetric("REJECTED");
            throw ApiException.unauthorized("Invalid or missing X-Copilot-Signature header.");
        }

        deliveryRepository.save(new WebhookDeliveryEntity(
                IntegrationProvider.JENKINS,
                trimmedDeliveryId,
                "stage_callback",
                true,
                "ACCEPTED",
                payloadHash
        ));

        if (execution == null) {
            recordMetric("ACCEPTED");
            return new JenkinsCallbackReceipt("ACCEPTED", trimmedDeliveryId, executionId, null);
        }

        // Terminal-state immutability: ignore late/out-of-order callbacks after terminal state
        if (execution.getStatus().isTerminal()) {
            log.info("Ignoring late Jenkins callback delivery={} for terminal execution {} (status={})",
                    trimmedDeliveryId, executionId, execution.getStatus());
            recordMetric("IGNORED_TERMINAL");
            return new JenkinsCallbackReceipt("IGNORED_TERMINAL", trimmedDeliveryId, executionId, execution.getStatus().name());
        }

        Instant now = Instant.now();

        if (root.hasNonNull("buildNumber") && root.get("buildNumber").asInt(0) > 0) {
            execution.setJenkinsBuildNumber(root.get("buildNumber").asInt());
        }
        String buildUrl = root.path("buildUrl").asString("");
        if (!buildUrl.isBlank()) {
            execution.setJenkinsBuildUrl(buildUrl);
        }

        // Upsert stage record when stageName is supplied
        String stageName = root.path("stageName").asString("");
        if (!stageName.isBlank()) {
            int stageOrder = root.path("stageOrder").asInt(0);
            String stageStatus = normalizeStageStatus(root.path("stageStatus").asString("RUNNING"));
            PipelineStageExecutionEntity stage = stageRepository
                    .findByExecutionIdAndStageName(executionId, stageName)
                    .orElseGet(() -> new PipelineStageExecutionEntity(executionId, stageName, stageOrder, stageStatus));
            stage.setStageOrder(stageOrder);
            stage.setStatus(stageStatus);
            if (root.hasNonNull("durationMs")) {
                stage.setDurationMs(root.get("durationMs").asLong());
            }
            if (root.hasNonNull("errorSummary")) {
                stage.setErrorSummary(root.get("errorSummary").asString());
            }
            if (isTerminalStageStatus(stageStatus)) {
                stage.setFinishedAt(now);
            }
            stageRepository.save(stage);
        }

        // Transition execution state if valid
        String requestedStatus = root.path("executionStatus").asString("");
        if (!requestedStatus.isBlank()) {
            PipelineExecutionStatus targetStatus = parseExecutionStatus(requestedStatus);
            if (targetStatus != null) {
                execution.transitionTo(targetStatus, now);
            }
        }

        // On terminal transition, capture gzipped console log from Jenkins (best-effort)
        if (execution.getStatus().isTerminal() && execution.getLogArtifactPath() == null) {
            captureConsoleLogBestEffort(execution);
        }

        executionRepository.save(execution);
        if (execution.getStatus() == PipelineExecutionStatus.FAILED
                || execution.getStatus() == PipelineExecutionStatus.UNSTABLE) {
            evidenceBundler.bundleForFailedExecution(execution, null);
        }
        recordMetric("ACCEPTED");
        return new JenkinsCallbackReceipt("ACCEPTED", trimmedDeliveryId, executionId, execution.getStatus().name());
    }

    public void captureConsoleLogBestEffort(PipelineExecutionEntity execution) {
        if (execution.getJenkinsBuildNumber() == null || execution.getMappingId() == null) {
            return;
        }
        PipelineMappingEntity mapping = mappingRepository.findById(execution.getMappingId()).orElse(null);
        IntegrationEntity jenkinsIntegration = integrationRepository
                .findFirstByWorkspaceIdAndProviderAndStatusOrderByCreatedAtDesc(
                        execution.getWorkspaceId(),
                        IntegrationProvider.JENKINS,
                        "ACTIVE"
                )
                .orElse(null);
        if (mapping == null || jenkinsIntegration == null) {
            return;
        }
        try {
            String secret = integrationService.decryptSecret(jenkinsIntegration);
            String logText = jenkinsClient.fetchFullConsoleLog(
                    jenkinsIntegration.getBaseUrl(),
                    secret,
                    mapping.getJenkinsJobName(),
                    execution.getJenkinsBuildNumber()
            );
            LogArtifactService.StoredLogArtifact stored = logArtifactService.writeExecutionLog(execution.getId(), logText);
            execution.setLogArtifactPath(stored.relativePath());
            execution.setLogByteSize(stored.uncompressedByteSize());
        } catch (Exception ex) {
            log.warn("Failed to capture console log artifact for execution {}: {}", execution.getId(), ex.getMessage());
        }
    }

    private boolean verifyCallbackSignature(
            @Nullable PipelineExecutionEntity execution,
            byte[] rawBody,
            @Nullable String signatureHeader
    ) {
        if (execution != null) {
            IntegrationEntity jenkinsIntegration = integrationRepository
                    .findFirstByWorkspaceIdAndProviderAndStatusOrderByCreatedAtDesc(
                            execution.getWorkspaceId(),
                            IntegrationProvider.JENKINS,
                            "ACTIVE"
                    )
                    .orElse(null);
            if (jenkinsIntegration != null) {
                String workspaceSecret = integrationService.decryptWebhookSecret(jenkinsIntegration);
                if (workspaceSecret != null && hmacVerifier.verify(workspaceSecret, rawBody, signatureHeader)) {
                    return true;
                }
            }
        }
        return hmacVerifier.verify(jenkinsProperties.webhookSecret(), rawBody, signatureHeader);
    }

    private boolean isValidTimestamp(@Nullable String timestampHeader) {
        if (timestampHeader == null || timestampHeader.isBlank()) {
            return false;
        }
        try {
            long epochSeconds = Long.parseLong(timestampHeader.trim());
            long drift = Math.abs(Instant.now().getEpochSecond() - epochSeconds);
            return drift <= MAX_TIMESTAMP_DRIFT_SECONDS;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    private void recordRejected(String deliveryId, String payloadHash) {
        if (!deliveryRepository.existsByProviderAndDeliveryId(IntegrationProvider.JENKINS, deliveryId)) {
            deliveryRepository.save(new WebhookDeliveryEntity(
                    IntegrationProvider.JENKINS,
                    deliveryId,
                    "stage_callback",
                    false,
                    "REJECTED",
                    payloadHash
            ));
        }
    }

    private @Nullable PipelineExecutionStatus parseExecutionStatus(String raw) {
        return switch (raw.trim().toUpperCase()) {
            case "QUEUED" -> PipelineExecutionStatus.QUEUED;
            case "RUNNING" -> PipelineExecutionStatus.RUNNING;
            case "SUCCESS", "SUCCEEDED" -> PipelineExecutionStatus.SUCCEEDED;
            case "FAILURE", "FAILED" -> PipelineExecutionStatus.FAILED;
            case "UNSTABLE" -> PipelineExecutionStatus.UNSTABLE;
            case "ABORTED" -> PipelineExecutionStatus.ABORTED;
            case "TIMED_OUT" -> PipelineExecutionStatus.TIMED_OUT;
            default -> null;
        };
    }

    private String normalizeStageStatus(String raw) {
        return switch (raw.trim().toUpperCase()) {
            case "PENDING" -> "PENDING";
            case "RUNNING" -> "RUNNING";
            case "SUCCESS", "SUCCEEDED" -> "SUCCEEDED";
            case "FAILURE", "FAILED" -> "FAILED";
            case "UNSTABLE" -> "UNSTABLE";
            case "ABORTED" -> "ABORTED";
            case "SKIPPED" -> "SKIPPED";
            default -> "RUNNING";
        };
    }

    private boolean isTerminalStageStatus(String status) {
        return "SUCCEEDED".equals(status) || "FAILED".equals(status)
                || "UNSTABLE".equals(status) || "ABORTED".equals(status) || "SKIPPED".equals(status);
    }

    private void recordMetric(String outcome) {
        meterRegistry.counter("copilot_webhooks_received_total", "provider", "JENKINS", "outcome", outcome)
                .increment();
    }
}
