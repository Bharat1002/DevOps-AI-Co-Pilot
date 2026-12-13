package com.copilot.pipeline;

import com.copilot.common.error.ApiException;
import com.copilot.common.web.CorrelationIdFilter;
import com.copilot.integration.IntegrationEntity;
import com.copilot.integration.IntegrationProvider;
import com.copilot.integration.IntegrationRepository;
import com.copilot.integration.IntegrationService;
import com.copilot.integration.PipelineMappingEntity;
import com.copilot.integration.PipelineMappingRepository;
import com.copilot.integration.RepositoryEntity;
import com.copilot.integration.RepositoryRepository;
import com.copilot.integration.WebhookDeliveryEntity;
import com.copilot.integration.WebhookDeliveryRepository;
import com.copilot.outbox.OutboxService;
import io.micrometer.core.instrument.MeterRegistry;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class GitHubWebhookService {

    public static final int MAX_PAYLOAD_BYTES = 1_048_576; // 1 MB hard cap (M3 watch-out)

    private static final Logger log = LoggerFactory.getLogger(GitHubWebhookService.class);

    public record WebhookReceiptResponse(
            String status,
            String deliveryId,
            List<UUID> executionIds
    ) {}

    private final WebhookDeliveryRepository deliveryRepository;
    private final RepositoryRepository repositoryRepository;
    private final IntegrationRepository integrationRepository;
    private final IntegrationService integrationService;
    private final PipelineMappingRepository mappingRepository;
    private final PipelineExecutionRepository executionRepository;
    private final OutboxService outboxService;
    private final HmacSignatureVerifier hmacVerifier;
    private final BranchPatternMatcher branchMatcher;
    private final JsonMapper jsonMapper;
    private final MeterRegistry meterRegistry;

    public GitHubWebhookService(
            WebhookDeliveryRepository deliveryRepository,
            RepositoryRepository repositoryRepository,
            IntegrationRepository integrationRepository,
            IntegrationService integrationService,
            PipelineMappingRepository mappingRepository,
            PipelineExecutionRepository executionRepository,
            OutboxService outboxService,
            HmacSignatureVerifier hmacVerifier,
            BranchPatternMatcher branchMatcher,
            JsonMapper jsonMapper,
            MeterRegistry meterRegistry
    ) {
        this.deliveryRepository = deliveryRepository;
        this.repositoryRepository = repositoryRepository;
        this.integrationRepository = integrationRepository;
        this.integrationService = integrationService;
        this.mappingRepository = mappingRepository;
        this.executionRepository = executionRepository;
        this.outboxService = outboxService;
        this.hmacVerifier = hmacVerifier;
        this.branchMatcher = branchMatcher;
        this.jsonMapper = jsonMapper;
        this.meterRegistry = meterRegistry;
    }

    @Transactional(noRollbackFor = ApiException.class)
    public WebhookReceiptResponse processWebhook(
            @Nullable String deliveryId,
            @Nullable String eventType,
            @Nullable String signatureHeader,
            byte[] rawBody
    ) {
        if (rawBody.length > MAX_PAYLOAD_BYTES) {
            recordMetric("REJECTED");
            throw ApiException.payloadTooLarge("Webhook payload exceeds maximum allowed size of 1 MB.");
        }
        if (deliveryId == null || deliveryId.isBlank()) {
            recordMetric("REJECTED");
            throw ApiException.badRequest("missing-delivery-id", "Missing X-GitHub-Delivery header.");
        }
        if (eventType == null || eventType.isBlank()) {
            recordMetric("REJECTED");
            throw ApiException.badRequest("missing-event-type", "Missing X-GitHub-Event header.");
        }

        String trimmedDeliveryId = deliveryId.trim();
        String trimmedEvent = eventType.trim();
        String payloadHash = hmacVerifier.sha256Hex(rawBody);

        // Idempotency guard: duplicate delivery returns 200 DUPLICATE without re-triggering
        if (deliveryRepository.existsByProviderAndDeliveryId(IntegrationProvider.GITHUB, trimmedDeliveryId)) {
            recordMetric("DUPLICATE");
            return new WebhookReceiptResponse("DUPLICATE", trimmedDeliveryId, List.of());
        }

        JsonNode root;
        try {
            root = jsonMapper.readTree(rawBody);
        } catch (Exception ex) {
            recordMetric("REJECTED");
            throw ApiException.badRequest("invalid-json", "Webhook payload is not valid JSON.");
        }

        String fullName = root.path("repository").path("full_name").asString("");
        String[] ownerAndName = fullName.split("/", 2);
        if (ownerAndName.length != 2 || ownerAndName[0].isBlank() || ownerAndName[1].isBlank()) {
            recordRejectedDelivery(trimmedDeliveryId, trimmedEvent, payloadHash);
            recordMetric("REJECTED");
            throw ApiException.unauthorized("Repository cannot be verified for webhook signature.");
        }

        List<RepositoryEntity> candidates = repositoryRepository
                .findByOwnerIgnoreCaseAndNameIgnoreCase(ownerAndName[0], ownerAndName[1]);

        List<RepositoryEntity> verifiedRepos = new ArrayList<>();
        for (RepositoryEntity repo : candidates) {
            IntegrationEntity integration = integrationRepository.findById(repo.getIntegrationId()).orElse(null);
            if (integration == null) {
                continue;
            }
            String webhookSecret = integrationService.decryptWebhookSecret(integration);
            if (webhookSecret != null && hmacVerifier.verify(webhookSecret, rawBody, signatureHeader)) {
                verifiedRepos.add(repo);
            }
        }

        if (verifiedRepos.isEmpty()) {
            recordRejectedDelivery(trimmedDeliveryId, trimmedEvent, payloadHash);
            recordMetric("REJECTED");
            throw ApiException.unauthorized("Invalid or missing X-Hub-Signature-256 signature.");
        }

        // Persist ACCEPTED delivery atomically alongside pipeline executions and outbox events
        deliveryRepository.save(new WebhookDeliveryEntity(
                IntegrationProvider.GITHUB,
                trimmedDeliveryId,
                trimmedEvent,
                true,
                "ACCEPTED",
                payloadHash
        ));

        if ("ping".equalsIgnoreCase(trimmedEvent)) {
            recordMetric("ACCEPTED");
            return new WebhookReceiptResponse("ACCEPTED", trimmedDeliveryId, List.of());
        }

        String branch = extractBranch(trimmedEvent, root);
        String commitSha = extractCommitSha(trimmedEvent, root);
        String commitMessage = extractCommitMessage(trimmedEvent, root);

        if (branch == null || commitSha == null || commitSha.isBlank()) {
            recordMetric("ACCEPTED");
            return new WebhookReceiptResponse("ACCEPTED", trimmedDeliveryId, List.of());
        }

        String correlationId = CorrelationIdFilter.currentCorrelationId(null);
        List<UUID> createdExecutions = new ArrayList<>();

        for (RepositoryEntity repo : verifiedRepos) {
            List<PipelineMappingEntity> mappings = mappingRepository
                    .findByRepositoryIdAndEnabledTrueOrderByCreatedAtAsc(repo.getId());
            for (PipelineMappingEntity mapping : mappings) {
                if (!branchMatcher.matches(mapping.getBranchPattern(), branch)) {
                    continue;
                }

                PipelineExecutionEntity execution = executionRepository.save(new PipelineExecutionEntity(
                        repo.getWorkspaceId(),
                        repo.getId(),
                        mapping.getId(),
                        "WEBHOOK",
                        null,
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

                createdExecutions.add(execution.getId());
                log.info("Queued pipeline execution {} for repo {}/{} branch={} sha={}",
                        execution.getId(), repo.getOwner(), repo.getName(), branch, commitSha);
            }
        }

        recordMetric("ACCEPTED");
        return new WebhookReceiptResponse("ACCEPTED", trimmedDeliveryId, createdExecutions);
    }

    private void recordRejectedDelivery(String deliveryId, String eventType, String payloadHash) {
        if (!deliveryRepository.existsByProviderAndDeliveryId(IntegrationProvider.GITHUB, deliveryId)) {
            deliveryRepository.save(new WebhookDeliveryEntity(
                    IntegrationProvider.GITHUB,
                    deliveryId,
                    eventType,
                    false,
                    "REJECTED",
                    payloadHash
            ));
        }
    }

    private @Nullable String extractBranch(String eventType, JsonNode root) {
        if ("push".equalsIgnoreCase(eventType)) {
            String ref = root.path("ref").asString("");
            if (ref.startsWith("refs/heads/")) {
                return ref.substring("refs/heads/".length());
            }
            return ref.isBlank() ? null : ref;
        }
        if ("pull_request".equalsIgnoreCase(eventType)) {
            String ref = root.path("pull_request").path("head").path("ref").asString("");
            return ref.isBlank() ? null : ref;
        }
        return null;
    }

    private @Nullable String extractCommitSha(String eventType, JsonNode root) {
        if ("push".equalsIgnoreCase(eventType)) {
            String after = root.path("after").asString("");
            if (!after.isBlank() && !after.matches("^0+$")) {
                return after;
            }
            String headId = root.path("head_commit").path("id").asString("");
            return headId.isBlank() ? null : headId;
        }
        if ("pull_request".equalsIgnoreCase(eventType)) {
            String sha = root.path("pull_request").path("head").path("sha").asString("");
            return sha.isBlank() ? null : sha;
        }
        return null;
    }

    private @Nullable String extractCommitMessage(String eventType, JsonNode root) {
        if ("push".equalsIgnoreCase(eventType)) {
            String msg = root.path("head_commit").path("message").asString("");
            return msg.isBlank() ? null : msg;
        }
        if ("pull_request".equalsIgnoreCase(eventType)) {
            String title = root.path("pull_request").path("title").asString("");
            return title.isBlank() ? null : title;
        }
        return null;
    }

    private void recordMetric(String outcome) {
        meterRegistry.counter("copilot_webhooks_received_total", "provider", "GITHUB", "outcome", outcome)
                .increment();
    }
}
