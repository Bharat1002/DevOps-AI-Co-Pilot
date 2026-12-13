package com.copilot.audit;

import com.copilot.common.web.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/audit-events")
@Tag(name = "Audit", description = "Immutable workspace audit trail")
public class AuditController {

    public record AuditEventView(
            UUID id,
            UUID workspaceId,
            @Nullable UUID actorUserId,
            String action,
            String resourceType,
            @Nullable String resourceId,
            String outcome,
            @Nullable String correlationId,
            Map<String, Object> metadata,
            Instant createdAt
    ) {}

    private final AuditService auditService;

    public AuditController(AuditService auditService) {
        this.auditService = auditService;
    }

    @GetMapping
    @PreAuthorize("@workspaceAuth.hasWorkspaceRole(#workspaceId, 'DEVOPS_ENGINEER')")
    @Operation(summary = "List immutable audit events for a workspace")
    public PageResponse<AuditEventView> listAuditEvents(
            @PathVariable UUID workspaceId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        int safeSize = Math.clamp(size, 1, 100);
        int safePage = Math.max(page, 0);
        var result = auditService.listByWorkspace(workspaceId, PageRequest.of(safePage, safeSize))
                .map(e -> new AuditEventView(
                        e.getId(),
                        e.getWorkspaceId(),
                        e.getActorUserId(),
                        e.getAction(),
                        e.getResourceType(),
                        e.getResourceId(),
                        e.getOutcome(),
                        e.getCorrelationId(),
                        e.getMetadataJson(),
                        e.getCreatedAt()
                ));
        return PageResponse.from(result);
    }
}
