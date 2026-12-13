package com.copilot.pipeline;

import com.copilot.auth.AuthCookieService;
import com.copilot.outbox.OutboxEventEntity;
import com.copilot.outbox.OutboxEventHandler;
import com.copilot.outbox.OutboxEventRepository;
import com.copilot.outbox.OutboxProcessor;
import com.copilot.outbox.OutboxService;
import com.copilot.outbox.OutboxStatus;
import com.copilot.support.PostgresTestcontainersConfig;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import({PostgresTestcontainersConfig.class, GitHubWebhookAndOutboxIntegrationTest.OutboxTestHandlersConfig.class})
@ActiveProfiles("test")
class GitHubWebhookAndOutboxIntegrationTest {

    static final String EVENT_FLAKY = "TEST_FLAKY_EVENT";
    static final String EVENT_POISON = "TEST_POISON_EVENT";
    static final AtomicInteger FLAKY_ATTEMPTS = new AtomicInteger(0);

    static WireMockServer wireMock;

    @TestConfiguration
    static class OutboxTestHandlersConfig {
        @Bean
        OutboxEventHandler flakyHandler() {
            return new OutboxEventHandler() {
                @Override
                public String eventType() {
                    return EVENT_FLAKY;
                }

                @Override
                public void handle(OutboxEventEntity event) {
                    int attempt = FLAKY_ATTEMPTS.incrementAndGet();
                    if (attempt < 2) {
                        throw new RuntimeException("Transient downstream 503 error");
                    }
                }
            };
        }

        @Bean
        OutboxEventHandler poisonHandler() {
            return new OutboxEventHandler() {
                @Override
                public String eventType() {
                    return EVENT_POISON;
                }

                @Override
                public void handle(OutboxEventEntity event) {
                    throw new RuntimeException("Permanent downstream failure");
                }
            };
        }
    }

    @BeforeAll
    static void startWireMock() {
        wireMock = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
        wireMock.start();
    }

    @AfterAll
    static void stopWireMock() {
        if (wireMock != null) {
            wireMock.stop();
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private HmacSignatureVerifier hmacVerifier;

    @Autowired
    private PipelineExecutionRepository executionRepository;

    @Autowired
    private OutboxService outboxService;

    @Autowired
    private OutboxEventRepository outboxRepository;

    @Autowired
    private OutboxProcessor outboxProcessor;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void verifiesSignedGitHubWebhooksIdempotencyOversizeGuardAndIntegrationTest() throws Exception {
        wireMock.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(urlEqualTo("/user"))
                .withHeader("Authorization", equalTo("Bearer ghp_valid_wiremock_token"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":42,\"login\":\"bharat-ci\",\"name\":\"Bharat\"}")));

        var session = registerAndCreateWorkspace();
        UUID workspaceId = session.workspaceId();
        UUID projectId = session.projectId();

        // 1. Create GitHub integration pointing at WireMock
        String webhookSecret = "whsec_m3_super_secret";
        MvcResult intRes = mockMvc.perform(post("/api/v1/workspaces/{wid}/integrations", workspaceId)
                        .cookie(session.access(), session.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, session.xsrf().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "provider": "GITHUB",
                                  "name": "GitHub WireMock",
                                  "baseUrl": "http://localhost:%d",
                                  "secret": "ghp_valid_wiremock_token",
                                  "webhookSecret": "%s"
                                }
                                """.formatted(wireMock.port(), webhookSecret)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.hasSecret").value(true))
                .andExpect(jsonPath("$.hasWebhookSecret").value(true))
                .andReturn();
        String intBody = intRes.getResponse().getContentAsString();
        assertThat(intBody).doesNotContain("ghp_valid_wiremock_token");
        assertThat(intBody).doesNotContain(webhookSecret);
        UUID integrationId = UUID.fromString(jsonMapper.readTree(intBody).get("id").asText());

        // 2. Test GitHub integration connectivity via declarative @HttpExchange client
        mockMvc.perform(post("/api/v1/workspaces/{wid}/integrations/{iid}/test", workspaceId, integrationId)
                        .cookie(session.access(), session.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, session.xsrf().getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reachable").value(true))
                .andExpect(jsonPath("$.message").value("Connected as bharat-ci"));

        // 3. Import repo & create branch mapping
        String repoName = "sample-app-" + UUID.randomUUID().toString().substring(0, 6);
        MvcResult repoRes = mockMvc.perform(post("/api/v1/projects/{pid}/repositories/import", projectId)
                        .cookie(session.access(), session.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, session.xsrf().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "integrationId": "%s",
                                  "owner": "Bharat1002",
                                  "name": "%s",
                                  "defaultBranch": "main"
                                }
                                """.formatted(integrationId, repoName)))
                .andExpect(status().isCreated())
                .andReturn();
        UUID repoId = UUID.fromString(jsonMapper.readTree(repoRes.getResponse().getContentAsString()).get("id").asText());

        mockMvc.perform(post("/api/v1/repositories/{rid}/mappings", repoId)
                        .cookie(session.access(), session.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, session.xsrf().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "branchPattern": "main",
                                  "jenkinsJobName": "sample-app-pipeline",
                                  "enabled": true
                                }
                                """))
                .andExpect(status().isCreated());

        // 4. Oversized payload (> 1 MB) -> 413 Content Too Large
        byte[] oversized = new byte[GitHubWebhookService.MAX_PAYLOAD_BYTES + 10];
        mockMvc.perform(post("/api/v1/webhooks/github")
                        .header("X-GitHub-Event", "push")
                        .header("X-GitHub-Delivery", "del-oversized-" + UUID.randomUUID())
                        .header("X-Hub-Signature-256", "sha256=deadbeef")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(oversized))
                .andExpect(status().isContentTooLarge());

        String pushPayload = """
                {
                  "ref": "refs/heads/main",
                  "after": "a1b2c3d4e5f60718293a4b5c6d7e8f9012345678",
                  "repository": { "full_name": "Bharat1002/%s" },
                  "head_commit": { "id": "a1b2c3d4e5f60718293a4b5c6d7e8f9012345678", "message": "feat: add health probe" }
                }
                """.formatted(repoName);
        byte[] payloadBytes = pushPayload.getBytes(StandardCharsets.UTF_8);

        // 5. Invalid HMAC signature -> 401 Unauthorized
        mockMvc.perform(post("/api/v1/webhooks/github")
                        .header("X-GitHub-Event", "push")
                        .header("X-GitHub-Delivery", "del-bad-sig-" + UUID.randomUUID())
                        .header("X-Hub-Signature-256", "sha256=0000000000000000000000000000000000000000000000000000000000000000")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payloadBytes))
                .andExpect(status().isUnauthorized());

        // 6. Valid signed webhook -> 200 ACCEPTED + 1 execution + 1 outbox event
        String validSig = hmacVerifier.computeSignature(webhookSecret, payloadBytes);
        String deliveryId = "del-valid-" + UUID.randomUUID();
        MvcResult acceptRes = mockMvc.perform(post("/api/v1/webhooks/github")
                        .header("X-GitHub-Event", "push")
                        .header("X-GitHub-Delivery", deliveryId)
                        .header("X-Hub-Signature-256", validSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payloadBytes))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.executionIds.length()").value(1))
                .andReturn();

        JsonNode acceptJson = jsonMapper.readTree(acceptRes.getResponse().getContentAsString());
        UUID executionId = UUID.fromString(acceptJson.get("executionIds").get(0).asText());

        // 7. Duplicate delivery ID -> 200 DUPLICATE, still exactly 1 execution row
        mockMvc.perform(post("/api/v1/webhooks/github")
                        .header("X-GitHub-Event", "push")
                        .header("X-GitHub-Delivery", deliveryId)
                        .header("X-Hub-Signature-256", validSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payloadBytes))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DUPLICATE"))
                .andExpect(jsonPath("$.executionIds.length()").value(0));

        List<PipelineExecutionEntity> executions = executionRepository.findByRepositoryIdOrderByCreatedAtDesc(repoId);
        assertThat(executions).hasSize(1);
        assertThat(executions.getFirst().getStatus()).isEqualTo(PipelineExecutionStatus.RECEIVED);

        List<OutboxEventEntity> outboxEvents = outboxRepository.findByAggregateIdOrderByCreatedAtAsc(executionId);
        assertThat(outboxEvents).hasSize(1);
        assertThat(outboxEvents.getFirst().getEventType()).isEqualTo(OutboxService.EVENT_TRIGGER_JENKINS_BUILD);
        assertThat(outboxEvents.getFirst().getStatus()).isEqualTo(OutboxStatus.PENDING);
    }

    @Test
    void outboxRetriesTransientFailuresDeadLettersPoisonEventsAndSweepsStaleLocks() {
        FLAKY_ATTEMPTS.set(0);

        // 1. Transient failure -> RETRY_SCHEDULED -> succeeds on retry -> PUBLISHED
        OutboxEventEntity flaky = outboxService.enqueue("TEST", UUID.randomUUID(), EVENT_FLAKY, Map.of("k", "v"));
        outboxProcessor.pollAndProcessOnce(Instant.now().plusSeconds(1));

        OutboxEventEntity afterFirstTry = outboxRepository.findById(flaky.getId()).orElseThrow();
        assertThat(afterFirstTry.getStatus()).isEqualTo(OutboxStatus.RETRY_SCHEDULED);
        assertThat(afterFirstTry.getRetryCount()).isEqualTo(1);

        // Fast-forward clock past backoff window -> succeeds
        outboxProcessor.pollAndProcessOnce(Instant.now().plusSeconds(60));
        OutboxEventEntity afterRetry = outboxRepository.findById(flaky.getId()).orElseThrow();
        assertThat(afterRetry.getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        assertThat(afterRetry.getProcessedAt()).isNotNull();

        // 2. Poisoned event -> DEAD_LETTER after 5 attempts
        OutboxEventEntity poison = outboxService.enqueue("TEST", UUID.randomUUID(), EVENT_POISON, Map.of("k", "poison"));
        Instant virtualClock = Instant.now().plusSeconds(1);
        for (int attempt = 1; attempt <= 5; attempt++) {
            outboxProcessor.pollAndProcessOnce(virtualClock);
            virtualClock = virtualClock.plusSeconds(600);
        }
        OutboxEventEntity deadLetter = outboxRepository.findById(poison.getId()).orElseThrow();
        assertThat(deadLetter.getStatus()).isEqualTo(OutboxStatus.DEAD_LETTER);
        assertThat(deadLetter.getRetryCount()).isEqualTo(5);

        // 3. Stale PROCESSING lock (> 2 min old) -> reclaimed by sweeper to RETRY_SCHEDULED
        OutboxEventEntity stuck = outboxService.enqueue("TEST", UUID.randomUUID(), EVENT_FLAKY, Map.of("k", "stuck"));
        jdbcTemplate.update(
                """
                UPDATE outbox_events
                SET status = 'PROCESSING',
                    locked_by = 'crashed-worker',
                    locked_at = now() - interval '5 minutes'
                WHERE id = ?
                """,
                stuck.getId()
        );
        int swept = outboxProcessor.sweepStaleLocks();
        assertThat(swept).isGreaterThanOrEqualTo(1);

        OutboxEventEntity reclaimed = outboxRepository.findById(stuck.getId()).orElseThrow();
        assertThat(reclaimed.getStatus()).isEqualTo(OutboxStatus.RETRY_SCHEDULED);
        assertThat(reclaimed.getLockedBy()).isNull();
    }

    private record WorkspaceSession(Cookie access, Cookie xsrf, UUID workspaceId, UUID projectId) {}

    private WorkspaceSession registerAndCreateWorkspace() throws Exception {
        String email = "m3-" + UUID.randomUUID().toString().substring(0, 8) + "@copilot.dev";
        MvcResult reg = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","displayName":"M3 Admin","password":"Password123!"}
                                """.formatted(email)))
                .andExpect(status().isCreated())
                .andReturn();
        Cookie access = extractCookie(reg, AuthCookieService.ACCESS_COOKIE_NAME);
        Cookie xsrf = extractCookie(reg, AuthCookieService.CSRF_COOKIE_NAME);

        String wsSlug = "m3-ws-" + UUID.randomUUID().toString().substring(0, 8);
        MvcResult wsRes = mockMvc.perform(post("/api/v1/workspaces")
                        .cookie(access, xsrf)
                        .header(AuthCookieService.CSRF_HEADER_NAME, xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"M3 Workspace","slug":"%s"}
                                """.formatted(wsSlug)))
                .andExpect(status().isCreated())
                .andReturn();
        UUID workspaceId = UUID.fromString(jsonMapper.readTree(wsRes.getResponse().getContentAsString()).get("id").asText());

        MvcResult projRes = mockMvc.perform(post("/api/v1/workspaces/{wid}/projects", workspaceId)
                        .cookie(access, xsrf)
                        .header(AuthCookieService.CSRF_HEADER_NAME, xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Sample Project","slug":"sample-proj"}
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        UUID projectId = UUID.fromString(jsonMapper.readTree(projRes.getResponse().getContentAsString()).get("id").asText());

        return new WorkspaceSession(access, xsrf, workspaceId, projectId);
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
