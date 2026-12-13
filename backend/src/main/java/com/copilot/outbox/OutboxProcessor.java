package com.copilot.outbox;

import com.copilot.common.web.CorrelationIdFilter;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Transactional Outbox processor implementing FOR UPDATE SKIP LOCKED batch claiming,
 * exponential backoff with jitter (5s, 15s, 45s, 120s, 300s), dead-lettering after 5 retries,
 * and 60s stale-lock sweeping (ADR-001, Section 5.4).
 */
@Service
@EnableConfigurationProperties(OutboxProperties.class)
public class OutboxProcessor {

    private static final Logger log = LoggerFactory.getLogger(OutboxProcessor.class);
    private static final long[] BACKOFF_SECONDS = {5, 15, 45, 120, 300};

    private final OutboxEventRepository repository;
    private final OutboxProperties properties;
    private final TransactionTemplate txTemplate;
    private final Map<String, OutboxEventHandler> handlersByEventType;
    private final Counter deadLetterCounter;
    private final String workerId;

    public OutboxProcessor(
            OutboxEventRepository repository,
            OutboxProperties properties,
            PlatformTransactionManager txManager,
            List<OutboxEventHandler> handlers,
            MeterRegistry meterRegistry
    ) {
        this.repository = repository;
        this.properties = properties;
        this.txTemplate = new TransactionTemplate(txManager);
        this.handlersByEventType = handlers.stream()
                .collect(Collectors.toMap(OutboxEventHandler::eventType, Function.identity()));
        this.workerId = "worker-" + UUID.randomUUID().toString().substring(0, 8);
        this.deadLetterCounter = Counter.builder("copilot_outbox_dead_letter_total")
                .description("Total outbox events moved to DEAD_LETTER after exhausting retries")
                .register(meterRegistry);
        Gauge.builder("copilot_outbox_pending_count", repository,
                        repo -> repo.countByStatusIn(List.of(OutboxStatus.PENDING, OutboxStatus.RETRY_SCHEDULED)))
                .description("Current count of pending or retry-scheduled outbox events")
                .register(meterRegistry);
    }

    @Scheduled(fixedDelayString = "${copilot.outbox.poll-interval-ms:2000}")
    public void scheduledPoll() {
        if (!properties.schedulingEnabled()) {
            return;
        }
        pollAndProcessOnce();
    }

    @Scheduled(fixedDelayString = "${copilot.outbox.stale-lock-sweep-ms:60000}")
    public void scheduledStaleLockSweep() {
        if (!properties.schedulingEnabled()) {
            return;
        }
        sweepStaleLocks();
    }

    public int pollAndProcessOnce() {
        return pollAndProcessOnce(Instant.now());
    }

    public int pollAndProcessOnce(Instant now) {
        List<OutboxEventEntity> claimed = txTemplate.execute(status -> {
            List<OutboxEventEntity> due = repository.claimDueBatch(now, properties.batchSize());
            for (OutboxEventEntity event : due) {
                event.markProcessing(workerId, now);
            }
            return repository.saveAll(due);
        });

        if (claimed == null || claimed.isEmpty()) {
            return 0;
        }

        for (OutboxEventEntity event : claimed) {
            dispatchSingle(event);
        }
        return claimed.size();
    }

    public int sweepStaleLocks() {
        Instant now = Instant.now();
        Instant cutoff = now.minusSeconds(properties.staleLockTimeoutSeconds());
        Integer swept = txTemplate.execute(status -> repository.sweepStaleLocks(cutoff, now));
        int count = swept != null ? swept : 0;
        if (count > 0) {
            log.warn("Reclaimed {} stale PROCESSING outbox lock(s) older than {}s",
                    count, properties.staleLockTimeoutSeconds());
        }
        return count;
    }

    private void dispatchSingle(OutboxEventEntity event) {
        if (event.getCorrelationId() != null) {
            MDC.put(CorrelationIdFilter.CORRELATION_ID_MDC_KEY, event.getCorrelationId());
        }
        try {
            OutboxEventHandler handler = handlersByEventType.get(event.getEventType());
            if (handler == null) {
                throw new IllegalStateException("No OutboxEventHandler registered for eventType=" + event.getEventType());
            }
            handler.handle(event);

            txTemplate.executeWithoutResult(status -> {
                OutboxEventEntity fresh = repository.findById(event.getId()).orElseThrow();
                fresh.markPublished(Instant.now());
                repository.save(fresh);
            });
        } catch (Exception ex) {
            log.warn("Outbox event {} (type={}, attempt={}) failed: {}",
                    event.getId(), event.getEventType(), event.getRetryCount() + 1, ex.getMessage());

            txTemplate.executeWithoutResult(status -> {
                OutboxEventEntity fresh = repository.findById(event.getId()).orElseThrow();
                Instant now = Instant.now();
                Instant nextAttempt = computeNextAttempt(now, fresh.getRetryCount());
                fresh.markRetryOrDeadLetter(ex.getMessage(), nextAttempt, now);
                repository.save(fresh);
                if (fresh.getStatus() == OutboxStatus.DEAD_LETTER) {
                    deadLetterCounter.increment();
                    log.error("Outbox event {} moved to DEAD_LETTER after {} attempts",
                            fresh.getId(), fresh.getRetryCount());
                }
            });
        } finally {
            MDC.remove(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        }
    }

    private Instant computeNextAttempt(Instant now, int currentRetryCount) {
        int idx = Math.min(currentRetryCount, BACKOFF_SECONDS.length - 1);
        long baseSeconds = BACKOFF_SECONDS[idx];
        long jitterMillis = ThreadLocalRandom.current().nextLong(0, Math.max(250, baseSeconds * 100));
        return now.plusSeconds(baseSeconds).plusMillis(jitterMillis);
    }
}
