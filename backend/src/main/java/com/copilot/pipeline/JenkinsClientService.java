package com.copilot.pipeline;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.resilience.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Jenkins REST API client backed by RestClient, Spring Framework 7 @Retryable,
 * and Resilience4j CircuitBreaker (ADR-011, Section 7.4).
 */
@Service
public class JenkinsClientService {

    private static final Pattern QUEUE_ITEM_PATTERN = Pattern.compile("/queue/item/(\\d+)/?");

    public record QueueItemStatus(
            boolean cancelled,
            @Nullable Integer buildNumber,
            @Nullable String buildUrl
    ) {}

    public record BuildInfo(
            boolean building,
            @Nullable String result,
            long durationMs,
            @Nullable String buildUrl
    ) {}

    public record ProgressiveLogChunk(
            String text,
            long nextOffset,
            boolean hasMoreData
    ) {}

    private final CircuitBreaker circuitBreaker;
    private final JsonMapper jsonMapper;

    public JenkinsClientService(CircuitBreakerRegistry registry, JsonMapper jsonMapper) {
        this.circuitBreaker = registry.circuitBreaker("jenkins-api");
        this.jsonMapper = jsonMapper;
    }

    @Retryable(includes = {HttpServerErrorException.class, ResourceAccessException.class}, maxRetries = 2, delay = 300)
    public long triggerBuild(String baseUrl, String secret, String jobName, Map<String, String> parameters) {
        return circuitBreaker.executeSupplier(() -> {
            MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
            parameters.forEach(form::add);

            ResponseEntity<Void> response = clientFor(baseUrl, secret)
                    .post()
                    .uri("/job/{jobName}/buildWithParameters", jobName)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .toBodilessEntity();

            URI location = response.getHeaders().getLocation();
            if (location == null) {
                throw new IllegalStateException("Jenkins did not return a Location queue header for job " + jobName);
            }
            Matcher matcher = QUEUE_ITEM_PATTERN.matcher(location.toString());
            if (!matcher.find()) {
                throw new IllegalStateException("Unexpected Jenkins queue Location header: " + location);
            }
            return Long.parseLong(matcher.group(1));
        });
    }

    @Retryable(includes = {HttpServerErrorException.class, ResourceAccessException.class}, maxRetries = 1, delay = 250)
    public QueueItemStatus getQueueItem(String baseUrl, String secret, long queueId) {
        return circuitBreaker.executeSupplier(() -> {
            String body = clientFor(baseUrl, secret)
                    .get()
                    .uri("/queue/item/{queueId}/api/json", queueId)
                    .retrieve()
                    .body(String.class);

            JsonNode root = jsonMapper.readTree(body != null ? body : "{}");
            boolean cancelled = root.path("cancelled").asBoolean(false);
            JsonNode executable = root.path("executable");
            Integer buildNumber = executable.hasNonNull("number") ? executable.get("number").asInt() : null;
            String buildUrl = executable.hasNonNull("url") ? executable.get("url").asString() : null;
            return new QueueItemStatus(cancelled, buildNumber, buildUrl);
        });
    }

    @Retryable(includes = {HttpServerErrorException.class, ResourceAccessException.class}, maxRetries = 1, delay = 250)
    public BuildInfo getBuildInfo(String baseUrl, String secret, String jobName, int buildNumber) {
        return circuitBreaker.executeSupplier(() -> {
            String body = clientFor(baseUrl, secret)
                    .get()
                    .uri("/job/{jobName}/{buildNumber}/api/json", jobName, buildNumber)
                    .retrieve()
                    .body(String.class);

            JsonNode root = jsonMapper.readTree(body != null ? body : "{}");
            boolean building = root.path("building").asBoolean(false);
            String result = root.hasNonNull("result") ? root.get("result").asString() : null;
            long duration = root.path("duration").asLong(0L);
            String url = root.hasNonNull("url") ? root.get("url").asString() : null;
            return new BuildInfo(building, result, duration, url);
        });
    }

    public ProgressiveLogChunk getProgressiveConsoleLog(
            String baseUrl,
            String secret,
            String jobName,
            int buildNumber,
            long startOffset
    ) {
        return circuitBreaker.executeSupplier(() -> {
            ResponseEntity<String> response = clientFor(baseUrl, secret)
                    .get()
                    .uri("/job/{jobName}/{buildNumber}/logText/progressiveText?start={start}",
                            jobName, buildNumber, startOffset)
                    .retrieve()
                    .toEntity(String.class);

            String text = response.getBody() != null ? response.getBody() : "";
            String textSizeHeader = response.getHeaders().getFirst("X-Text-Size");
            long nextOffset = startOffset + text.getBytes(StandardCharsets.UTF_8).length;
            if (textSizeHeader != null) {
                try {
                    nextOffset = Long.parseLong(textSizeHeader.trim());
                } catch (NumberFormatException ignored) {
                    // keep computed offset
                }
            }
            boolean hasMore = "true".equalsIgnoreCase(response.getHeaders().getFirst("X-More-Data"));
            return new ProgressiveLogChunk(text, nextOffset, hasMore);
        });
    }

    public String fetchFullConsoleLog(String baseUrl, String secret, String jobName, int buildNumber) {
        StringBuilder full = new StringBuilder();
        long offset = 0;
        for (int i = 0; i < 100; i++) {
            ProgressiveLogChunk chunk = getProgressiveConsoleLog(baseUrl, secret, jobName, buildNumber, offset);
            full.append(chunk.text());
            if (!chunk.hasMoreData() || chunk.nextOffset() <= offset) {
                break;
            }
            offset = chunk.nextOffset();
        }
        return full.toString();
    }

    private RestClient clientFor(String baseUrl, String secret) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(15));

        RestClient.Builder builder = RestClient.builder()
                .baseUrl(baseUrl.replaceAll("/+$", ""))
                .requestFactory(factory);

        if (secret.contains(":")) {
            String encoded = Base64.getEncoder().encodeToString(secret.getBytes(StandardCharsets.UTF_8));
            builder.defaultHeader(HttpHeaders.AUTHORIZATION, "Basic " + encoded);
        } else {
            builder.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + secret);
        }
        return builder.build();
    }
}
