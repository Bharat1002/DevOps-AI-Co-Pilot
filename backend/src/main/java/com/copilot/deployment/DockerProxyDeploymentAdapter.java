package com.copilot.deployment;

import com.copilot.common.error.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Communicates exclusively with tecnativa/docker-socket-proxy over HTTP (ADR-005).
 * Enforces copilot.managed=true label on every inspect/stop/remove/logs operation,
 * never sets Privileged=true, and never mounts host volumes.
 */
@Component
@EnableConfigurationProperties(DeploymentProperties.class)
public class DockerProxyDeploymentAdapter implements DeploymentAdapter {

    private static final Logger log = LoggerFactory.getLogger(DockerProxyDeploymentAdapter.class);

    private final DeploymentProperties properties;
    private final JsonMapper jsonMapper;

    public DockerProxyDeploymentAdapter(DeploymentProperties properties, JsonMapper jsonMapper) {
        this.properties = properties;
        this.jsonMapper = jsonMapper;
    }

    @Override
    public DeployResult deploy(DeploySpec spec) {
        RestClient client = proxyClient();

        // 1. Pull immutable image digest / tag
        client.post()
                .uri(uriBuilder -> uriBuilder
                        .path("/images/create")
                        .queryParam("fromImage", spec.imageReference())
                        .build())
                .retrieve()
                .toBodilessEntity();

        // 2. If a container with the same deterministic name exists, verify copilot.managed=true before replacing
        try {
            ContainerInspection existing = rawInspect(client, spec.containerName());
            ensureManaged(existing, spec.containerName());
            stopAndRemoveInternal(client, existing.containerId());
        } catch (HttpClientErrorException.NotFound ignored) {
            // Fresh deployment
        }

        // 3. Create container with mandatory copilot.managed=true labels and non-privileged HostConfig
        Map<String, String> labels = new LinkedHashMap<>();
        labels.put(LABEL_MANAGED, "true");
        labels.put(LABEL_WORKSPACE_ID, spec.workspaceId().toString());
        labels.put(LABEL_PROJECT_ID, spec.projectId().toString());
        labels.put(LABEL_ENV, spec.environmentName());

        List<String> envList = new ArrayList<>();
        spec.envVars().forEach((k, v) -> envList.add(k + "=" + v));

        String containerPortKey = spec.containerPort() + "/tcp";
        Map<String, Object> hostConfig = new LinkedHashMap<>();
        hostConfig.put("Privileged", false);
        hostConfig.put("NetworkMode", properties.networkName());
        hostConfig.put("PortBindings", Map.of(
                containerPortKey,
                List.of(Map.of("HostIp", "127.0.0.1", "HostPort", String.valueOf(spec.hostPort())))
        ));

        Map<String, Object> createPayload = new LinkedHashMap<>();
        createPayload.put("Image", spec.imageReference());
        createPayload.put("Env", envList);
        createPayload.put("Labels", labels);
        createPayload.put("ExposedPorts", Map.of(containerPortKey, Map.of()));
        createPayload.put("HostConfig", hostConfig);

        String createdBody = client.post()
                .uri(uriBuilder -> uriBuilder
                        .path("/containers/create")
                        .queryParam("name", spec.containerName())
                        .build())
                .contentType(MediaType.APPLICATION_JSON)
                .body(createPayload)
                .retrieve()
                .body(String.class);

        JsonNode createdJson = jsonMapper.readTree(createdBody != null ? createdBody : "{}");
        String containerId = createdJson.path("Id").asString("");
        if (containerId.isBlank()) {
            throw new IllegalStateException("Docker proxy did not return container Id on create");
        }

        // 4. Start container
        client.post()
                .uri("/containers/{id}/start", containerId)
                .retrieve()
                .toBodilessEntity();

        String normalizedPath = spec.healthPath().startsWith("/") ? spec.healthPath() : "/" + spec.healthPath();
        String probeUrl = "http://127.0.0.1:" + spec.hostPort() + normalizedPath;
        log.info("Started managed container {} (id={}) for image {}", spec.containerName(), containerId, spec.imageReference());
        return new DeployResult(containerId, spec.containerName(), probeUrl);
    }

    @Override
    public ContainerInspection inspectContainer(String containerIdOrName) {
        RestClient client = proxyClient();
        ContainerInspection inspection = rawInspect(client, containerIdOrName);
        ensureManaged(inspection, containerIdOrName);
        return inspection;
    }

    @Override
    public void stopAndRemove(String containerIdOrName) {
        RestClient client = proxyClient();
        ContainerInspection inspection = rawInspect(client, containerIdOrName);
        ensureManaged(inspection, containerIdOrName);
        stopAndRemoveInternal(client, inspection.containerId());
    }

    @Override
    public String fetchContainerLogs(String containerIdOrName, int tailLines) {
        RestClient client = proxyClient();
        ContainerInspection inspection = rawInspect(client, containerIdOrName);
        ensureManaged(inspection, containerIdOrName);

        byte[] raw = client.get()
                .uri(uriBuilder -> uriBuilder
                        .path("/containers/{id}/logs")
                        .queryParam("stdout", "1")
                        .queryParam("stderr", "1")
                        .queryParam("tail", Math.clamp(tailLines, 1, 2000))
                        .build(inspection.containerId()))
                .retrieve()
                .body(byte[].class);

        if (raw == null || raw.length == 0) {
            return "";
        }
        return stripDockerStreamHeaders(raw);
    }

    private ContainerInspection rawInspect(RestClient client, String containerIdOrName) {
        String body = client.get()
                .uri("/containers/{id}/json", containerIdOrName)
                .retrieve()
                .body(String.class);

        JsonNode root = jsonMapper.readTree(body != null ? body : "{}");
        String id = root.path("Id").asString(containerIdOrName);
        JsonNode state = root.path("State");
        String status = state.path("Status").asString("unknown");
        boolean running = state.path("Running").asBoolean(false);
        int restartCount = root.path("RestartCount").asInt(0);

        Map<String, String> labels = new LinkedHashMap<>();
        JsonNode labelsNode = root.path("Config").path("Labels");
        if (labelsNode.isObject()) {
            labelsNode.properties().forEach(entry -> labels.put(entry.getKey(), entry.getValue().asString("")));
        }
        boolean managed = "true".equalsIgnoreCase(labels.get(LABEL_MANAGED));
        return new ContainerInspection(id, status, running, restartCount, managed, labels);
    }

    private void ensureManaged(ContainerInspection inspection, String ref) {
        if (!inspection.managedByCopilot()) {
            throw ApiException.forbidden(
                    "Refused operation on unmanaged container '" + ref + "': missing label copilot.managed=true"
            );
        }
    }

    private void stopAndRemoveInternal(RestClient client, String containerId) {
        try {
            client.post()
                    .uri(uriBuilder -> uriBuilder.path("/containers/{id}/stop").queryParam("t", "5").build(containerId))
                    .retrieve()
                    .toBodilessEntity();
        } catch (HttpClientErrorException ignored) {
            // 304 Not Modified / 404 already stopped
        }
        client.delete()
                .uri(uriBuilder -> uriBuilder.path("/containers/{id}").queryParam("force", "true").build(containerId))
                .retrieve()
                .toBodilessEntity();
    }

    private RestClient proxyClient() {
        String baseUrl = properties.dockerProxyUrl()
                .replaceFirst("^tcp://", "http://")
                .replaceAll("/+$", "");
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(30));
        return RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .build();
    }

    private String stripDockerStreamHeaders(byte[] raw) {
        // Docker multiplexed stream frames have an 8-byte header when TTY is disabled
        if (raw.length >= 8 && (raw[0] == 1 || raw[0] == 2) && raw[1] == 0 && raw[2] == 0 && raw[3] == 0) {
            StringBuilder sb = new StringBuilder();
            int pos = 0;
            while (pos + 8 <= raw.length) {
                int len = ((raw[pos + 4] & 0xFF) << 24)
                        | ((raw[pos + 5] & 0xFF) << 16)
                        | ((raw[pos + 6] & 0xFF) << 8)
                        | (raw[pos + 7] & 0xFF);
                pos += 8;
                if (len < 0 || pos + len > raw.length) {
                    return new String(raw, StandardCharsets.UTF_8);
                }
                sb.append(new String(raw, pos, len, StandardCharsets.UTF_8));
                pos += len;
            }
            return sb.toString();
        }
        return new String(raw, StandardCharsets.UTF_8);
    }
}
