package com.copilot.observability;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Ephemeral SSE event & build log fan-out broker (ADR-007).
 * Publishes to Valkey 9.2 Pub/Sub channels (copilot:logs:{id}, copilot:events:{wid})
 * and serves concurrent SseEmitters on JVM virtual threads with 15s keep-alive heartbeats.
 */
@Service
public class SseEventBroker {

    private static final Logger log = LoggerFactory.getLogger(SseEventBroker.class);
    private static final long SSE_TIMEOUT_MS = 30 * 60 * 1000L; // 30 minutes

    private final StringRedisTemplate redisTemplate;
    private final Map<String, List<SseEmitter>> emittersByChannel = new ConcurrentHashMap<>();
    private final AtomicLong eventSequence = new AtomicLong(1L);

    public SseEventBroker(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public SseEmitter subscribeWorkspaceEvents(UUID workspaceId) {
        return subscribe("copilot:events:" + workspaceId);
    }

    public SseEmitter subscribeExecutionLogs(UUID executionId, String initialLogs) {
        String channel = "copilot:logs:" + executionId;
        SseEmitter emitter = subscribe(channel);
        if (initialLogs != null && !initialLogs.isEmpty()) {
            try {
                emitter.send(SseEmitter.event()
                        .id(String.valueOf(eventSequence.getAndIncrement()))
                        .name("log")
                        .data(Map.of("chunk", initialLogs, "timestamp", Instant.now().toString())));
            } catch (IOException ex) {
                removeEmitter(channel, emitter);
            }
        }
        return emitter;
    }

    public void publishLogChunk(UUID executionId, String chunk) {
        String channel = "copilot:logs:" + executionId;
        Map<String, Object> payload = Map.of(
                "executionId", executionId.toString(),
                "chunk", chunk,
                "timestamp", Instant.now().toString()
        );
        publishToValkeyBestEffort(channel, chunk);
        fanOutLocal(channel, "log", payload);
    }

    public void publishWorkspaceEvent(UUID workspaceId, String eventName, Map<String, Object> payload) {
        String channel = "copilot:events:" + workspaceId;
        publishToValkeyBestEffort(channel, eventName);
        fanOutLocal(channel, eventName, payload);
    }

    @Scheduled(fixedRate = 15_000L)
    public void sendHeartbeats() {
        if (emittersByChannel.isEmpty()) {
            return;
        }
        emittersByChannel.forEach((channel, emitters) -> {
            for (SseEmitter emitter : emitters) {
                try {
                    emitter.send(SseEmitter.event().comment("keep-alive"));
                } catch (IOException ex) {
                    removeEmitter(channel, emitter);
                }
            }
        });
    }

    private SseEmitter subscribe(String channel) {
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        emittersByChannel.computeIfAbsent(channel, k -> new CopyOnWriteArrayList<>()).add(emitter);
        emitter.onCompletion(() -> removeEmitter(channel, emitter));
        emitter.onTimeout(() -> removeEmitter(channel, emitter));
        emitter.onError(ex -> removeEmitter(channel, emitter));
        try {
            emitter.send(SseEmitter.event()
                    .id(String.valueOf(eventSequence.getAndIncrement()))
                    .name("connected")
                    .data(Map.of("channel", channel, "timestamp", Instant.now().toString())));
        } catch (IOException ex) {
            removeEmitter(channel, emitter);
        }
        return emitter;
    }

    private void fanOutLocal(String channel, String eventName, Object data) {
        List<SseEmitter> emitters = emittersByChannel.get(channel);
        if (emitters == null || emitters.isEmpty()) {
            return;
        }
        String eventId = String.valueOf(eventSequence.getAndIncrement());
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().id(eventId).name(eventName).data(data));
            } catch (IOException ex) {
                removeEmitter(channel, emitter);
            }
        }
    }

    private void publishToValkeyBestEffort(String channel, String message) {
        try {
            redisTemplate.convertAndSend(channel, message);
        } catch (Exception ex) {
            log.debug("Valkey pub/sub publish skipped for channel {}: {}", channel, ex.getMessage());
        }
    }

    private void removeEmitter(String channel, SseEmitter emitter) {
        List<SseEmitter> list = emittersByChannel.get(channel);
        if (list != null) {
            list.remove(emitter);
            if (list.isEmpty()) {
                emittersByChannel.remove(channel, list);
            }
        }
    }
}
