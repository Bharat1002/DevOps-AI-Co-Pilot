package com.copilot.integration;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.resilience.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

import java.time.Duration;

/**
 * Declarative @HttpExchange GitHub REST client backed by RestClient,
 * Spring Framework 7 native @Retryable, and Resilience4j CircuitBreaker (ADR-011).
 */
@Service
public class GitHubClientService {

    public record GitHubUserResponse(
            long id,
            String login,
            @Nullable String name
    ) {}

    public record GitHubRepoResponse(
            long id,
            String name,
            String full_name,
            @Nullable String default_branch
    ) {}

    interface GitHubHttpExchange {
        @GetExchange("/user")
        GitHubUserResponse getAuthenticatedUser(@RequestHeader(HttpHeaders.AUTHORIZATION) String authorization);

        @GetExchange("/repos/{owner}/{repo}")
        GitHubRepoResponse getRepository(
                @PathVariable String owner,
                @PathVariable String repo,
                @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization
        );
    }

    private final CircuitBreaker circuitBreaker;

    public GitHubClientService(CircuitBreakerRegistry registry) {
        this.circuitBreaker = registry.circuitBreaker("github-api");
    }

    @Retryable(includes = RestClientException.class, maxRetries = 2, delay = 250)
    public GitHubUserResponse verifyToken(String baseUrl, String token) {
        return circuitBreaker.executeSupplier(() ->
                clientFor(baseUrl).getAuthenticatedUser("Bearer " + token));
    }

    @Retryable(includes = RestClientException.class, maxRetries = 2, delay = 250)
    public GitHubRepoResponse fetchRepository(String baseUrl, String token, String owner, String repo) {
        return circuitBreaker.executeSupplier(() ->
                clientFor(baseUrl).getRepository(owner, repo, "Bearer " + token));
    }

    private GitHubHttpExchange clientFor(String baseUrl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(10));

        RestClient restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .defaultHeader(HttpHeaders.ACCEPT, "application/vnd.github+json")
                .defaultHeader("X-GitHub-Api-Version", "2022-11-28")
                .build();

        HttpServiceProxyFactory proxyFactory = HttpServiceProxyFactory
                .builderFor(RestClientAdapter.create(restClient))
                .build();
        return proxyFactory.createClient(GitHubHttpExchange.class);
    }
}
