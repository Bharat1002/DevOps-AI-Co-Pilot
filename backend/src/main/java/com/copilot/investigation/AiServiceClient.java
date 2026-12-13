package com.copilot.investigation;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.resilience.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.annotation.PostExchange;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Declarative @HttpExchange client for the isolated FastAPI AI service (ADR-002, ADR-011).
 * Uses Spring Framework 7 @Retryable (1 retry on transient 5xx/network errors) + Resilience4j CircuitBreaker.
 */
@Service
@EnableConfigurationProperties(AiServiceProperties.class)
public class AiServiceClient {

    public record EvidenceInput(
            String evidence_id,
            String source_type,
            String source_ref,
            String excerpt
    ) {}

    public record AnalyzeRequest(
            String investigation_id,
            String subject_type,
            Map<String, Object> context,
            List<EvidenceInput> evidence
    ) {}

    public record ProbableCauseDto(
            String title,
            String explanation,
            double confidence,
            List<String> evidence_ids
    ) {}

    public record SuggestedFixDto(
            String title,
            List<String> steps,
            @Nullable String patch_hint
    ) {}

    public record RcaPayloadDto(
            String summary,
            String failure_category,
            String severity,
            boolean rollback_recommended,
            List<ProbableCauseDto> probable_causes,
            List<SuggestedFixDto> suggested_fixes,
            List<String> limitations
    ) {}

    public record AnalyzeResponse(
            String investigation_id,
            String analysis_mode,
            String provider,
            String model,
            String prompt_version,
            RcaPayloadDto rca,
            int prompt_tokens,
            int completion_tokens,
            double estimated_cost_usd,
            int latency_ms,
            int redaction_leaks_caught
    ) {}

    public record AssistantToolCallDto(
            String tool_name,
            Map<String, Object> arguments
    ) {}

    public record AssistantPlanRequestDto(
            String question,
            Map<String, Object> workspace_context
    ) {}

    public record AssistantPlanResponseDto(
            List<AssistantToolCallDto> tool_calls,
            String rationale
    ) {}

    public record AssistantToolResultDto(
            String tool_name,
            Map<String, Object> arguments,
            List<Map<String, Object>> records,
            @Nullable String summary_note
    ) {}

    public record AssistantSynthesizeRequestDto(
            String question,
            List<AssistantToolResultDto> tool_results
    ) {}

    public record CitedResourceDto(
            String resource_type,
            String resource_id,
            String label
    ) {}

    public record AssistantSynthesizeResponseDto(
            String answer_markdown,
            List<CitedResourceDto> cited_resources,
            int prompt_tokens,
            int completion_tokens,
            int latency_ms
    ) {}

    public record RiskScoreRequestDto(
            int files_changed,
            int lines_changed,
            double recent_branch_failure_rate,
            double build_duration_delta_percent,
            String environment,
            boolean has_config_changes
    ) {}

    public record RiskFactorDto(
            String name,
            int points,
            String explanation
    ) {}

    public record RiskScoreResponseDto(
            String stage,
            int risk_score,
            String risk_level,
            List<RiskFactorDto> factors,
            String recommendation
    ) {}

    public record ConfigGenerateRequestDto(
            String artifact_type,
            String repository_name,
            List<String> file_tree,
            Map<String, String> manifest_snippets,
            @Nullable String existing_content,
            String registry_url
    ) {}

    public record LintFindingDto(
            String code,
            String severity,
            int line,
            String message
    ) {}

    public record ConfigGenerateResponseDto(
            String artifact_type,
            Map<String, Object> detected_stack,
            String generated_content,
            List<String> diff_lines,
            String lint_engine,
            boolean lint_passed,
            List<LintFindingDto> lint_findings,
            int tokens_used
    ) {}

    interface AiHttpExchange {
        @PostExchange(url = "/internal/v1/investigations/analyze", contentType = MediaType.APPLICATION_JSON_VALUE)
        AnalyzeResponse analyze(
                @RequestHeader("X-Internal-Service-Token") String internalToken,
                @RequestHeader("X-Correlation-Id") String correlationId,
                @RequestHeader("X-Workspace-Id") String workspaceId,
                @RequestBody AnalyzeRequest request
        );

        @PostExchange(url = "/internal/v1/assistant/plan", contentType = MediaType.APPLICATION_JSON_VALUE)
        AssistantPlanResponseDto planAssistant(
                @RequestHeader("X-Internal-Service-Token") String internalToken,
                @RequestHeader("X-Correlation-Id") String correlationId,
                @RequestHeader("X-Workspace-Id") String workspaceId,
                @RequestBody AssistantPlanRequestDto request
        );

        @PostExchange(url = "/internal/v1/assistant/synthesize", contentType = MediaType.APPLICATION_JSON_VALUE)
        AssistantSynthesizeResponseDto synthesizeAssistant(
                @RequestHeader("X-Internal-Service-Token") String internalToken,
                @RequestHeader("X-Correlation-Id") String correlationId,
                @RequestHeader("X-Workspace-Id") String workspaceId,
                @RequestBody AssistantSynthesizeRequestDto request
        );

        @PostExchange(url = "/internal/v1/risk/score", contentType = MediaType.APPLICATION_JSON_VALUE)
        RiskScoreResponseDto scoreRisk(
                @RequestHeader("X-Internal-Service-Token") String internalToken,
                @RequestHeader("X-Correlation-Id") String correlationId,
                @RequestHeader("X-Workspace-Id") String workspaceId,
                @RequestBody RiskScoreRequestDto request
        );

        @PostExchange(url = "/internal/v1/configs/generate", contentType = MediaType.APPLICATION_JSON_VALUE)
        ConfigGenerateResponseDto generateConfig(
                @RequestHeader("X-Internal-Service-Token") String internalToken,
                @RequestHeader("X-Correlation-Id") String correlationId,
                @RequestHeader("X-Workspace-Id") String workspaceId,
                @RequestBody ConfigGenerateRequestDto request
        );
    }

    private final AiServiceProperties properties;
    private final CircuitBreaker circuitBreaker;

    public AiServiceClient(AiServiceProperties properties, CircuitBreakerRegistry registry) {
        this.properties = properties;
        this.circuitBreaker = registry.circuitBreaker("ai-service");
    }

    @Retryable(includes = {HttpServerErrorException.class, ResourceAccessException.class}, maxRetries = 1, delay = 300)
    public AnalyzeResponse analyzeInvestigation(
            String workspaceId,
            String correlationId,
            AnalyzeRequest request
    ) {
        return circuitBreaker.executeSupplier(() ->
                exchange().analyze(properties.internalServiceToken(), correlationId, workspaceId, request));
    }

    @Retryable(includes = {HttpServerErrorException.class, ResourceAccessException.class}, maxRetries = 1, delay = 200)
    public AssistantPlanResponseDto planAssistant(
            String workspaceId,
            String correlationId,
            AssistantPlanRequestDto request
    ) {
        return circuitBreaker.executeSupplier(() ->
                exchange().planAssistant(properties.internalServiceToken(), correlationId, workspaceId, request));
    }

    @Retryable(includes = {HttpServerErrorException.class, ResourceAccessException.class}, maxRetries = 1, delay = 200)
    public AssistantSynthesizeResponseDto synthesizeAssistant(
            String workspaceId,
            String correlationId,
            AssistantSynthesizeRequestDto request
    ) {
        return circuitBreaker.executeSupplier(() ->
                exchange().synthesizeAssistant(properties.internalServiceToken(), correlationId, workspaceId, request));
    }

    @Retryable(includes = {HttpServerErrorException.class, ResourceAccessException.class}, maxRetries = 1, delay = 200)
    public RiskScoreResponseDto scoreRisk(
            String workspaceId,
            String correlationId,
            RiskScoreRequestDto request
    ) {
        return circuitBreaker.executeSupplier(() ->
                exchange().scoreRisk(properties.internalServiceToken(), correlationId, workspaceId, request));
    }

    @Retryable(includes = {HttpServerErrorException.class, ResourceAccessException.class}, maxRetries = 1, delay = 200)
    public ConfigGenerateResponseDto generateConfig(
            String workspaceId,
            String correlationId,
            ConfigGenerateRequestDto request
    ) {
        return circuitBreaker.executeSupplier(() ->
                exchange().generateConfig(properties.internalServiceToken(), correlationId, workspaceId, request));
    }

    private AiHttpExchange exchange() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(30));

        RestClient restClient = RestClient.builder()
                .baseUrl(properties.baseUrl().replaceAll("/+$", ""))
                .requestFactory(factory)
                .build();

        return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(restClient))
                .build()
                .createClient(AiHttpExchange.class);
    }
}
