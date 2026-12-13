package com.copilot.pipeline;

import com.copilot.integration.IntegrationEntity;
import com.copilot.integration.IntegrationProvider;
import com.copilot.integration.IntegrationRepository;
import com.copilot.integration.IntegrationService;
import com.copilot.integration.PipelineMappingEntity;
import com.copilot.integration.PipelineMappingRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * 60-second Jenkins Reconciliation Poller (Section 7.4).
 * Resolves QUEUED queue items -> build numbers, recovers missed terminal webhooks,
 * stores gzipped console logs, and marks hung builds TIMED_OUT.
 */
@Service
public class JenkinsReconciliationWorker {

    private static final Logger log = LoggerFactory.getLogger(JenkinsReconciliationWorker.class);

    private final JenkinsProperties properties;
    private final PipelineExecutionRepository executionRepository;
    private final PipelineMappingRepository mappingRepository;
    private final IntegrationRepository integrationRepository;
    private final IntegrationService integrationService;
    private final JenkinsClientService jenkinsClient;
    private final JenkinsWebhookService jenkinsWebhookService;

    public JenkinsReconciliationWorker(
            JenkinsProperties properties,
            PipelineExecutionRepository executionRepository,
            PipelineMappingRepository mappingRepository,
            IntegrationRepository integrationRepository,
            IntegrationService integrationService,
            JenkinsClientService jenkinsClient,
            JenkinsWebhookService jenkinsWebhookService
    ) {
        this.properties = properties;
        this.executionRepository = executionRepository;
        this.mappingRepository = mappingRepository;
        this.integrationRepository = integrationRepository;
        this.integrationService = integrationService;
        this.jenkinsClient = jenkinsClient;
        this.jenkinsWebhookService = jenkinsWebhookService;
    }

    @Scheduled(fixedDelayString = "${copilot.jenkins.reconcile-interval-ms:60000}")
    public void scheduledReconcile() {
        if (!properties.reconcileEnabled()) {
            return;
        }
        reconcileActiveExecutions(Duration.ofSeconds(30));
    }

    @Transactional
    public int reconcileActiveExecutions(Duration minimumAge) {
        Instant now = Instant.now();
        Instant cutoff = now.minus(minimumAge);
        List<PipelineExecutionEntity> active = executionRepository.findByStatusInAndCreatedAtBefore(
                List.of(PipelineExecutionStatus.QUEUED, PipelineExecutionStatus.RUNNING),
                cutoff
        );

        int updatedCount = 0;
        for (PipelineExecutionEntity execution : active) {
            try {
                if (reconcileSingle(execution, now)) {
                    executionRepository.save(execution);
                    updatedCount++;
                }
            } catch (Exception ex) {
                log.warn("Reconciliation failed for execution {}: {}", execution.getId(), ex.getMessage());
            }
        }
        return updatedCount;
    }

    private boolean reconcileSingle(PipelineExecutionEntity execution, Instant now) {
        // Check timeout guard first
        Duration elapsed = Duration.between(execution.getCreatedAt(), now);
        if (elapsed.toMinutes() >= properties.maxBuildDurationMinutes()) {
            execution.transitionTo(PipelineExecutionStatus.TIMED_OUT, now);
            log.warn("Marked execution {} as TIMED_OUT after {} minutes", execution.getId(), elapsed.toMinutes());
            return true;
        }

        IntegrationEntity jenkinsIntegration = integrationRepository
                .findFirstByWorkspaceIdAndProviderAndStatusOrderByCreatedAtDesc(
                        execution.getWorkspaceId(),
                        IntegrationProvider.JENKINS,
                        "ACTIVE"
                )
                .orElse(null);
        if (jenkinsIntegration == null) {
            return false;
        }

        String secret = integrationService.decryptSecret(jenkinsIntegration);
        boolean changed = false;

        // Step 1: Resolve QUEUED item -> buildNumber
        if (execution.getStatus() == PipelineExecutionStatus.QUEUED && execution.getJenkinsQueueId() != null) {
            JenkinsClientService.QueueItemStatus queueItem = jenkinsClient.getQueueItem(
                    jenkinsIntegration.getBaseUrl(),
                    secret,
                    execution.getJenkinsQueueId()
            );
            if (queueItem.cancelled()) {
                execution.transitionTo(PipelineExecutionStatus.ABORTED, now);
                return true;
            }
            if (queueItem.buildNumber() != null) {
                execution.setJenkinsBuildNumber(queueItem.buildNumber());
                if (queueItem.buildUrl() != null) {
                    execution.setJenkinsBuildUrl(queueItem.buildUrl());
                }
                execution.transitionTo(PipelineExecutionStatus.RUNNING, now);
                changed = true;
            }
        }

        // Step 2: Poll build status for RUNNING executions (including ones just promoted above)
        if (execution.getStatus() == PipelineExecutionStatus.RUNNING
                && execution.getJenkinsBuildNumber() != null
                && execution.getMappingId() != null) {
            PipelineMappingEntity mapping = mappingRepository.findById(execution.getMappingId()).orElse(null);
            if (mapping == null) {
                return changed;
            }
            JenkinsClientService.BuildInfo info = jenkinsClient.getBuildInfo(
                    jenkinsIntegration.getBaseUrl(),
                    secret,
                    mapping.getJenkinsJobName(),
                    execution.getJenkinsBuildNumber()
            );
            if (info.buildUrl() != null && execution.getJenkinsBuildUrl() == null) {
                execution.setJenkinsBuildUrl(info.buildUrl());
                changed = true;
            }
            if (!info.building() && info.result() != null) {
                PipelineExecutionStatus terminal = mapJenkinsResult(info.result());
                if (execution.transitionTo(terminal, now)) {
                    jenkinsWebhookService.captureConsoleLogBestEffort(execution);
                    log.info("Reconciler recovered terminal status {} for execution {} (build #{})",
                            terminal, execution.getId(), execution.getJenkinsBuildNumber());
                    changed = true;
                }
            }
        }

        return changed;
    }

    private PipelineExecutionStatus mapJenkinsResult(String result) {
        return switch (result.trim().toUpperCase()) {
            case "SUCCESS" -> PipelineExecutionStatus.SUCCEEDED;
            case "UNSTABLE" -> PipelineExecutionStatus.UNSTABLE;
            case "ABORTED" -> PipelineExecutionStatus.ABORTED;
            default -> PipelineExecutionStatus.FAILED;
        };
    }
}
