package com.copilot.deployment;

import com.copilot.common.redaction.RedactionService;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class DeploymentHealthProber {

    public record ProbeSummary(
            boolean healthy,
            List<DeploymentHealthCheckEntity> checks,
            String failureSummary
    ) {}

    private final DeploymentAdapter deploymentAdapter;
    private final DeploymentHealthCheckRepository healthCheckRepository;
    private final DeploymentProperties properties;
    private final RedactionService redactionService;

    public DeploymentHealthProber(
            DeploymentAdapter deploymentAdapter,
            DeploymentHealthCheckRepository healthCheckRepository,
            DeploymentProperties properties,
            RedactionService redactionService
    ) {
        this.deploymentAdapter = deploymentAdapter;
        this.healthCheckRepository = healthCheckRepository;
        this.properties = properties;
        this.redactionService = redactionService;
    }

    public ProbeSummary verifyDeployment(UUID deploymentId, String containerId, String probeUrl) {
        int attempts = properties.healthProbeAttempts();
        long intervalMs = properties.healthProbeIntervalMs();
        List<DeploymentHealthCheckEntity> checks = new ArrayList<>();
        boolean allHealthy = true;
        String lastFailure = "";

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(5));
        RestClient http = RestClient.builder().requestFactory(factory).build();

        for (int attempt = 1; attempt <= attempts; attempt++) {
            DeploymentAdapter.ContainerInspection inspection;
            try {
                inspection = deploymentAdapter.inspectContainer(containerId);
            } catch (Exception ex) {
                DeploymentHealthCheckEntity failed = healthCheckRepository.save(new DeploymentHealthCheckEntity(
                        deploymentId,
                        probeUrl,
                        null,
                        null,
                        "inspect_error",
                        0,
                        false,
                        redactionService.redact("Container inspection failed: " + ex.getMessage())
                ));
                checks.add(failed);
                allHealthy = false;
                lastFailure = "Container inspection failed: " + ex.getMessage();
                break;
            }

            long startNs = System.nanoTime();
            Integer httpStatus = null;
            String errorExcerpt = null;
            boolean probeOk = false;

            if (!inspection.running()) {
                errorExcerpt = "Container is not running (status=" + inspection.status()
                        + ", restarts=" + inspection.restartCount() + ")";
            } else {
                try {
                    ResponseEntity<String> resp = http.get()
                            .uri(probeUrl)
                            .retrieve()
                            .onStatus(status -> true, (req, res) -> {})
                            .toEntity(String.class);
                    httpStatus = resp.getStatusCode().value();
                    if (httpStatus >= 200 && httpStatus < 300 && inspection.restartCount() == 0) {
                        probeOk = true;
                    } else {
                        String bodySnippet = resp.getBody() != null
                                ? resp.getBody().substring(0, Math.min(400, resp.getBody().length()))
                                : "";
                        errorExcerpt = "HTTP " + httpStatus + " restarts=" + inspection.restartCount()
                                + (bodySnippet.isBlank() ? "" : " body=" + bodySnippet);
                    }
                } catch (Exception ex) {
                    errorExcerpt = "HTTP probe error: " + ex.getMessage();
                }
            }

            int latencyMs = (int) ((System.nanoTime() - startNs) / 1_000_000L);
            DeploymentHealthCheckEntity check = healthCheckRepository.save(new DeploymentHealthCheckEntity(
                    deploymentId,
                    probeUrl,
                    httpStatus,
                    latencyMs,
                    inspection.status(),
                    inspection.restartCount(),
                    probeOk,
                    errorExcerpt != null ? redactionService.redact(errorExcerpt) : null
            ));
            checks.add(check);

            if (!probeOk) {
                allHealthy = false;
                lastFailure = errorExcerpt != null ? errorExcerpt : "Health check failed";
                break;
            }

            if (attempt < attempts && intervalMs > 0) {
                try {
                    Thread.sleep(intervalMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    allHealthy = false;
                    lastFailure = "Health probe interrupted";
                    break;
                }
            }
        }

        return new ProbeSummary(allHealthy, checks, lastFailure);
    }
}
