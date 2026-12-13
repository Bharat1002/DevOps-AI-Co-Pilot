package com.copilot.common.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

@RestController
@RequestMapping("/api/v1/system")
@Tag(name = "System", description = "Control plane metadata and runtime status")
public class SystemInfoController {

    private final String version;

    public SystemInfoController(@Value("${copilot.version:0.1.0-SNAPSHOT}") String version) {
        this.version = version;
    }

    public record SystemInfoResponse(
            String service,
            String version,
            String status,
            Instant timestamp,
            String correlationId
    ) {}

    @GetMapping("/info")
    @Operation(summary = "Get control plane service information")
    public SystemInfoResponse info(HttpServletRequest request) {
        return new SystemInfoResponse(
                "devops-ai-copilot-backend",
                version,
                "UP",
                Instant.now(),
                CorrelationIdFilter.currentCorrelationId(request)
        );
    }
}
