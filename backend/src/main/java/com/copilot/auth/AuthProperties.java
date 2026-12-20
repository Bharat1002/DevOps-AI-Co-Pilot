package com.copilot.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "copilot.auth")
public record AuthProperties(
        String jwtSigningKey,
        long accessTokenTtlSeconds,
        long refreshTokenTtlSeconds,
        boolean cookieSecure,
        List<String> corsAllowedOrigins,
        Boolean allowPublicRegistration
) {
    public AuthProperties {
        if (accessTokenTtlSeconds <= 0) {
            accessTokenTtlSeconds = 900;
        }
        if (refreshTokenTtlSeconds <= 0) {
            refreshTokenTtlSeconds = 604800;
        }
        if (corsAllowedOrigins == null || corsAllowedOrigins.isEmpty()) {
            corsAllowedOrigins = List.of("http://localhost:3000");
        }
        if (allowPublicRegistration == null) {
            allowPublicRegistration = Boolean.TRUE;
        }
    }

    public boolean isPublicRegistrationAllowed() {
        return Boolean.TRUE.equals(allowPublicRegistration);
    }
}
