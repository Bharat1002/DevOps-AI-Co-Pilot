package com.copilot.integration;

import com.copilot.audit.AuditService;
import com.copilot.common.crypto.SecretVaultService;
import com.copilot.common.error.ApiException;
import com.copilot.common.util.UuidV7;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class IntegrationService {

    public record IntegrationView(
            UUID id,
            UUID workspaceId,
            IntegrationProvider provider,
            String name,
            String baseUrl,
            boolean hasSecret,
            boolean hasWebhookSecret,
            int keyVersion,
            String status,
            Instant createdAt
    ) {}

    public record IntegrationTestResult(
            UUID integrationId,
            IntegrationProvider provider,
            boolean reachable,
            String message
    ) {}

    private final IntegrationRepository integrationRepository;
    private final SecretVaultService secretVaultService;
    private final SsrfGuard ssrfGuard;
    private final GitHubClientService gitHubClientService;
    private final AuditService auditService;

    public IntegrationService(
            IntegrationRepository integrationRepository,
            SecretVaultService secretVaultService,
            SsrfGuard ssrfGuard,
            GitHubClientService gitHubClientService,
            AuditService auditService
    ) {
        this.integrationRepository = integrationRepository;
        this.secretVaultService = secretVaultService;
        this.ssrfGuard = ssrfGuard;
        this.gitHubClientService = gitHubClientService;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<IntegrationView> list(UUID workspaceId) {
        return integrationRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId).stream()
                .map(this::toView)
                .toList();
    }

    @Transactional
    public IntegrationView create(
            UUID workspaceId,
            UUID actorUserId,
            IntegrationProvider provider,
            String name,
            String baseUrl,
            String secret,
            @Nullable String webhookSecret
    ) {
        String trimmedName = name.trim();
        if (integrationRepository.existsByWorkspaceIdAndNameIgnoreCase(workspaceId, trimmedName)) {
            throw ApiException.conflict("integration-name-exists", "Integration name already exists in workspace.");
        }

        URI normalizedUri = ssrfGuard.validateAndNormalize(baseUrl);
        String cleanBaseUrl = normalizedUri.toString().replaceAll("/+$", "");

        UUID integrationId = UuidV7.generate();
        SecretVaultService.EncryptedSecret encryptedSecret = secretVaultService.encrypt(workspaceId, integrationId, secret);

        byte[] encryptedWebhookSecret = null;
        byte[] webhookIv = null;
        if (webhookSecret != null && !webhookSecret.isBlank()) {
            SecretVaultService.EncryptedSecret encWh = secretVaultService.encrypt(workspaceId, integrationId, webhookSecret);
            encryptedWebhookSecret = encWh.ciphertext();
            webhookIv = encWh.iv();
        }

        IntegrationEntity saved = integrationRepository.save(new IntegrationEntity(
                integrationId,
                workspaceId,
                provider,
                trimmedName,
                cleanBaseUrl,
                encryptedSecret.ciphertext(),
                encryptedSecret.iv(),
                encryptedSecret.keyVersion(),
                encryptedWebhookSecret,
                webhookIv
        ));

        auditService.record(
                workspaceId,
                actorUserId,
                "INTEGRATION_CREATED",
                "INTEGRATION",
                saved.getId().toString(),
                AuditService.OUTCOME_SUCCESS,
                Map.of("provider", provider.name(), "name", saved.getName(), "baseUrl", cleanBaseUrl)
        );

        return toView(saved);
    }

    @Transactional
    public IntegrationTestResult testConnection(UUID workspaceId, UUID integrationId, UUID actorUserId) {
        IntegrationEntity entity = integrationRepository.findByIdAndWorkspaceId(integrationId, workspaceId)
                .orElseThrow(() -> ApiException.notFound("Integration not found."));

        ssrfGuard.validateAndNormalize(entity.getBaseUrl());
        String plaintextSecret = decryptSecret(entity);

        try {
            if (entity.getProvider() == IntegrationProvider.GITHUB) {
                var user = gitHubClientService.verifyToken(entity.getBaseUrl(), plaintextSecret);
                entity.setStatus("ACTIVE");
                integrationRepository.save(entity);
                return new IntegrationTestResult(entity.getId(), entity.getProvider(), true, "Connected as " + user.login());
            } else {
                probeJenkins(entity.getBaseUrl(), plaintextSecret);
                entity.setStatus("ACTIVE");
                integrationRepository.save(entity);
                return new IntegrationTestResult(entity.getId(), entity.getProvider(), true, "Jenkins API reachable");
            }
        } catch (Exception ex) {
            entity.setStatus("ERROR");
            integrationRepository.save(entity);
            auditService.record(
                    workspaceId,
                    actorUserId,
                    "INTEGRATION_TEST_FAILED",
                    "INTEGRATION",
                    entity.getId().toString(),
                    AuditService.OUTCOME_FAILURE,
                    Map.of("provider", entity.getProvider().name())
            );
            return new IntegrationTestResult(entity.getId(), entity.getProvider(), false, "Connection failed: " + ex.getMessage());
        }
    }

    @Transactional
    public void delete(UUID workspaceId, UUID integrationId, UUID actorUserId) {
        IntegrationEntity entity = integrationRepository.findByIdAndWorkspaceId(integrationId, workspaceId)
                .orElseThrow(() -> ApiException.notFound("Integration not found."));
        integrationRepository.delete(entity);
        auditService.record(
                workspaceId,
                actorUserId,
                "INTEGRATION_DELETED",
                "INTEGRATION",
                integrationId.toString(),
                AuditService.OUTCOME_SUCCESS,
                Map.of("provider", entity.getProvider().name(), "name", entity.getName())
        );
    }

    public String decryptSecret(IntegrationEntity entity) {
        return secretVaultService.decrypt(
                entity.getWorkspaceId(),
                entity.getId(),
                entity.getEncryptedSecret(),
                entity.getEncryptionIv(),
                entity.getKeyVersion()
        );
    }

    public @Nullable String decryptWebhookSecret(IntegrationEntity entity) {
        if (entity.getWebhookSecretEncrypted() == null || entity.getWebhookSecretIv() == null) {
            return null;
        }
        return secretVaultService.decrypt(
                entity.getWorkspaceId(),
                entity.getId(),
                entity.getWebhookSecretEncrypted(),
                entity.getWebhookSecretIv(),
                entity.getKeyVersion()
        );
    }

    private void probeJenkins(String baseUrl, String secret) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(10));

        RestClient.Builder builder = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory);
        if (secret.contains(":")) {
            String basic = Base64.getEncoder().encodeToString(secret.getBytes(StandardCharsets.UTF_8));
            builder.defaultHeader(HttpHeaders.AUTHORIZATION, "Basic " + basic);
        } else {
            builder.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + secret);
        }
        builder.build().get().uri("/api/json").retrieve().toBodilessEntity();
    }

    private IntegrationView toView(IntegrationEntity entity) {
        return new IntegrationView(
                entity.getId(),
                entity.getWorkspaceId(),
                entity.getProvider(),
                entity.getName(),
                entity.getBaseUrl(),
                true,
                entity.getWebhookSecretEncrypted() != null,
                entity.getKeyVersion(),
                entity.getStatus(),
                entity.getCreatedAt()
        );
    }
}
