package com.copilot.pipeline;

import com.copilot.auth.AuthCookieService;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfig.class)
@ActiveProfiles("test")
class JenkinsOrchestrationAndReconcilerIntegrationTest {

    static WireMockServer jenkinsMock;

    @BeforeAll
    static void startWireMock() {
        jenkinsMock = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
        jenkinsMock.start();
    }

    @AfterAll
    static void stopWireMock() {
        if (jenkinsMock != null) {
            jenkinsMock.stop();
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private HmacSignatureVerifier hmacVerifier;

    @Autowired
    private OutboxProcessor outboxProcessor;

    @Autowired
    private JenkinsReconciliationWorker reconciliationWorker;

    @Autowired
    private PipelineExecutionRepository executionRepository;

    @Test
    void orchestratesJenkinsTriggerSignedCallbacksImmutabilityGzipLogsAndDroppedWebhookReconciliation() throws Exception {
        String jenkinsWebhookSecret = "jwhsec_m4_secret";
        var ctx = setupWorkspaceAndRepo(jenkinsWebhookSecret);

        // --- FLOW 1: Trigger -> Outbox -> Jenkins Queue -> Signed Callbacks -> Gzipped Logs -> Terminal Immutability ---
        jenkinsMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(
                        urlEqualTo("/job/sample-app-pipeline/buildWithParameters"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withHeader("Location", "http://localhost:" + jenkinsMock.port() + "/queue/item/42/")));

        jenkinsMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(
                        urlPathEqualTo("/job/sample-app-pipeline/7/logText/progressiveText"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("X-Text-Size", "64")
                        .withHeader("X-More-Data", "false")
                        .withBody("[Checkout] OK\n[Test] 3 passed\n[Push] sha256:abcdef123456\n")));

        String triggerIdemKey = "idem-trigger-" + UUID.randomUUID();
        MvcResult triggerRes1 = mockMvc.perform(post("/api/v1/repositories/{rid}/pipelines/trigger", ctx.repoId())
                        .cookie(ctx.access(), ctx.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, ctx.xsrf().getValue())
                        .header("Idempotency-Key", triggerIdemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"branch":"main","commitSha":"1111222233334444555566667777888899990000","commitMessage":"release v1"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("RECEIVED"))
                .andReturn();
        UUID exec1Id = UUID.fromString(jsonMapper.readTree(triggerRes1.getResponse().getContentAsString()).get("id").asText());

        // Idempotent replay returns exact same executionId
        MvcResult triggerResReplay = mockMvc.perform(post("/api/v1/repositories/{rid}/pipelines/trigger", ctx.repoId())
                        .cookie(ctx.access(), ctx.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, ctx.xsrf().getValue())
                        .header("Idempotency-Key", triggerIdemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"branch":"main","commitSha":"1111222233334444555566667777888899990000","commitMessage":"release v1"}
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        assertThat(jsonMapper.readTree(triggerResReplay.getResponse().getContentAsString()).get("id").asText())
                .isEqualTo(exec1Id.toString());

        // Outbox dispatches TRIGGER_JENKINS_BUILD -> QUEUED with jenkinsQueueId=42
        outboxProcessor.pollAndProcessOnce(Instant.now().plusSeconds(1));
        PipelineExecutionEntity afterQueue = executionRepository.findById(exec1Id).orElseThrow();
        assertThat(afterQueue.getStatus()).isEqualTo(PipelineExecutionStatus.QUEUED);
        assertThat(afterQueue.getJenkinsQueueId()).isEqualTo(42L);

        // Stale timestamp (> 300s drift) -> 401 Unauthorized
        String cbRunning = """
                {
                  "executionId": "%s",
                  "buildNumber": 7,
                  "buildUrl": "http://jenkins:8080/job/sample-app-pipeline/7/",
                  "stageName": "Test",
                  "stageOrder": 2,
                  "stageStatus": "SUCCEEDED",
                  "executionStatus": "RUNNING",
                  "durationMs": 1420
                }
                """.formatted(exec1Id);
        byte[] cbRunningBytes = cbRunning.getBytes(StandardCharsets.UTF_8);
        String cbRunningSig = hmacVerifier.computeSignature(jenkinsWebhookSecret, cbRunningBytes);

        mockMvc.perform(post("/api/v1/webhooks/jenkins")
                        .header("X-Copilot-Delivery", "jdel-expired-" + UUID.randomUUID())
                        .header("X-Copilot-Timestamp", String.valueOf(Instant.now().getEpochSecond() - 600))
                        .header("X-Copilot-Signature", cbRunningSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cbRunningBytes))
                .andExpect(status().isUnauthorized());

        // Bad signature -> 401 Unauthorized
        mockMvc.perform(post("/api/v1/webhooks/jenkins")
                        .header("X-Copilot-Delivery", "jdel-badsig-" + UUID.randomUUID())
                        .header("X-Copilot-Timestamp", String.valueOf(Instant.now().getEpochSecond()))
                        .header("X-Copilot-Signature", "sha256=deadbeef")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cbRunningBytes))
                .andExpect(status().isUnauthorized());

        // Valid stage callback -> RUNNING + stage persisted
        String runningDeliveryId = "jdel-run-" + UUID.randomUUID();
        mockMvc.perform(post("/api/v1/webhooks/jenkins")
                        .header("X-Copilot-Delivery", runningDeliveryId)
                        .header("X-Copilot-Timestamp", String.valueOf(Instant.now().getEpochSecond()))
                        .header("X-Copilot-Signature", cbRunningSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cbRunningBytes))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.executionStatus").value("RUNNING"));

        // Duplicate delivery -> 200 DUPLICATE
        mockMvc.perform(post("/api/v1/webhooks/jenkins")
                        .header("X-Copilot-Delivery", runningDeliveryId)
                        .header("X-Copilot-Timestamp", String.valueOf(Instant.now().getEpochSecond()))
                        .header("X-Copilot-Signature", cbRunningSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cbRunningBytes))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DUPLICATE"));

        // Terminal SUCCEEDED callback -> captures gzipped console log
        String cbDone = """
                {
                  "executionId": "%s",
                  "buildNumber": 7,
                  "buildUrl": "http://jenkins:8080/job/sample-app-pipeline/7/",
                  "stageName": "Docker Build & Push",
                  "stageOrder": 3,
                  "stageStatus": "SUCCEEDED",
                  "executionStatus": "SUCCEEDED",
                  "durationMs": 4200
                }
                """.formatted(exec1Id);
        byte[] cbDoneBytes = cbDone.getBytes(StandardCharsets.UTF_8);
        mockMvc.perform(post("/api/v1/webhooks/jenkins")
                        .header("X-Copilot-Delivery", "jdel-done-" + UUID.randomUUID())
                        .header("X-Copilot-Timestamp", String.valueOf(Instant.now().getEpochSecond()))
                        .header("X-Copilot-Signature", hmacVerifier.computeSignature(jenkinsWebhookSecret, cbDoneBytes))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cbDoneBytes))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.executionStatus").value("SUCCEEDED"));

        // Late out-of-order FAILED callback after SUCCEEDED -> IGNORED_TERMINAL (status stays SUCCEEDED!)
        String cbLate = """
                {
                  "executionId": "%s",
                  "buildNumber": 7,
                  "stageName": "LateStage",
                  "stageOrder": 9,
                  "stageStatus": "FAILED",
                  "executionStatus": "FAILED"
                }
                """.formatted(exec1Id);
        byte[] cbLateBytes = cbLate.getBytes(StandardCharsets.UTF_8);
        mockMvc.perform(post("/api/v1/webhooks/jenkins")
                        .header("X-Copilot-Delivery", "jdel-late-" + UUID.randomUUID())
                        .header("X-Copilot-Timestamp", String.valueOf(Instant.now().getEpochSecond()))
                        .header("X-Copilot-Signature", hmacVerifier.computeSignature(jenkinsWebhookSecret, cbLateBytes))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cbLateBytes))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IGNORED_TERMINAL"))
                .andExpect(jsonPath("$.executionStatus").value("SUCCEEDED"));

        // Verify GET /pipeline-executions/{id} returns stages & GET /logs returns decompressed gzip log
        mockMvc.perform(get("/api/v1/pipeline-executions/{eid}", exec1Id)
                        .cookie(ctx.access()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.jenkinsBuildNumber").value(7))
                .andExpect(jsonPath("$.stages.length()").value(2));

        mockMvc.perform(get("/api/v1/pipeline-executions/{eid}/logs", exec1Id)
                        .cookie(ctx.access()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("[Checkout] OK\n[Test] 3 passed\n[Push] sha256:abcdef123456\n"));

        // --- FLOW 2: Rerun + Dropped-Webhook Recovery via 60s Jenkins Reconciliation Worker ---
        jenkinsMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(
                        urlEqualTo("/job/sample-app-pipeline/buildWithParameters"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withHeader("Location", "http://localhost:" + jenkinsMock.port() + "/queue/item/77/")));

        jenkinsMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(
                        urlEqualTo("/queue/item/77/api/json"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"cancelled\":false,\"executable\":{\"number\":9,\"url\":\"http://jenkins:8080/job/sample-app-pipeline/9/\"}}")));

        jenkinsMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(
                        urlEqualTo("/job/sample-app-pipeline/9/api/json"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"building\":false,\"result\":\"SUCCESS\",\"duration\":5100,\"url\":\"http://jenkins:8080/job/sample-app-pipeline/9/\"}")));

        jenkinsMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(
                        urlPathEqualTo("/job/sample-app-pipeline/9/logText/progressiveText"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("X-Text-Size", "42")
                        .withHeader("X-More-Data", "false")
                        .withBody("[Reconciled] Build #9 succeeded cleanly\n")));

        MvcResult rerunRes = mockMvc.perform(post("/api/v1/pipeline-executions/{eid}/rerun", exec1Id)
                        .cookie(ctx.access(), ctx.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, ctx.xsrf().getValue()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.triggerSource").value("RERUN"))
                .andReturn();
        UUID exec2Id = UUID.fromString(jsonMapper.readTree(rerunRes.getResponse().getContentAsString()).get("id").asText());

        // Dispatch outbox -> QUEUED (queueId=77); NO Jenkins callbacks sent!
        outboxProcessor.pollAndProcessOnce(Instant.now().plusSeconds(1));
        assertThat(executionRepository.findById(exec2Id).orElseThrow().getStatus())
                .isEqualTo(PipelineExecutionStatus.QUEUED);

        // Run reconciler -> resolves queueId=77 -> buildNumber=9 -> polls build info -> SUCCEEDED + gzipped log
        int reconciled = reconciliationWorker.reconcileActiveExecutions(Duration.ZERO);
        assertThat(reconciled).isGreaterThanOrEqualTo(1);

        PipelineExecutionEntity recovered = executionRepository.findById(exec2Id).orElseThrow();
        assertThat(recovered.getStatus()).isEqualTo(PipelineExecutionStatus.SUCCEEDED);
        assertThat(recovered.getJenkinsBuildNumber()).isEqualTo(9);
        assertThat(recovered.getLogArtifactPath()).isNotBlank();

        mockMvc.perform(get("/api/v1/pipeline-executions/{eid}/logs", exec2Id)
                        .cookie(ctx.access()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("[Reconciled] Build #9 succeeded cleanly\n"));
    }

    private record SetupContext(Cookie access, Cookie xsrf, UUID workspaceId, UUID projectId, UUID repoId) {}

    private SetupContext setupWorkspaceAndRepo(String jenkinsWebhookSecret) throws Exception {
        String email = "m4-" + UUID.randomUUID().toString().substring(0, 8) + "@copilot.dev";
        MvcResult reg = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","displayName":"M4 DevOps","password":"Password123!"}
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
                                {"name":"M4 Workspace","slug":"m4-ws-%s"}
                                """.formatted(UUID.randomUUID().toString().substring(0, 8))))
                .andExpect(status().isCreated())
                .andReturn();
        UUID workspaceId = UUID.fromString(jsonMapper.readTree(wsRes.getResponse().getContentAsString()).get("id").asText());

        MvcResult projRes = mockMvc.perform(post("/api/v1/workspaces/{wid}/projects", workspaceId)
                        .cookie(access, xsrf)
                        .header(AuthCookieService.CSRF_HEADER_NAME, xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Sample App","slug":"sample-app"}
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        UUID projectId = UUID.fromString(jsonMapper.readTree(projRes.getResponse().getContentAsString()).get("id").asText());

        // GitHub integration
        MvcResult ghRes = mockMvc.perform(post("/api/v1/workspaces/{wid}/integrations", workspaceId)
                        .cookie(access, xsrf)
                        .header(AuthCookieService.CSRF_HEADER_NAME, xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "provider": "GITHUB",
                                  "name": "GitHub M4",
                                  "baseUrl": "https://api.github.com",
                                  "secret": "ghp_m4_token",
                                  "webhookSecret": "gh_wh_m4"
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        UUID ghId = UUID.fromString(jsonMapper.readTree(ghRes.getResponse().getContentAsString()).get("id").asText());

        // Jenkins integration pointing at WireMock
        mockMvc.perform(post("/api/v1/workspaces/{wid}/integrations", workspaceId)
                        .cookie(access, xsrf)
                        .header(AuthCookieService.CSRF_HEADER_NAME, xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "provider": "JENKINS",
                                  "name": "Jenkins WireMock",
                                  "baseUrl": "http://localhost:%d",
                                  "secret": "admin:mock-api-token",
                                  "webhookSecret": "%s"
                                }
                                """.formatted(jenkinsMock.port(), jenkinsWebhookSecret)))
                .andExpect(status().isCreated());

        // Import repo & create mapping
        MvcResult repoRes = mockMvc.perform(post("/api/v1/projects/{pid}/repositories/import", projectId)
                        .cookie(access, xsrf)
                        .header(AuthCookieService.CSRF_HEADER_NAME, xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "integrationId": "%s",
                                  "owner": "Bharat1002",
                                  "name": "sample-app",
                                  "defaultBranch": "main"
                                }
                                """.formatted(ghId)))
                .andExpect(status().isCreated())
                .andReturn();
        UUID repoId = UUID.fromString(jsonMapper.readTree(repoRes.getResponse().getContentAsString()).get("id").asText());

        mockMvc.perform(post("/api/v1/repositories/{rid}/mappings", repoId)
                        .cookie(access, xsrf)
                        .header(AuthCookieService.CSRF_HEADER_NAME, xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "branchPattern": "main",
                                  "jenkinsJobName": "sample-app-pipeline",
                                  "enabled": true
                                }
                                """))
                .andExpect(status().isCreated());

        return new SetupContext(access, xsrf, workspaceId, projectId, repoId);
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
