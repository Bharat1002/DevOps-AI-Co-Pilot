package com.copilot.common.redaction;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RedactionServiceTest {

    private final RedactionService redactor = new RedactionService();

    @Test
    void redactsAllSeededSecretClassesWithZeroLeaks() {
        String seededLog = """
                \u001B[31mERROR\u001B[0m Deploying service with leaked secrets:
                AWS_ACCESS_KEY_ID=AKIAIOSFODNN7EXAMPLE
                AWS_SECRET_ACCESS_KEY=wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY
                GITHUB_TOKEN=ghp_abcdefghijklmnopqrstuvwxyz1234567890
                FINE_GRAINED=github_pat_11AAAAAA0123456789_abcdefghijklmnopQRSTUV
                OPENAI_KEY=sk-proj-abcdefghijklmnopqrstuvwxyz123456
                GEMINI_KEY=AIzaSyDaGmWKa4JsXZ-HjGw7ISLn_3namBGewQe
                Authorization: Bearer super-secret-bearer-token-value
                JWT=eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dozjgNryP4J3jVmNHl0w5N_XgL0n3I9PlFUP0THsR8U
                APP_DB_URL=postgres://admin:S3cr3tPass!@db.internal:5432/orders
                VALKEY_URL=valkey://default:valkeySecret99@valkey:6379/0
                WEBHOOK_SECRET=whsec_top_secret_value
                -----BEGIN RSA PRIVATE KEY-----
                MIIEpAIBAAKCAQEA0Z3VS5JJcds3xfn/ygWyF8PbnGy0AHB7Mhgw
                -----END RSA PRIVATE KEY-----
                """;

        String redacted = redactor.redact(seededLog);

        assertThat(redactor.containsUnredactedSecret(redacted)).isFalse();
        assertThat(redacted).doesNotContain("\u001B[31m");
        assertThat(redacted).doesNotContain("AKIAIOSFODNN7EXAMPLE");
        assertThat(redacted).doesNotContain("wJalrXUtnFEMI");
        assertThat(redacted).doesNotContain("ghp_abcdefghijklmnopqrstuvwxyz");
        assertThat(redacted).doesNotContain("github_pat_11AAAAAA");
        assertThat(redacted).doesNotContain("sk-proj-abcdefghijklmnopqrstuvwxyz");
        assertThat(redacted).doesNotContain("AIzaSyDaGmWKa4JsXZ");
        assertThat(redacted).doesNotContain("super-secret-bearer-token-value");
        assertThat(redacted).doesNotContain("dozjgNryP4J3jVmNHl0w5N_XgL0n3I9PlFUP0THsR8U");
        assertThat(redacted).doesNotContain("S3cr3tPass!");
        assertThat(redacted).doesNotContain("valkeySecret99");
        assertThat(redacted).doesNotContain("whsec_top_secret_value");
        assertThat(redacted).doesNotContain("MIIEpAIBAAKCAQEA0Z3VS5JJcds3xfn");

        assertThat(redacted).contains("[REDACTED:AWS_KEY]");
        assertThat(redacted).contains("[REDACTED:GITHUB_TOKEN]");
        assertThat(redacted).contains("[REDACTED:LLM_API_KEY]");
        assertThat(redacted).contains("[REDACTED:AUTH_HEADER]");
        assertThat(redacted).contains("[REDACTED:JWT]");
        assertThat(redacted).contains("[REDACTED:CONNECTION_URI]");
        assertThat(redacted).contains("[REDACTED:PRIVATE_KEY]");
    }
}
