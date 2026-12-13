package com.copilot.investigation;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "copilot.ai")
public record AiServiceProperties(
        String baseUrl,
        String internalServiceToken,
        long dailyTokenQuota
) {
    public AiServiceProperties {
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = "http://localhost:8000";
        }
        if (internalServiceToken == null || internalServiceToken.isBlank()) {
            internalServiceToken = "dev-internal-service-token-change-me";
        }
        if (dailyTokenQuota <= 0) {
            dailyTokenQuota = 250_000L;
        }
    }
}
