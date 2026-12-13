package com.copilot.audit;

import com.copilot.common.web.CorrelationIdFilter;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

@Service
public class AuditService {

    public static final String OUTCOME_SUCCESS = "SUCCESS";
    public static final String OUTCOME_DENIED = "DENIED";
    public static final String OUTCOME_FAILURE = "FAILURE";

    private final AuditEventRepository repository;

    public AuditService(AuditEventRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public AuditEventEntity record(
            UUID workspaceId,
            @Nullable UUID actorUserId,
            String action,
            String resourceType,
            @Nullable String resourceId,
            String outcome,
            @Nullable Map<String, Object> metadata
    ) {
        String correlationId = CorrelationIdFilter.currentCorrelationId(null);
        AuditEventEntity entity = new AuditEventEntity(
                workspaceId,
                actorUserId,
                action,
                resourceType,
                resourceId,
                outcome,
                correlationId,
                metadata != null ? Map.copyOf(metadata) : Map.of()
        );
        return repository.save(entity);
    }

    @Transactional(readOnly = true)
    public Page<AuditEventEntity> listByWorkspace(UUID workspaceId, Pageable pageable) {
        return repository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId, pageable);
    }
}
