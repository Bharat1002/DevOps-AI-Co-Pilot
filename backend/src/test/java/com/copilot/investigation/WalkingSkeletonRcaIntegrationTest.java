package com.copilot.investigation;

import com.copilot.auth.AuthCookieService;
import com.copilot.deployment.DeploymentAdapter;
import com.copilot.outbox.OutboxProcessor;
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

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * WALKING-SKELETON GATE (Milestone 6 Exit Criteria):
 * 1. Failed deployment automatically bundles redacted evidence -> Outbox calls FastAPI -> persists COMPLETED RCA with real citations.
 * 2. When ai-service is down (503), control plane degrades cleanly to COMPLETED_FALLBACK without disrupting deployment tracking.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfig.class)
@ActiveProfiles("test")
class WalkingSkeletonRcaIntegrationTest {

    static WireMockServer aiAndHealthMock;

    @BeforeAll
    static void startMock() {
        aiAndHealthMock = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
        aiAndHealthMock.start();
    }

    @AfterAll
    static void stopMock() {
        if (aiAndHealthMock != null) aiAndHealthMock.stop();
    }

    @DynamicPropertySource
    static void configureAiBaseUrl(DynamicPropertyRegistry registry) {
        registry.add("copilot.ai.base-url", () -> "http://localhost:" + aiAndHealthMock.port());
    }

    @MockitoBean
    private DeploymentAdapter deploymentAdapter;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private InvestigationRepository investigationRepository;

    @Autowired
    private OutboxProcessor outboxProcessor;

    @Test
    void failedDeploymentProducesCitedRcaAndDegradesCleanlyWhenAiServiceIsUnavailable() throws Exception {
        aiAndHealthMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(urlEqualTo("/bad-health"))
                .willReturn(aResponse()
                        .withStatus(503)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"status\":\"DOWN\",\"reason\":\"Invalid APP_DB_URL configuration\"}")));

        var session = setupProjectAndEnv();

        when(deploymentAdapter.deploy(any())).thenReturn(new DeploymentAdapter.DeployResult(
                "cid-bad-cfg", "copilot-orders-staging", "http://localhost:" + aiAndHealthMock.port() + "/bad-health"));
        when(deploymentAdapter.inspectContainer("cid-bad-cfg")).thenReturn(new DeploymentAdapter.ContainerInspection(
                "cid-bad-cfg", "running", true, 0, true, Map.of("copilot.managed", "true")));
        when(deploymentAdapter.fetchContainerLogs(anyString(), anyInt())).thenReturn(
                "ERROR Invalid APP_DB_URL configuration: invalid://broken");

        // --- Case 1: AI Service returns valid, cited RCA -> COMPLETED ---
        aiAndHealthMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(
                        urlEqualTo("/internal/v1/investigations/analyze"))
                .withHeader("X-Internal-Service-Token", equalTo("dev-internal-service-token-change-me"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "investigation_id": "any",
                                  "analysis_mode": "LLM",
                                  "provider": "mock",
                                  "model": "mock-rca-v1",
                                  "prompt_version": "v1",
                                  "rca": {
                                    "summary": "Deployment failed due to invalid APP_DB_URL configuration.",
                                    "failure_category": "CONFIGURATION_ERROR",
                                    "severity": "HIGH",
                                    "rollback_recommended": true,
                                    "probable_causes": [
                                      {
                                        "title": "Invalid APP_DB_URL",
                                        "explanation": "Health probe returned 503 reporting invalid APP_DB_URL.",
                                        "confidence": 0.94,
                                        "evidence_ids": ["ev-health-001", "ev-container-001"]
                                      }
                                    ],
                                    "suggested_fixes": [
                                      {
                                        "title": "Roll back and fix APP_DB_URL",
                                        "steps": ["Roll back to previous healthy digest", "Set valid postgres:// URL"],
                                        "patch_hint": "APP_DB_URL=postgres://db:5432/orders"
                                      }
                                    ],
                                    "limitations": ["AI Heuristic Assessment"]
                                  },
                                  "prompt_tokens": 220,
                                  "completion_tokens": 110,
                                  "estimated_cost_usd": 0.0001,
                                  "latency_ms": 42,
                                  "redaction_leaks_caught": 0
                                }
                                """)));

        MvcResult dep1Res = mockMvc.perform(post("/api/v1/projects/{pid}/deployments", session.projectId())
                        .cookie(session.access(), session.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, session.xsrf().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "environmentId": "%s",
                                  "imageRepository": "localhost:5000/sample-app",
                                  "imageTag": "fail-cfg-1",
                                  "imageDigest": "sha256:bad001"
                                }
                                """.formatted(session.envId())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andReturn();
        UUID dep1Id = UUID.fromString(jsonMapper.readTree(dep1Res.getResponse().getContentAsString()).get("id").asText());

        // Dispatch ANALYZE_INVESTIGATION outbox event
        outboxProcessor.pollAndProcessOnce(Instant.now().plusSeconds(1));

        List<InvestigationEntity> invs1 = investigationRepository.findByDeploymentIdOrderByCreatedAtDesc(dep1Id);
        assertThat(invs1).hasSize(1);
        UUID inv1Id = invs1.getFirst().getId();

        mockMvc.perform(get("/api/v1/investigations/{iid}", inv1Id).cookie(session.access()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.failureCategory").value("CONFIGURATION_ERROR"))
                .andExpect(jsonPath("$.rollbackRecommended").value(true))
                .andExpect(jsonPath("$.latestAnalysis.analysisMode").value("LLM"))
                .andExpect(jsonPath("$.evidence.length()").value(2));

        // --- Case 2: AI Service returns 503 outage -> degrades cleanly to COMPLETED_FALLBACK ---
        aiAndHealthMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(
                        urlEqualTo("/internal/v1/investigations/analyze"))
                .willReturn(aResponse().withStatus(503).withBody("Service Unavailable")));

        MvcResult dep2Res = mockMvc.perform(post("/api/v1/projects/{pid}/deployments", session.projectId())
                        .cookie(session.access(), session.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, session.xsrf().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "environmentId": "%s",
                                  "imageRepository": "localhost:5000/sample-app",
                                  "imageTag": "fail-cfg-2",
                                  "imageDigest": "sha256:bad002"
                                }
                                """.formatted(session.envId())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andReturn();
        UUID dep2Id = UUID.fromString(jsonMapper.readTree(dep2Res.getResponse().getContentAsString()).get("id").asText());

        outboxProcessor.pollAndProcessOnce(Instant.now().plusSeconds(1));

        List<InvestigationEntity> invs2 = investigationRepository.findByDeploymentIdOrderByCreatedAtDesc(dep2Id);
        assertThat(invs2).hasSize(1);
        UUID inv2Id = invs2.getFirst().getId();

        mockMvc.perform(get("/api/v1/investigations/{iid}", inv2Id).cookie(session.access()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED_FALLBACK"))
                .andExpect(jsonPath("$.failureCategory").value("CONFIGURATION_ERROR"))
                .andExpect(jsonPath("$.rollbackRecommended").value(true))
                .andExpect(jsonPath("$.latestAnalysis.analysisMode").value("RULE_BASED_FALLBACK"))
                .andExpect(jsonPath("$.similarIncidents14d").value(2));
    }

    private record SessionCtx(Cookie access, Cookie xsrf, UUID projectId, UUID envId) {}

    private SessionCtx setupProjectAndEnv() throws Exception {
        String email = "m6-" + UUID.randomUUID().toString().substring(0, 8) + "@copilot.dev";
        MvcResult reg = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","displayName":"M6 Lead","password":"Password123!"}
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
                                {"name":"M6 Workspace","slug":"m6-ws-%s"}
                                """.formatted(UUID.randomUUID().toString().substring(0, 8))))
                .andExpect(status().isCreated())
                .andReturn();
        UUID workspaceId = UUID.fromString(jsonMapper.readTree(wsRes.getResponse().getContentAsString()).get("id").asText());

        MvcResult projRes = mockMvc.perform(post("/api/v1/workspaces/{wid}/projects", workspaceId)
                        .cookie(access, xsrf)
                        .header(AuthCookieService.CSRF_HEADER_NAME, xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"M6 Orders","slug":"m6-orders"}
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        UUID projectId = UUID.fromString(jsonMapper.readTree(projRes.getResponse().getContentAsString()).get("id").asText());

        MvcResult envRes = mockMvc.perform(post("/api/v1/projects/{pid}/environments", projectId)
                        .cookie(access, xsrf)
                        .header(AuthCookieService.CSRF_HEADER_NAME, xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"STAGING","targetConfig":{"hostPort":3102,"containerPort":3000}}
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        UUID envId = UUID.fromString(jsonMapper.readTree(envRes.getResponse().getContentAsString()).get("id").asText());

        return new SessionCtx(access, xsrf, projectId, envId);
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
