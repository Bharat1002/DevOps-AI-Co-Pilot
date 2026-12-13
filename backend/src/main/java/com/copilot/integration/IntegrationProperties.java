package com.copilot.integration;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

@ConfigurationProperties(prefix = "copilot.integration")
public record IntegrationProperties(
        List<String> allowedHosts
) {
    public IntegrationProperties {
        if (allowedHosts == null) {
            allowedHosts = List.of("jenkins", "github.com", "api.github.com");
        }
    }

    public Set<String> normalizedAllowedHosts() {
        return allowedHosts.stream()
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(s -> s.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
    }
}
