package com.copilot.workspace;

import com.copilot.auth.AuthCookieService;
import com.copilot.common.error.ApiException;
import com.copilot.common.idempotency.IdempotencyService;
import com.copilot.support.PostgresTestcontainersConfig;
import jakarta.servlet.http.Cookie;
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

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfig.class)
@ActiveProfiles("test")
class WorkspaceRbacAndAuditIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private IdempotencyService idempotencyService;

    private record UserSession(UUID userId, String email, Cookie access, Cookie xsrf) {}

    @Test
    void enforcesRoleMatrixCrossWorkspaceIsolationAuditTrailAndIdempotency() throws Exception {
        UserSession admin = registerUser("admin");
        UserSession devops = registerUser("devops");
        UserSession developer = registerUser("dev");
        UserSession viewer = registerUser("viewer");
        UserSession outsider = registerUser("outsider");

        // Admin creates Workspace 1
        String wsSlug = "ws-" + UUID.randomUUID().toString().substring(0, 8);
        MvcResult wsRes = mockMvc.perform(post("/api/v1/workspaces")
                        .cookie(admin.access(), admin.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, admin.xsrf().getValue())
                        .header("X-Correlation-Id", "corr-ws-create")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Platform Eng","slug":"%s"}
                                """.formatted(wsSlug)))
                .andExpect(status().isCreated())
                .andReturn();
        UUID workspaceId = UUID.fromString(jsonMapper.readTree(wsRes.getResponse().getContentAsString()).get("id").asText());

        // Admin adds DEVOPS_ENGINEER, DEVELOPER, VIEWER
        addMember(admin, workspaceId, devops.email(), "DEVOPS_ENGINEER");
        addMember(admin, workspaceId, developer.email(), "DEVELOPER");
        addMember(admin, workspaceId, viewer.email(), "VIEWER");

        // RBAC Matrix: Only ADMIN can add/update members
        mockMvc.perform(patch("/api/v1/workspaces/{wid}/members/{uid}", workspaceId, viewer.userId())
                        .cookie(devops.access(), devops.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, devops.xsrf().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"role":"ADMIN"}
                                """))
                .andExpect(status().isForbidden());

        // RBAC Matrix: DEVOPS_ENGINEER can create project, DEVELOPER & VIEWER cannot
        mockMvc.perform(post("/api/v1/workspaces/{wid}/projects", workspaceId)
                        .cookie(developer.access(), developer.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, developer.xsrf().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Blocked Proj","slug":"blocked-proj"}
                                """))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/workspaces/{wid}/projects", workspaceId)
                        .cookie(devops.access(), devops.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, devops.xsrf().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Orders API","slug":"orders-api","description":"Core demo service"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.slug").value("orders-api"));

        // RBAC Matrix: VIEWER can list projects, cannot read audit events
        mockMvc.perform(get("/api/v1/workspaces/{wid}/projects", workspaceId)
                        .cookie(viewer.access()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].slug").value("orders-api"));

        mockMvc.perform(get("/api/v1/workspaces/{wid}/audit-events", workspaceId)
                        .cookie(viewer.access()))
                .andExpect(status().isForbidden());

        // Cross-workspace isolation: outsider gets 403 on workspace projects & members
        mockMvc.perform(get("/api/v1/workspaces/{wid}/projects", workspaceId)
                        .cookie(outsider.access()))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/workspaces/{wid}/members", workspaceId)
                        .cookie(outsider.access()))
                .andExpect(status().isForbidden());

        // Audit trail: ADMIN / DEVOPS_ENGINEER can read immutable events including correlationId
        MvcResult auditRes = mockMvc.perform(get("/api/v1/workspaces/{wid}/audit-events", workspaceId)
                        .cookie(admin.access()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(5))
                .andReturn();
        JsonNode auditJson = jsonMapper.readTree(auditRes.getResponse().getContentAsString());
        boolean foundWsCreatedWithCorr = false;
        for (JsonNode item : auditJson.get("items")) {
            if ("WORKSPACE_CREATED".equals(item.get("action").asText())
                    && "corr-ws-create".equals(item.get("correlationId").asText())) {
                foundWsCreatedWithCorr = true;
            }
        }
        assertThat(foundWsCreatedWithCorr).isTrue();

        // IdempotencyService: replay returns cached response; mismatched payload -> 409 Conflict
        AtomicInteger executions = new AtomicInteger(0);
        String idemKey = "idem-" + UUID.randomUUID();
        var first = idempotencyService.execute(
                workspaceId,
                admin.userId(),
                idemKey,
                "POST /api/v1/test",
                Map.of("branch", "main"),
                201,
                Map.class,
                () -> {
                    executions.incrementAndGet();
                    return Map.of("executionId", "exec-1");
                }
        );
        var replay = idempotencyService.execute(
                workspaceId,
                admin.userId(),
                idemKey,
                "POST /api/v1/test",
                Map.of("branch", "main"),
                201,
                Map.class,
                () -> {
                    executions.incrementAndGet();
                    return Map.of("executionId", "exec-2");
                }
        );

        assertThat(executions.get()).isEqualTo(1);
        assertThat(first.replayed()).isFalse();
        assertThat(replay.replayed()).isTrue();
        assertThat(replay.body().get("executionId")).isEqualTo("exec-1");

        assertThatThrownBy(() -> idempotencyService.execute(
                workspaceId,
                admin.userId(),
                idemKey,
                "POST /api/v1/test",
                Map.of("branch", "develop"),
                201,
                Map.class,
                () -> Map.of("executionId", "exec-3")
        )).isInstanceOf(ApiException.class);
    }

    private void addMember(UserSession admin, UUID workspaceId, String email, String role) throws Exception {
        mockMvc.perform(post("/api/v1/workspaces/{wid}/members", workspaceId)
                        .cookie(admin.access(), admin.xsrf())
                        .header(AuthCookieService.CSRF_HEADER_NAME, admin.xsrf().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","role":"%s"}
                                """.formatted(email, role)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value(role));
    }

    private UserSession registerUser(String prefix) throws Exception {
        String email = prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@copilot.dev";
        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","displayName":"User %s","password":"Password123!"}
                                """.formatted(email, prefix)))
                .andExpect(status().isCreated())
                .andReturn();
        UUID userId = UUID.fromString(jsonMapper.readTree(result.getResponse().getContentAsString()).get("id").asText());
        return new UserSession(
                userId,
                email,
                extractCookie(result, AuthCookieService.ACCESS_COOKIE_NAME),
                extractCookie(result, AuthCookieService.CSRF_COOKIE_NAME)
        );
    }

    private Cookie extractCookie(MvcResult result, String name) {
        for (String header : result.getResponse().getHeaders("Set-Cookie")) {
            if (header.startsWith(name + "=")) {
                String value = header.split(";")[0].substring((name + "=").length());
                return new Cookie(name, value);
            }
        }
        throw new AssertionError("Missing cookie: " + name);
    }
}
