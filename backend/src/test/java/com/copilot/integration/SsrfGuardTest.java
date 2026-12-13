package com.copilot.integration;

import com.copilot.common.error.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.URI;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SsrfGuardTest {

    private final SsrfGuard guard = new SsrfGuard(
            new IntegrationProperties(List.of("jenkins", "github.com", "api.github.com"))
    );

    @ParameterizedTest
    @ValueSource(strings = {
            "http://127.0.0.1:8080",
            "http://localhost:8080",
            "http://169.254.169.254/latest/meta-data/",
            "http://10.0.0.5/api",
            "http://172.16.0.1/api",
            "http://192.168.1.10/api",
            "http://[::1]:8080",
            "http://metadata.google.internal/computeMetadata/v1/",
            "ftp://api.github.com/files",
            "https://user:pass@api.github.com"
    })
    void blocksRestrictedUrlsAndPrivateNetworks(String url) {
        assertThatThrownBy(() -> guard.validateAndNormalize(url))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void allowsExplicitlyAllowlistedHosts() {
        URI jenkinsUri = guard.validateAndNormalize("http://jenkins:8080");
        assertThat(jenkinsUri.getHost()).isEqualTo("jenkins");

        URI githubUri = guard.validateAndNormalize("https://api.github.com");
        assertThat(githubUri.getHost()).isEqualTo("api.github.com");
    }
}
