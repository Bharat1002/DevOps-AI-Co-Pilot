package com.copilot.auth;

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

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfig.class)
@ActiveProfiles("test")
class AuthAndRefreshRotationIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void registerLoginRefreshRotationReuseRevocationAndCsrfWorkEndToEnd() throws Exception {
        String email = "auth-" + UUID.randomUUID() + "@copilot.dev";

        // 1. Register -> receives HttpOnly access & refresh cookies + readable XSRF-TOKEN cookie
        MvcResult registerResult = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "%s",
                                  "displayName": "Alice DevOps",
                                  "password": "StrongPassword123!"
                                }
                                """.formatted(email)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(email))
                .andReturn();

        Cookie accessCookie = extractCookie(registerResult, AuthCookieService.ACCESS_COOKIE_NAME);
        Cookie refreshCookie1 = extractCookie(registerResult, AuthCookieService.REFRESH_COOKIE_NAME);
        Cookie xsrfCookie1 = extractCookie(registerResult, AuthCookieService.CSRF_COOKIE_NAME);

        assertThat(accessCookie.isHttpOnly()).isTrue();
        assertThat(refreshCookie1.isHttpOnly()).isTrue();
        assertThat(xsrfCookie1.isHttpOnly()).isFalse();

        // 2. Unauthenticated /me returns 401 ProblemDetail
        mockMvc.perform(get("/api/v1/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.correlationId").isNotEmpty());

        // 3. Authenticated /me succeeds with cookie
        mockMvc.perform(get("/api/v1/auth/me").cookie(accessCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.email").value(email));

        // 4. State-changing POST without X-XSRF-TOKEN header -> 403 CSRF failure
        String wsSlug = "csrf-ws-" + UUID.randomUUID().toString().substring(0, 8);
        mockMvc.perform(post("/api/v1/workspaces")
                        .cookie(accessCookie, xsrfCookie1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"CSRF Test","slug":"%s"}
                                """.formatted(wsSlug)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value("https://copilot.dev/problems/csrf-validation-failed"));

        // 5. State-changing POST with valid X-XSRF-TOKEN -> 201 Created
        mockMvc.perform(post("/api/v1/workspaces")
                        .cookie(accessCookie, xsrfCookie1)
                        .header(AuthCookieService.CSRF_HEADER_NAME, xsrfCookie1.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"CSRF Test","slug":"%s"}
                                """.formatted(wsSlug)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("ADMIN"));

        // 6. Refresh token rotation issues new refresh token
        MvcResult refreshResult = mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(refreshCookie1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(email))
                .andReturn();

        Cookie refreshCookie2 = extractCookie(refreshResult, AuthCookieService.REFRESH_COOKIE_NAME);
        assertThat(refreshCookie2.getValue()).isNotEqualTo(refreshCookie1.getValue());

        // 7. Reusing the already-rotated refreshCookie1 triggers family revocation -> 401
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(refreshCookie1))
                .andExpect(status().isUnauthorized());

        // 8. Because the entire token family was revoked on reuse, refreshCookie2 is also rejected -> 401
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(refreshCookie2))
                .andExpect(status().isUnauthorized());

        // 9. Fresh login works, then logout revokes session
        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"StrongPassword123!"}
                                """.formatted(email)))
                .andExpect(status().isOk())
                .andReturn();

        Cookie loginAccess = extractCookie(loginResult, AuthCookieService.ACCESS_COOKIE_NAME);
        Cookie loginRefresh = extractCookie(loginResult, AuthCookieService.REFRESH_COOKIE_NAME);
        Cookie loginXsrf = extractCookie(loginResult, AuthCookieService.CSRF_COOKIE_NAME);

        mockMvc.perform(post("/api/v1/auth/logout")
                        .cookie(loginAccess, loginRefresh, loginXsrf)
                        .header(AuthCookieService.CSRF_HEADER_NAME, loginXsrf.getValue()))
                .andExpect(status().isNoContent());

        mockMvc.perform(post("/api/v1/auth/refresh").cookie(loginRefresh))
                .andExpect(status().isUnauthorized());
    }

    private Cookie extractCookie(MvcResult result, String name) {
        for (String header : result.getResponse().getHeaders("Set-Cookie")) {
            if (header.startsWith(name + "=")) {
                String[] parts = header.split(";");
                String value = parts[0].substring((name + "=").length());
                Cookie cookie = new Cookie(name, value);
                cookie.setHttpOnly(header.contains("HttpOnly"));
                return cookie;
            }
        }
        throw new AssertionError("Expected Set-Cookie header for " + name);
    }
}
