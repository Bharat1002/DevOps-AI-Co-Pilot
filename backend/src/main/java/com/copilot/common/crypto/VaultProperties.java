package com.copilot.common.crypto;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "copilot.vault")
public record VaultProperties(
        String masterKeyV1,
        int activeKeyVersion
) {
    public VaultProperties {
        if (activeKeyVersion <= 0) {
            activeKeyVersion = 1;
        }
    }
}
