package com.copilot.auth;

import com.copilot.common.web.GlobalExceptionHandler;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Set;

/**
 * Enforces Double-Submit CSRF (XSRF-TOKEN cookie == X-XSRF-TOKEN header) on
 * cookie-authenticated state-changing requests (ADR-004).
 */
@Component
public class CsrfDoubleSubmitFilter extends OncePerRequestFilter {

    private static final Set<String> SAFE_METHODS = Set.of(
            HttpMethod.GET.name(),
            HttpMethod.HEAD.name(),
            HttpMethod.OPTIONS.name(),
            HttpMethod.TRACE.name()
    );

    private static final Set<String> EXEMPT_PREFIXES = Set.of(
            "/api/v1/auth/register",
            "/api/v1/auth/login",
            "/api/v1/auth/refresh",
            "/api/v1/webhooks/",
            "/actuator/",
            "/v3/api-docs",
            "/swagger-ui"
    );

    private final AuthCookieService cookieService;
    private final JsonMapper jsonMapper;

    public CsrfDoubleSubmitFilter(AuthCookieService cookieService, JsonMapper jsonMapper) {
        this.cookieService = cookieService;
        this.jsonMapper = jsonMapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        if (SAFE_METHODS.contains(request.getMethod()) || isExempt(request.getRequestURI())) {
            filterChain.doFilter(request, response);
            return;
        }

        // Only enforce CSRF when a browser session cookie is present (or user is authenticated via cookie).
        // Unauthenticated requests without cookies fall through to Spring Security -> 401 Unauthorized.
        boolean hasAccessCookie = cookieService.readCookie(request, AuthCookieService.ACCESS_COOKIE_NAME).isPresent();
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        boolean cookieAuthenticated = hasAccessCookie && auth != null && auth.isAuthenticated();
        if (!cookieAuthenticated) {
            filterChain.doFilter(request, response);
            return;
        }

        String cookieToken = cookieService.readCookie(request, AuthCookieService.CSRF_COOKIE_NAME).orElse(null);
        String headerToken = request.getHeader(AuthCookieService.CSRF_HEADER_NAME);

        if (cookieToken == null || headerToken == null || !constantTimeEquals(cookieToken, headerToken)) {
            ProblemDetail problem = GlobalExceptionHandler.buildProblem(
                    HttpStatus.FORBIDDEN,
                    "csrf-validation-failed",
                    "CSRF Validation Failed",
                    "Missing or invalid X-XSRF-TOKEN header.",
                    request
            );
            response.setStatus(HttpStatus.FORBIDDEN.value());
            response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            jsonMapper.writeValue(response.getWriter(), problem);
            return;
        }

        filterChain.doFilter(request, response);
    }

    private boolean isExempt(String uri) {
        for (String prefix : EXEMPT_PREFIXES) {
            if (uri.equals(prefix) || uri.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private boolean constantTimeEquals(String a, String b) {
        byte[] aBytes = a.getBytes(StandardCharsets.UTF_8);
        byte[] bBytes = b.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(aBytes, bBytes);
    }
}
