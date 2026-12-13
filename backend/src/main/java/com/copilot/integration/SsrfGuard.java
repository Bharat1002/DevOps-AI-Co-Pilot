package com.copilot.integration;

import com.copilot.common.error.ApiException;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Set;

/**
 * Validates admin-supplied integration URLs against SSRF attacks (Section 10.2).
 * Blocks loopback, RFC1918 private networks, link-local / cloud metadata IPs
 * (169.254.169.254), and non-HTTP(S) schemes unless the hostname is explicitly
 * listed in ALLOWED_INTEGRATION_HOSTS.
 */
@Service
@EnableConfigurationProperties(IntegrationProperties.class)
public class SsrfGuard {

    private final Set<String> allowedHosts;

    public SsrfGuard(IntegrationProperties properties) {
        this.allowedHosts = properties.normalizedAllowedHosts();
    }

    public URI validateAndNormalize(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw ApiException.badRequest("invalid-url", "Integration baseUrl must not be blank.");
        }
        URI uri;
        try {
            uri = URI.create(rawUrl.trim()).normalize();
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest("invalid-url", "Integration baseUrl is not a valid URI.");
        }

        String scheme = uri.getScheme();
        if (scheme == null || (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https"))) {
            throw ApiException.badRequest("ssrf-blocked", "Integration baseUrl must use http or https scheme.");
        }
        if (uri.getRawUserInfo() != null) {
            throw ApiException.badRequest("ssrf-blocked", "Embedded credentials in integration baseUrl are forbidden.");
        }

        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw ApiException.badRequest("invalid-url", "Integration baseUrl must include a valid host.");
        }

        String normalizedHost = host.toLowerCase(Locale.ROOT);
        if (allowedHosts.contains(normalizedHost)) {
            return uri;
        }

        // Explicitly block well-known metadata/loopback hostnames even before DNS resolution
        if (normalizedHost.equals("localhost")
                || normalizedHost.endsWith(".localhost")
                || normalizedHost.equals("metadata.google.internal")
                || normalizedHost.equals("169.254.169.254")) {
            throw ApiException.badRequest("ssrf-blocked", "Integration host is blocked by SSRF policy: " + host);
        }

        try {
            InetAddress[] addresses = InetAddress.getAllByName(normalizedHost);
            if (addresses.length == 0) {
                throw ApiException.badRequest("ssrf-blocked", "Integration host could not be resolved: " + host);
            }
            for (InetAddress address : addresses) {
                if (isBlockedAddress(address)) {
                    throw ApiException.badRequest(
                            "ssrf-blocked",
                            "Integration host resolves to a restricted/private IP address: " + host
                    );
                }
            }
        } catch (UnknownHostException ex) {
            throw ApiException.badRequest("ssrf-blocked", "Integration host is unreachable or not allowlisted: " + host);
        }

        return uri;
    }

    private boolean isBlockedAddress(InetAddress address) {
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }

        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            int b0 = bytes[0] & 0xFF;
            int b1 = bytes[1] & 0xFF;
            // Carrier-grade NAT 100.64.0.0/10
            if (b0 == 100 && (b1 >= 64 && b1 <= 127)) {
                return true;
            }
            // 0.0.0.0/8
            if (b0 == 0) {
                return true;
            }
        } else if (bytes.length == 16) {
            int b0 = bytes[0] & 0xFF;
            // IPv6 Unique Local Address fc00::/7
            if ((b0 & 0xFE) == 0xFC) {
                return true;
            }
        }
        return false;
    }
}
