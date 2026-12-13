package com.copilot.observability;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "copilot.prometheus")
public record PrometheusProperties(String baseUrl) {
    public PrometheusProperties {
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = "http://prometheus:9090";
        }
    }
}
