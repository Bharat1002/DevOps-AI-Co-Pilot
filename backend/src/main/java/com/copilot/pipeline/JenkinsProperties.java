package com.copilot.pipeline;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "copilot.jenkins")
public record JenkinsProperties(
        String webhookSecret,
        boolean reconcileEnabled,
        long reconcileIntervalMs,
        int maxBuildDurationMinutes
) {
    public JenkinsProperties {
        if (reconcileIntervalMs <= 0) reconcileIntervalMs = 60000;
        if (maxBuildDurationMinutes <= 0) maxBuildDurationMinutes = 30;
    }
}
