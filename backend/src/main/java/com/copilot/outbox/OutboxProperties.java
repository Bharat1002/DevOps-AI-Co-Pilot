package com.copilot.outbox;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "copilot.outbox")
public record OutboxProperties(
        boolean schedulingEnabled,
        long pollIntervalMs,
        long staleLockSweepMs,
        long staleLockTimeoutSeconds,
        int batchSize
) {
    public OutboxProperties {
        if (pollIntervalMs <= 0) pollIntervalMs = 2000;
        if (staleLockSweepMs <= 0) staleLockSweepMs = 60000;
        if (staleLockTimeoutSeconds <= 0) staleLockTimeoutSeconds = 120;
        if (batchSize <= 0) batchSize = 20;
    }
}
