package com.copilot.common.redaction;

import org.springframework.stereotype.Service;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Layer 1 Fail-Closed Secret Redactor & Log Normalizer (ADR-009, Section 8.1).
 * Always executed BEFORE persisting logs/evidence to PostgreSQL or sending over the network.
 */
@Service
public class RedactionService {

    private record Rule(Pattern pattern, String replacement) {}

    private static final Pattern ANSI_ESCAPE = Pattern.compile("\\u001B\\[[;\\d]*[ -/]*[@-~]");

    private static final List<Rule> RULES = List.of(
            // PEM private key blocks (multiline)
            new Rule(
                    Pattern.compile("-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----"),
                    "[REDACTED:PRIVATE_KEY]"
            ),
            // Database / Valkey / Redis connection URIs with embedded credentials
            new Rule(
                    Pattern.compile("\\b(postgres(?:ql)?|mysql|mariadb|mongodb(?:\\+srv)?|redis|rediss|valkey|amqp)://[^\\s:@/]+:[^\\s@/]+@[^\\s\"'<>]+", Pattern.CASE_INSENSITIVE),
                    "$1://[REDACTED:CONNECTION_URI]"
            ),
            // AWS Access Key IDs
            new Rule(
                    Pattern.compile("\\b(AKIA|ASIA)[0-9A-Z]{16}\\b"),
                    "[REDACTED:AWS_KEY]"
            ),
            // GitHub tokens (classic, OAuth, fine-grained PAT)
            new Rule(
                    Pattern.compile("\\b(ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{20,}\\b"),
                    "[REDACTED:GITHUB_TOKEN]"
            ),
            new Rule(
                    Pattern.compile("\\bgithub_pat_[A-Za-z0-9_]{20,}\\b"),
                    "[REDACTED:GITHUB_TOKEN]"
            ),
            // OpenAI / Gemini API keys
            new Rule(
                    Pattern.compile("\\bsk-(?:proj-|live-|test-)?[A-Za-z0-9_-]{20,}\\b"),
                    "[REDACTED:LLM_API_KEY]"
            ),
            new Rule(
                    Pattern.compile("\\bAIza[0-9A-Za-z_-]{35}\\b"),
                    "[REDACTED:LLM_API_KEY]"
            ),
            // JWTs (header.payload.signature)
            new Rule(
                    Pattern.compile("\\beyJ[A-Za-z0-9_-]{8,}\\.eyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\b"),
                    "[REDACTED:JWT]"
            ),
            // Authorization headers
            new Rule(
                    Pattern.compile("(?i)(Authorization\\s*:\\s*)(Bearer|Basic|Token)\\s+[A-Za-z0-9._~+/=-]+"),
                    "$1[REDACTED:AUTH_HEADER]"
            ),
            // Generic sensitive key-value assignments (PASSWORD=, SECRET=, AWS_SECRET_ACCESS_KEY=, API_KEY=, TOKEN=)
            new Rule(
                    Pattern.compile("(?i)(\\b[A-Z0-9_]*(?:PASSWORD|PASSWD|SECRET|API_KEY|APIKEY|ACCESS_TOKEN|AUTH_TOKEN|PRIVATE_KEY|SIGNING_KEY)[A-Z0-9_]*\\b[ \\t]*[:=][ \\t]*)(?!\\[REDACTED:)(?:\"[^\"]*\"|'[^']*'|[^\\s,;\"']+)"),
                    "$1[REDACTED:SECRET_VALUE]"
            )
    );

    public String stripAnsi(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        return ANSI_ESCAPE.matcher(input).replaceAll("");
    }

    public String redact(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        String sanitized = stripAnsi(input);
        for (Rule rule : RULES) {
            sanitized = rule.pattern().matcher(sanitized).replaceAll(rule.replacement());
        }
        return sanitized;
    }

    public boolean containsUnredactedSecret(String input) {
        if (input == null || input.isEmpty()) {
            return false;
        }
        for (Rule rule : RULES) {
            if (rule.pattern().matcher(input).find()) {
                return true;
            }
        }
        return false;
    }
}
