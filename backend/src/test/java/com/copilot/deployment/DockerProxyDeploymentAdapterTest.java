package com.copilot.deployment;

import com.copilot.common.error.ApiException;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DockerProxyDeploymentAdapterTest {

    static WireMockServer proxyMock;

    @BeforeAll
    static void start() {
        proxyMock = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
        proxyMock.start();
    }

    @AfterAll
    static void stop() {
        if (proxyMock != null) proxyMock.stop();
    }

    @Test
    void refusesToInspectStopOrReadLogsOfUnmanagedContainer() {
        proxyMock.stubFor(get(urlEqualTo("/containers/host-db/json"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "Id": "host-db",
                                  "RestartCount": 0,
                                  "State": { "Status": "running", "Running": true },
                                  "Config": { "Labels": { "com.example.role": "database" } }
                                }
                                """)));

        DockerProxyDeploymentAdapter adapter = new DockerProxyDeploymentAdapter(
                new DeploymentProperties("http://localhost:" + proxyMock.port(), "observability-net", 2, 10),
                JsonMapper.builder().build()
        );

        assertThatThrownBy(() -> adapter.inspectContainer("host-db"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("copilot.managed=true");
        assertThatThrownBy(() -> adapter.stopAndRemove("host-db"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("copilot.managed=true");
        assertThatThrownBy(() -> adapter.fetchContainerLogs("host-db", 50))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("copilot.managed=true");

        proxyMock.verify(0, postRequestedFor(urlPathEqualTo("/containers/host-db/stop")));
        proxyMock.verify(0, deleteRequestedFor(urlPathEqualTo("/containers/host-db")));
    }

    @Test
    void deploysNonPrivilegedManagedContainerViaSocketProxy() {
        proxyMock.stubFor(post(urlPathEqualTo("/images/create"))
                .willReturn(aResponse().withStatus(200).withBody("{\"status\":\"Pulled\"}")));
        proxyMock.stubFor(get(urlEqualTo("/containers/copilot-sample-app-dev/json"))
                .willReturn(aResponse().withStatus(404)));
        proxyMock.stubFor(post(urlPathEqualTo("/containers/create"))
                .withRequestBody(containing("\"copilot.managed\":\"true\""))
                .withRequestBody(containing("\"Privileged\":false"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"Id\":\"cid-managed-123\"}")));
        proxyMock.stubFor(post(urlEqualTo("/containers/cid-managed-123/start"))
                .willReturn(aResponse().withStatus(204)));

        DockerProxyDeploymentAdapter adapter = new DockerProxyDeploymentAdapter(
                new DeploymentProperties("http://localhost:" + proxyMock.port(), "observability-net", 2, 10),
                JsonMapper.builder().build()
        );

        var result = adapter.deploy(new DeploymentAdapter.DeploySpec(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "sample-app",
                "DEV",
                "localhost:5000/sample-app@sha256:abc123",
                "copilot-sample-app-dev",
                3000,
                3101,
                "/health",
                Map.of("APP_DB_URL", "postgres://db:5432/orders")
        ));

        assertThat(result.containerId()).isEqualTo("cid-managed-123");
        assertThat(result.probeUrl()).isEqualTo("http://127.0.0.1:3101/health");
    }
}
