package com.copilot.pipeline;

import com.copilot.integration.IntegrationEntity;
import com.copilot.integration.IntegrationProvider;
import com.copilot.integration.IntegrationRepository;
import com.copilot.integration.IntegrationService;
import com.copilot.outbox.OutboxEventEntity;
import com.copilot.outbox.OutboxEventHandler;
import com.copilot.outbox.OutboxService;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.HttpClientErrorException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Component
public class TriggerJenkinsOutboxHandler implements OutboxEventHandler {

    private static final Logger log = LoggerFactory.getLogger(TriggerJenkinsOutboxHandler.class);

    private final PipelineExecutionRepository executionRepository;
    private final IntegrationRepository integrationRepository;
    private final IntegrationService integrationService;
    private final JenkinsClientService jenkinsClient;
    private final MeterRegistry meterRegistry;

    public TriggerJenkinsOutboxHandler(
            PipelineExecutionRepository executionRepository,
            IntegrationRepository integrationRepository,
            IntegrationService integrationService,
            JenkinsClientService jenkinsClient,
            MeterRegistry meterRegistry
    ) {
        this.executionRepository = executionRepository;
        this.integrationRepository = integrationRepository;
        this.integrationService = integrationService;
        this.jenkinsClient = jenkinsClient;
        this.meterRegistry = meterRegistry;
    }

    @Override
    public String eventType() {
        return OutboxService.EVENT_TRIGGER_JENKINS_BUILD;
    }

    @Override
    @Transactional
    public void handle(OutboxEventEntity event) {
        Map<String, Object> payload = event.getPayloadJson();
        UUID executionId = UUID.fromString(String.valueOf(payload.get("executionId")));
        String jenkinsJobName = String.valueOf(payload.get("jenkinsJobName"));

        PipelineExecutionEntity execution = executionRepository.findById(executionId)
                .orElseThrow(() -> new IllegalStateException("Pipeline execution not found: " + executionId));

        if (execution.getStatus().isTerminal() || execution.getStatus() == PipelineExecutionStatus.QUEUED
                || execution.getStatus() == PipelineExecutionStatus.RUNNING) {
            return;
        }

        IntegrationEntity jenkinsIntegration = integrationRepository
                .findFirstByWorkspaceIdAndProviderAndStatusOrderByCreatedAtDesc(
                        execution.getWorkspaceId(),
                        IntegrationProvider.JENKINS,
                        "ACTIVE"
                )
                .orElse(null);

        if (jenkinsIntegration == null) {
            execution.transitionTo(PipelineExecutionStatus.FAILED, Instant.now());
            executionRepository.save(execution);
            meterRegistry.counter("copilot_jenkins_triggers_total", "outcome", "NO_INTEGRATION").increment();
            log.warn("No active JENKINS integration found for workspace {}; marked execution {} FAILED",
                    execution.getWorkspaceId(), executionId);
            return;
        }

        execution.transitionTo(PipelineExecutionStatus.TRIGGERING, Instant.now());
        executionRepository.save(execution);

        Map<String, String> params = new LinkedHashMap<>();
        params.put("EXECUTION_ID", execution.getId().toString());
        params.put("COMMIT_SHA", execution.getCommitSha());
        params.put("BRANCH", execution.getBranch());
        if (execution.getCorrelationId() != null) {
            params.put("CORRELATION_ID", execution.getCorrelationId());
        }

        String secret = integrationService.decryptSecret(jenkinsIntegration);
        try {
            long queueId = jenkinsClient.triggerBuild(jenkinsIntegration.getBaseUrl(), secret, jenkinsJobName, params);
            execution.setJenkinsQueueId(queueId);
            execution.transitionTo(PipelineExecutionStatus.QUEUED, Instant.now());
            executionRepository.save(execution);
            meterRegistry.counter("copilot_jenkins_triggers_total", "outcome", "QUEUED").increment();
            log.info("Triggered Jenkins job '{}' for execution {} -> queueId={}", jenkinsJobName, executionId, queueId);
        } catch (HttpClientErrorException ex) {
            // Unrecoverable 4xx (e.g., 404 job missing / 401 bad creds) -> mark FAILED cleanly without infinite retries
            execution.transitionTo(PipelineExecutionStatus.FAILED, Instant.now());
            executionRepository.save(execution);
            meterRegistry.counter("copilot_jenkins_triggers_total", "outcome", "CLIENT_ERROR").increment();
            log.error("Unrecoverable Jenkins 4xx error ({}) for execution {}: {}",
                    ex.getStatusCode(), executionId, ex.getMessage());
        }
    }
}
