package com.copilot.observability;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalDouble;
import java.util.UUID;

/**
 * Curated PromQL telemetry client (Section 7.2, 8.3, 10.1).
 * Only executes allowlisted, parameterized PromQL templates—never arbitrary user/LLM PromQL.
 */
@Service
@EnableConfigurationProperties(PrometheusProperties.class)
public class PrometheusClientService {

    private static final Logger log = LoggerFactory.getLogger(PrometheusClientService.class);

    private record MetricPreset(String name, String unit, String promQlTemplate) {}

    private static final List<MetricPreset> DEPLOYMENT_PRESETS = List.of(
            new MetricPreset("container_cpu_usage_rate", "cores",
                    "sum(rate(container_cpu_usage_seconds_total{name=\"%s\"}[5m]))"),
            new MetricPreset("container_memory_rss_mb", "MB",
                    "sum(container_memory_rss{name=\"%s\"}) / 1048576"),
            new MetricPreset("http_5xx_rate", "req/s",
                    "sum(rate(http_requests_total{status=~\"5..\"}[5m]))"),
            new MetricPreset("sample_app_up", "bool",
                    "max(sample_app_up)")
    );

    private final PrometheusProperties properties;
    private final MetricSnapshotRepository snapshotRepository;
    private final JsonMapper jsonMapper;

    public PrometheusClientService(
            PrometheusProperties properties,
            MetricSnapshotRepository snapshotRepository,
            JsonMapper jsonMapper
    ) {
        this.properties = properties;
        this.snapshotRepository = snapshotRepository;
        this.jsonMapper = jsonMapper;
    }

    @Transactional
    public List<MetricSnapshotEntity> captureDeploymentSnapshots(
            UUID workspaceId,
            UUID projectId,
            @Nullable UUID deploymentId,
            String containerName,
            String windowLabel
    ) {
        String safeContainer = sanitizeLabelValue(containerName);
        List<MetricSnapshotEntity> saved = new ArrayList<>();
        for (MetricPreset preset : DEPLOYMENT_PRESETS) {
            String query = preset.promQlTemplate().contains("%s")
                    ? preset.promQlTemplate().formatted(safeContainer)
                    : preset.promQlTemplate();
            queryScalar(query).ifPresent(value -> saved.add(snapshotRepository.save(
                    new MetricSnapshotEntity(
                            workspaceId,
                            projectId,
                            deploymentId,
                            preset.name(),
                            value,
                            preset.unit(),
                            windowLabel
                    )
            )));
        }
        return saved;
    }

    public OptionalDouble queryScalar(String promQl) {
        try {
            SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(Duration.ofSeconds(2));
            factory.setReadTimeout(Duration.ofSeconds(4));

            RestClient client = RestClient.builder()
                    .baseUrl(properties.baseUrl().replaceAll("/+$", ""))
                    .requestFactory(factory)
                    .build();

            String body = client.get()
                    .uri(uriBuilder -> uriBuilder.path("/api/v1/query").queryParam("query", promQl).build())
                    .retrieve()
                    .body(String.class);

            JsonNode root = jsonMapper.readTree(body != null ? body : "{}");
            if (!"success".equals(root.path("status").asString())) {
                return OptionalDouble.empty();
            }
            JsonNode results = root.path("data").path("result");
            if (!results.isArray() || results.isEmpty()) {
                return OptionalDouble.empty();
            }
            JsonNode valuePair = results.get(0).path("value");
            if (valuePair.isArray() && valuePair.size() >= 2) {
                double parsed = Double.parseDouble(valuePair.get(1).asString());
                if (Double.isFinite(parsed)) {
                    return OptionalDouble.of(parsed);
                }
            }
            return OptionalDouble.empty();
        } catch (Exception ex) {
            log.debug("Prometheus query unavailable ({}): {}", promQl, ex.getMessage());
            return OptionalDouble.empty();
        }
    }

    private String sanitizeLabelValue(String value) {
        return value.replaceAll("[^a-zA-Z0-9._-]", "");
    }
}
