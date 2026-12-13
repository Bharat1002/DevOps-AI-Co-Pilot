package com.copilot.investigation;

import com.copilot.auth.AuthCookieService;
import com.copilot.deployment.DeploymentAdapter;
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

import java.util.Map;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfig.class)
@ActiveProfiles("test")
class AssistantAndDeploymentReportIntegrationTest {

    static WireMockServer aiMock;

    @BeforeAll
    static void startMock() {
        aiMock = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
        aiMock.start();
    }

    @AfterAll
    static void stopMock() {
        if (aiMock != null) aiMock.stop();
    }

    @DynamicPropertySource
    static void configureAi(DynamicPropertyRegistry registry) {
        registry.add("copilot.ai.base-url", () -> "http://localhost:" + aiMock.port());
    }

    @MockitoBean
    private DeploymentAdapter deploymentAdapter;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper jsonMapper;

    @Test
    void enforcesWorkspaceIsolationInNlAssistantAndGeneratesDeploymentReports() throws Exception {
        aiMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(urlEqualTo("/fail"))
                .willReturn(aResponse().withStatus(503).withBody("{\"status\":\"DOWN\"}")));

        var ws1 = createWorkspaceWithFailedDeploy("ws1-tag-alpha");
        var ws2 = createWorkspaceWithFailedDeploy("ws2-secret-beta");

        aiMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlEqualTo("/internal/v1/assistant/plan"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "tool_calls": [
                                    {"tool_name": "list_deployments", "arguments": {"environment": "STAGING", "status": "FAILED"}}
                                  ],
                                  "rationale": "Lookup failed staging deployments"
                                }
                                """)));

        // Verify Spring Boot sends ONLY ws1-tag-alpha and NEVER ws2-secret-beta to /synthesize
        aiMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlEqualTo("/internal/v1/assistant/synthesize"))
                .withRequestBody(containing("ws1-tag-alpha"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "answer_markdown": "Staging deployment **ws1-tag-alpha** failed health verification.",
                                  "cited_resources": [
                                    {"resource_type": "DEPLOYMENT", "resource_id": "%s", "label": "STAGING ws1-tag-alpha (FAILED)"}
                                  ],
                                  "prompt_tokens": 90,
                                  "completion_tokens": 40,
                                  "latency_ms": 18
                                }
                                """.formatted(ws1.deploymentId()))));

        aiMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(urlEqualTo("/internal/v1/risk/score"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "stage": "STAGE_A_HEURISTIC",
                                  "risk_score": 68,
                                  "risk_level": "HIGH",
                                  "factors": [
                                    {"name": "Recent Branch Failure Streak", "points": 30, "explanation": "Recent failure observed"}
                                  ],
                                  "recommendation": "Verify staging health checks."
                                }
                                """)));

        // 1. User 1 queries their own workspace -> grounded answer with clickable citation
        MvcResult askRes = mockMvc.perform(post("/api/v1/workspaces/{wid}/assistant/query", ws1.workspaceId())
                        .cookie(ws1.access(), ws1.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, ws1.xsrf().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"question": "Which deployments failed in staging this week?"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answerMarkdown").value("Staging deployment **ws1-tag-alpha** failed health verification."))
                .andExpect(jsonPath("$.citedResources[0].resourceId").value(ws1.deploymentId().toString()))
                .andReturn();
        assertThat(askRes.getResponse().getContentAsString()).doesNotContain("ws2-secret-beta");

        // 2. User 1 cannot query Workspace 2's assistant -> 403 Forbidden
        mockMvc.perform(post("/api/v1/workspaces/{wid}/assistant/query", ws2.workspaceId())
                        .cookie(ws1.access(), ws1.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, ws1.xsrf().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"question": "Show me all deployments"}
                                """))
                .andExpect(status().isForbidden());

        // 3. History endpoint persists the query
        mockMvc.perform(get("/api/v1/workspaces/{wid}/assistant/history", ws1.workspaceId())
                        .cookie(ws1.access()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));

        // 4. Deployment Report JSON + Markdown + Stage A Risk Score
        mockMvc.perform(get("/api/v1/deployments/{did}/report", ws1.deploymentId())
                        .cookie(ws1.access()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imageTag").value("ws1-tag-alpha"))
                .andExpect(jsonPath("$.riskAssessment.risk_score").value(68))
                .andExpect(jsonPath("$.riskAssessment.risk_level").value("HIGH"));

        MvcResult mdRes = mockMvc.perform(get("/api/v1/deployments/{did}/report?format=markdown", ws1.deploymentId())
                        .cookie(ws1.access()))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/markdown"))
                .andReturn();
        assertThat(mdRes.getResponse().getContentAsString())
                .contains("# Deployment Report — STAGING")
                .contains("ws1-tag-alpha")
                .contains("68/100");
    }

    private record WorkspaceDeployCtx(Cookie access, Cookie xsrf, UUID workspaceId, UUID deploymentId) {}

    private WorkspaceDeployCtx createWorkspaceWithFailedDeploy(String tag) throws Exception {
        String email = "m8-" + UUID.randomUUID().toString().substring(0, 8) + "@copilot.dev";
        MvcResult reg = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","displayName":"M8 User","password":"Password123!"}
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
                                {"name":"WS %s","slug":"m8-ws-%s"}
                                """.formatted(tag, UUID.randomUUID().toString().substring(0, 8))))
                .andExpect(status().isCreated())
                .andReturn();
        UUID workspaceId = UUID.fromString(jsonMapper.readTree(wsRes.getResponse().getContentAsString()).get("id").asText());

        MvcResult projRes = mockMvc.perform(post("/api/v1/workspaces/{wid}/projects", workspaceId)
                        .cookie(access, xsrf)
                        .header(AuthCookieService.CSRF_HEADER_NAME, xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"App","slug":"app"}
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

        when(deploymentAdapter.deploy(any())).thenReturn(new DeploymentAdapter.DeployResult(
                "cid-" + tag, "copilot-app-staging", "http://localhost:" + aiMock.port() + "/fail"));
        when(deploymentAdapter.inspectContainer("cid-" + tag)).thenReturn(new DeploymentAdapter.ContainerInspection(
                "cid-" + tag, "running", true, 0, true, Map.of("copilot.managed", "true")));
        when(deploymentAdapter.fetchContainerLogs(anyString(), anyInt())).thenReturn("ERROR Invalid APP_DB_URL");

        MvcResult depRes = mockMvc.perform(post("/api/v1/projects/{pid}/deployments", projectId)
                        .cookie(access, xsrf)
                        .header(AuthCookieService.CSRF_HEADER_NAME, xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"environmentId":"%s","imageRepository":"localhost:5000/sample-app","imageTag":"%s","imageDigest":"sha256:%s"}
                                """.formatted(envId, tag, tag)))
                .andExpect(status().isCreated())
                .andReturn();
        UUID depId = UUID.fromString(jsonMapper.readTree(depRes.getResponse().getContentAsString()).get("id").asText());

        return new WorkspaceDeployCtx(access, xsrf, workspaceId, depId);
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
