package com.copilot.outbox;

import com.copilot.common.web.CorrelationIdFilter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

@Service
public class OutboxService {

    public static final String EVENT_TRIGGER_JENKINS_BUILD = "TRIGGER_JENKINS_BUILD";
    public static final String EVENT_ANALYZE_INVESTIGATION = "ANALYZE_INVESTIGATION";

    private final OutboxEventRepository repository;

    public OutboxService(OutboxEventRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public OutboxEventEntity enqueue(
            String aggregateType,
            UUID aggregateId,
            String eventType,
            Map<String, Object> payload
    ) {
        String correlationId = CorrelationIdFilter.currentCorrelationId(null);
        return repository.save(new OutboxEventEntity(
                aggregateType,
                aggregateId,
                eventType,
                Map.copyOf(payload),
                correlationId
        ));
    }
}
