package com.copilot.investigation;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * Ephemeral daily workspace token quota tracker backed by Valkey 9.2 (ADR-007).
 * Intentionally fails open if Valkey is unreachable so ephemeral cache outages never halt triage.
 */
@Service
public class WorkspaceTokenQuotaService {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceTokenQuotaService.class);

    private final StringRedisTemplate redisTemplate;
    private final AiServiceProperties properties;

    public WorkspaceTokenQuotaService(StringRedisTemplate redisTemplate, AiServiceProperties properties) {
        this.redisTemplate = redisTemplate;
        this.properties = properties;
    }

    public boolean hasRemainingQuota(UUID workspaceId) {
        try {
            String value = redisTemplate.opsForValue().get(keyFor(workspaceId));
            long used = value != null ? Long.parseLong(value) : 0L;
            return used < properties.dailyTokenQuota();
        } catch (Exception ex) {
            log.debug("Valkey quota check unavailable; failing open: {}", ex.getMessage());
            return true;
        }
    }

    public void recordTokens(UUID workspaceId, long tokensUsed) {
        if (tokensUsed <= 0) {
            return;
        }
        try {
            String key = keyFor(workspaceId);
            redisTemplate.opsForValue().increment(key, tokensUsed);
            redisTemplate.expire(key, Duration.ofHours(36));
        } catch (Exception ex) {
            log.debug("Valkey quota increment skipped: {}", ex.getMessage());
        }
    }

    private String keyFor(UUID workspaceId) {
        return "copilot:quota:tokens:" + workspaceId + ":" + LocalDate.now(ZoneOffset.UTC);
    }
}
