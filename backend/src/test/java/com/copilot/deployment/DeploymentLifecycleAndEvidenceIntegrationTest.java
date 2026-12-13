package com.copilot.deployment;

import com.copilot.auth.AuthCookieService;
import com.copilot.common.redaction.RedactionService;
import com.copilot.investigation.InvestigationEntity;
import com.copilot.investigation.InvestigationEvidenceEntity;
import com.copilot.investigation.InvestigationEvidenceRepository;
import com.copilot.investigation.InvestigationRepository;
import com.copilot.observability.MetricSnapshotRepository;
import com.copilot.outbox.OutboxEventRepository;
import com.copilot.outbox.OutboxService;
import com.copilot.support.PostgresTestcontainersConfig;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfig.class)
@ActiveProfiles("test")
class DeploymentLifecycleAndEvidenceIntegrationTest {

    static WireMockServer externalMock;

    @BeforeAll
    static void startMock() {
        externalMock = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
        externalMock.start();
    }

    @AfterAll
    static void stopMock() {
        if (externalMock != null) externalMock.stop();
    }

    @DynamicPropertySource
    static void configurePrometheus(DynamicPropertyRegistry registry) {
        registry.add("copilot.prometheus.base-url", () -> "http://localhost:" + externalMock.port());
    }

    @MockitoBean
    private DeploymentAdapter deploymentAdapter;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private MetricSnapshotRepository metricSnapshotRepository;

    @Autowired
    private InvestigationRepository investigationRepository;

    @Autowired
    private InvestigationEvidenceRepository evidenceRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private RedactionService redactionService;

    @Test
    void deploysHealthyWithMetricsAndCreatesRedactedInvestigationOnFailedDeploy() throws Exception {
        // Mock Prometheus instant query returning numeric metrics
        externalMock.stubFor(get(urlPathEqualTo("/api/v1/query"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"status\":\"success\",\"data\":{\"result\":[{\"value\":[1734070000,\"42.5\"]}]}}")));

        // Mock healthy & unhealthy sample-app /health endpoints
        externalMock.stubFor(get(urlEqualTo("/health-ok"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"status\":\"UP\"}")));
        externalMock.stubFor(get(urlEqualTo("/health-bad"))
                .willReturn(aResponse()
                        .withStatus(503)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"status\":\"DOWN\",\"reason\":\"Invalid APP_DB_URL configuration\"}")));

        var session = setupProject();

        // Create STAGING environment
        MvcResult envRes = mockMvc.perform(post("/api/v1/projects/{pid}/environments", session.projectId())
                        .cookie(session.access(), session.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, session.xsrf().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "STAGING",
                                  "targetConfig": {"hostPort": 3102, "containerPort": 3000, "healthPath": "/health"}
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        UUID envId = UUID.fromString(jsonMapper.readTree(envRes.getResponse().getContentAsString()).get("id").asText());

        // 1. Healthy deployment -> HEALTHY + metric snapshots recorded
        when(deploymentAdapter.deploy(any())).thenReturn(new DeploymentAdapter.DeployResult(
                "cid-healthy-1", "copilot-orders-staging", "http://localhost:" + externalMock.port() + "/health-ok"));
        when(deploymentAdapter.inspectContainer("cid-healthy-1")).thenReturn(new DeploymentAdapter.ContainerInspection(
                "cid-healthy-1", "running", true, 0, true, Map.of("copilot.managed", "true")));

        MvcResult dep1Res = mockMvc.perform(post("/api/v1/projects/{pid}/deployments", session.projectId())
                        .cookie(session.access(), session.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, session.xsrf().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "environmentId": "%s",
                                  "imageRepository": "localhost:5000/sample-app",
                                  "imageTag": "main-b1",
                                  "imageDigest": "sha256:aaaa1111"
                                }
                                """.formatted(envId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("HEALTHY"))
                .andExpect(jsonPath("$.healthChecks.length()").value(2))
                .andReturn();
        UUID dep1Id = UUID.fromString(jsonMapper.readTree(dep1Res.getResponse().getContentAsString()).get("id").asText());
        assertThat(metricSnapshotRepository.findByDeploymentIdOrderByObservedAtDesc(dep1Id)).isNotEmpty();

        // 2. Failing deployment (demo/fail-bad-config) with leaked secrets in container logs -> FAILED + redacted Investigation + Outbox event
        when(deploymentAdapter.deploy(any())).thenReturn(new DeploymentAdapter.DeployResult(
                "cid-bad-2", "copilot-orders-staging", "http://localhost:" + externalMock.port() + "/health-bad"));
        when(deploymentAdapter.inspectContainer("cid-bad-2")).thenReturn(new DeploymentAdapter.ContainerInspection(
                "cid-bad-2", "running", true, 0, true, Map.of("copilot.managed", "true")));
        when(deploymentAdapter.fetchContainerLogs(anyString(), anyInt())).thenReturn("""
                ERROR Boot failed: Invalid APP_DB_URL configuration
                APP_DB_URL=postgres://root:SuperSecretDbPass99@db:5432/orders
                GITHUB_TOKEN=ghp_1234567890abcdefghijklmnopqrstuvwx
                """);

        MvcResult dep2Res = mockMvc.perform(post("/api/v1/projects/{pid}/deployments", session.projectId())
                        .cookie(session.access(), session.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, session.xsrf().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "environmentId": "%s",
                                  "imageRepository": "localhost:5000/sample-app",
                                  "imageTag": "bad-config-b2",
                                  "imageDigest": "sha256:bbbb2222"
                                }
                                """.formatted(envId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andReturn();
        UUID dep2Id = UUID.fromString(jsonMapper.readTree(dep2Res.getResponse().getContentAsString()).get("id").asText());

        // Verify Investigation + redacted Evidence + ANALYZE_INVESTIGATION Outbox event created atomically
        List<InvestigationEntity> investigations = investigationRepository.findByDeploymentIdOrderByCreatedAtDesc(dep2Id);
        assertThat(investigations).hasSize(1);
        UUID invId = investigations.getFirst().getId();
        assertThat(investigations.getFirst().getErrorFingerprint()).isNotBlank();

        List<InvestigationEvidenceEntity> evidence = evidenceRepository.findByInvestigationIdOrderByEvidenceCodeAsc(invId);
        assertThat(evidence).extracting(InvestigationEvidenceEntity::getEvidenceCode)
                .contains("ev-health-001", "ev-container-001", "ev-prom-001");

        // Zero secrets may persist in PostgreSQL evidence rows!
        for (InvestigationEvidenceEntity ev : evidence) {
            assertThat(ev.getRedactedExcerpt()).doesNotContain("SuperSecretDbPass99");
            assertThat(ev.getRedactedExcerpt()).doesNotContain("ghp_1234567890abcdef");
            assertThat(redactionService.containsUnredactedSecret(ev.getRedactedExcerpt())).isFalse();
        }

        var outboxEvents = outboxEventRepository.findByAggregateIdOrderByCreatedAtAsc(invId);
        assertThat(outboxEvents).hasSize(1);
        assertThat(outboxEvents.getFirst().getEventType()).isEqualTo(OutboxService.EVENT_ANALYZE_INVESTIGATION);
    }

    private record ProjectSession(Cookie access, Cookie xsrf, UUID workspaceId, UUID projectId) {}

    private ProjectSession setupProject() throws Exception {
        String email = "m5-" + UUID.randomUUID().toString().substring(0, 8) + "@copilot.dev";
        MvcResult reg = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","displayName":"M5 SRE","password":"Password123!"}
                                """.formatted(email)))
                .andExpect(status().isCreated())
                .andReturn();
        Cookie access = extractCookie(reg, AuthCookieService.ACCESS_COOKIE_NAME);
        Cookie xsrf = extractCookie(reg, AuthCookieService.CSRF_COOKIE_NAME);

        MvcResult wsRes = mockMvc.perform(post("/api/v1/workspaces")
                        .cookie(access, xsrf)
                        .header(AuthCookieService.CSRF_HEADER_NAME, xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"M5 Workspace","slug":"m5-ws-%s"}
                                """.formatted(UUID.randomUUID().toString().substring(0, 8))))
                .andExpect(status().isCreated())
                .andReturn();
        UUID workspaceId = UUID.fromString(jsonMapper.readTree(wsRes.getResponse().getContentAsString()).get("id").asText());

        MvcResult projRes = mockMvc.perform(post("/api/v1/workspaces/{wid}/projects", workspaceId)
                        .cookie(access, xsrf)
                        .header(AuthCookieService.CSRF_HEADER_NAME, xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Orders Service","slug":"orders"}
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        UUID projectId = UUID.fromString(jsonMapper.readTree(projRes.getResponse().getContentAsString()).get("id").asText());
        return new ProjectSession(access, xsrf, workspaceId, projectId);
    }

    private Cookie extractCookie(MvcResult result, String name) {
        for (String header : result.getResponse().getHeaders("Set-Cookie")) {
            if (header.startsWith(name + "=")) {
                return new Cookie(name, header.split(";")[0].substring((name + "=").length()));
            }
        }
        throw new AssertionError("Missing cookie: " + name);
    }
}
