package com.copilot.deployment;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "copilot.deployment")
public record DeploymentProperties(
        String dockerProxyUrl,
        String networkName,
        int healthProbeAttempts,
        long healthProbeIntervalMs
) {
    public DeploymentProperties {
        if (dockerProxyUrl == null || dockerProxyUrl.isBlank()) {
            dockerProxyUrl = "http://docker-socket-proxy:2375";
        }
        if (networkName == null || networkName.isBlank()) {
            networkName = "devops-ai-copilot_observability-net";
        }
        if (healthProbeAttempts <= 0) {
            healthProbeAttempts = 3;
        }
        if (healthProbeIntervalMs < 0) {
            healthProbeIntervalMs = 5000;
        }
    }
}
