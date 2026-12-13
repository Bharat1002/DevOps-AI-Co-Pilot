package com.copilot.observability;

import com.copilot.auth.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/projects/{projectId}")
@Tag(name = "Metrics & DORA", description = "DORA delivery metrics and Prometheus metric summaries")
public class MetricsController {

    private final DoraMetricsService doraMetricsService;

    public MetricsController(DoraMetricsService doraMetricsService) {
        this.doraMetricsService = doraMetricsService;
    }

    @GetMapping("/dora-metrics")
    @Operation(summary = "Compute DORA delivery KPIs (Deployment Frequency, CFR, Lead Time, MTTR)")
    public DoraMetricsService.DoraMetricsResponse doraMetrics(
            @PathVariable UUID projectId,
            @RequestParam(defaultValue = "30") int days,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return doraMetricsService.calculateDora(projectId, user.userId(), days);
    }

    @GetMapping("/metrics/summary")
    @Operation(summary = "Get recent Prometheus metric snapshots and project delivery counters")
    public DoraMetricsService.MetricsSummaryResponse summary(
            @PathVariable UUID projectId,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return doraMetricsService.summary(projectId, user.userId());
    }
}
