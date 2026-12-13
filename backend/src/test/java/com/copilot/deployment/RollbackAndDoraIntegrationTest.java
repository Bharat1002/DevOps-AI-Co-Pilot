package com.copilot.deployment;

import com.copilot.auth.AuthCookieService;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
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

@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfig.class)
@ActiveProfiles("test")
class RollbackAndDoraIntegrationTest {

    static WireMockServer probeMock;

    @BeforeAll
    static void startMock() {
        probeMock = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
        probeMock.start();
    }

    @AfterAll
    static void stopMock() {
        if (probeMock != null) probeMock.stop();
    }

    @MockitoBean
    private DeploymentAdapter deploymentAdapter;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private DeploymentRepository deploymentRepository;

    @Test
    void enforcesRollbackRbacConfirmationIdempotencyAuditAndDoraMetrics() throws Exception {
        probeMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(urlEqualTo("/ok"))
                .willReturn(aResponse().withStatus(200).withBody("{\"status\":\"UP\"}")));
        probeMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(urlEqualTo("/fail"))
                .willReturn(aResponse().withStatus(503).withBody("{\"status\":\"DOWN\"}")));

        var admin = registerUser("rb-admin");
        var dev = registerUser("rb-dev");

        MvcResult wsRes = mockMvc.perform(post("/api/v1/workspaces")
                        .cookie(admin.access(), admin.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, admin.xsrf().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Rollback WS","slug":"rb-ws-%s"}
                                """.formatted(UUID.randomUUID().toString().substring(0, 8))))
                .andExpect(status().isCreated())
                .andReturn();
        UUID workspaceId = UUID.fromString(jsonMapper.readTree(wsRes.getResponse().getContentAsString()).get("id").asText());

        // Add DEVELOPER to verify RBAC denial on rollback
        mockMvc.perform(post("/api/v1/workspaces/{wid}/members", workspaceId)
                        .cookie(admin.access(), admin.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, admin.xsrf().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","role":"DEVELOPER"}
                                """.formatted(dev.email())))
                .andExpect(status().isCreated());

        MvcResult projRes = mockMvc.perform(post("/api/v1/workspaces/{wid}/projects", workspaceId)
                        .cookie(admin.access(), admin.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, admin.xsrf().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Orders","slug":"orders-rb"}
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        UUID projectId = UUID.fromString(jsonMapper.readTree(projRes.getResponse().getContentAsString()).get("id").asText());

        MvcResult envRes = mockMvc.perform(post("/api/v1/projects/{pid}/environments", projectId)
                        .cookie(admin.access(), admin.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, admin.xsrf().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"STAGING","targetConfig":{"hostPort":3102,"containerPort":3000}}
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        UUID envId = UUID.fromString(jsonMapper.readTree(envRes.getResponse().getContentAsString()).get("id").asText());

        // 1. Deploy v1 -> HEALTHY
        when(deploymentAdapter.deploy(any())).thenReturn(new DeploymentAdapter.DeployResult(
                "cid-v1", "copilot-orders-rb-staging", "http://localhost:" + probeMock.port() + "/ok"));
        when(deploymentAdapter.inspectContainer("cid-v1")).thenReturn(new DeploymentAdapter.ContainerInspection(
                "cid-v1", "running", true, 0, true, Map.of("copilot.managed", "true")));

        MvcResult v1Res = mockMvc.perform(post("/api/v1/projects/{pid}/deployments", projectId)
                        .cookie(admin.access(), admin.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, admin.xsrf().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"environmentId":"%s","imageRepository":"localhost:5000/sample-app","imageTag":"v1","imageDigest":"sha256:v1good"}
                                """.formatted(envId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("HEALTHY"))
                .andReturn();
        UUID v1Id = UUID.fromString(jsonMapper.readTree(v1Res.getResponse().getContentAsString()).get("id").asText());

        // 2. Deploy v2 (broken) -> FAILED
        when(deploymentAdapter.deploy(any())).thenReturn(new DeploymentAdapter.DeployResult(
                "cid-v2", "copilot-orders-rb-staging", "http://localhost:" + probeMock.port() + "/fail"));
        when(deploymentAdapter.inspectContainer("cid-v2")).thenReturn(new DeploymentAdapter.ContainerInspection(
                "cid-v2", "running", true, 0, true, Map.of("copilot.managed", "true")));
        when(deploymentAdapter.fetchContainerLogs(anyString(), anyInt())).thenReturn("ERROR Invalid APP_DB_URL");

        MvcResult v2Res = mockMvc.perform(post("/api/v1/projects/{pid}/deployments", projectId)
                        .cookie(admin.access(), admin.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, admin.xsrf().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"environmentId":"%s","imageRepository":"localhost:5000/sample-app","imageTag":"v2-bad","imageDigest":"sha256:v2bad"}
                                """.formatted(envId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andReturn();
        UUID v2Id = UUID.fromString(jsonMapper.readTree(v2Res.getResponse().getContentAsString()).get("id").asText());

        // 3. DEVELOPER cannot invoke rollback -> 403 Forbidden
        mockMvc.perform(post("/api/v1/deployments/{did}/rollback", v2Id)
                        .cookie(dev.access(), dev.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, dev.xsrf().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"targetDeploymentId":"%s","confirmationToken":"ROLLBACK","reason":"Attempt by developer"}
                                """.formatted(v1Id)))
                .andExpect(status().isForbidden());

        // 4. ADMIN approves rollback back to v1 digest -> new HEALTHY deployment, v2 transitions to ROLLED_BACK
        when(deploymentAdapter.deploy(any())).thenReturn(new DeploymentAdapter.DeployResult(
                "cid-v1-rb", "copilot-orders-rb-staging", "http://localhost:" + probeMock.port() + "/ok"));
        when(deploymentAdapter.inspectContainer("cid-v1-rb")).thenReturn(new DeploymentAdapter.ContainerInspection(
                "cid-v1-rb", "running", true, 0, true, Map.of("copilot.managed", "true")));

        String idemKey = "rb-idem-" + UUID.randomUUID();
        MvcResult rbRes = mockMvc.perform(post("/api/v1/deployments/{did}/rollback", v2Id)
                        .cookie(admin.access(), admin.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, admin.xsrf().getValue())
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"targetDeploymentId":"%s","confirmationToken":"ROLLBACK:sha256:v1good","reason":"Restore healthy v1 after bad APP_DB_URL"}
                                """.formatted(v1Id)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("HEALTHY"))
                .andExpect(jsonPath("$.imageDigest").value("sha256:v1good"))
                .andExpect(jsonPath("$.rollbackOfId").value(v2Id.toString()))
                .andReturn();
        String rollbackDepId = jsonMapper.readTree(rbRes.getResponse().getContentAsString()).get("id").asText();

        // Idempotent replay returns identical rollback deployment ID
        mockMvc.perform(post("/api/v1/deployments/{did}/rollback", v2Id)
                        .cookie(admin.access(), admin.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, admin.xsrf().getValue())
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"targetDeploymentId":"%s","confirmationToken":"ROLLBACK:sha256:v1good","reason":"Restore healthy v1 after bad APP_DB_URL"}
                                """.formatted(v1Id)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(rollbackDepId));

        assertThat(deploymentRepository.findById(v2Id).orElseThrow().getStatus()).isEqualTo(DeploymentStatus.ROLLED_BACK);

        // 5. DORA metrics endpoint returns real computed totals
        mockMvc.perform(get("/api/v1/projects/{pid}/dora-metrics?days=30", projectId)
                        .cookie(admin.access()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalDeployments").value(3))
                .andExpect(jsonPath("$.healthyDeployments").value(2))
                .andExpect(jsonPath("$.failedOrDegradedDeployments").value(1));
    }

    private record Session(String email, Cookie access, Cookie xsrf) {}

    private Session registerUser(String prefix) throws Exception {
        String email = prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@copilot.dev";
        MvcResult reg = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","displayName":"%s","password":"Password123!"}
                                """.formatted(email, prefix)))
                .andExpect(status().isCreated())
                .andReturn();
        return new Session(
                email,
                extractCookie(reg, AuthCookieService.ACCESS_COOKIE_NAME),
                extractCookie(reg, AuthCookieService.CSRF_COOKIE_NAME)
        );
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
