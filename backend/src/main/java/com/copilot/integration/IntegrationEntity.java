package com.copilot.integration;

import com.copilot.common.util.UuidV7;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "integrations")
public class IntegrationEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private UUID workspaceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "provider", nullable = false, length = 32)
    private IntegrationProvider provider;

    @Column(name = "name", nullable = false, length = 120)
    private String name;

    @Column(name = "base_url", nullable = false, length = 512)
    private String baseUrl;

    @Column(name = "encrypted_secret", nullable = false)
    private byte[] encryptedSecret;

    @Column(name = "encryption_iv", nullable = false)
    private byte[] encryptionIv;

    @Column(name = "key_version", nullable = false)
    private int keyVersion;

    @Nullable
    @Column(name = "webhook_secret_encrypted")
    private byte[] webhookSecretEncrypted;

    @Nullable
    @Column(name = "webhook_secret_iv")
    private byte[] webhookSecretIv;

    @Column(name = "status", nullable = false, length = 32)
    private String status = "ACTIVE";

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected IntegrationEntity() {}

    public IntegrationEntity(
            UUID id,
            UUID workspaceId,
            IntegrationProvider provider,
            String name,
            String baseUrl,
            byte[] encryptedSecret,
            byte[] encryptionIv,
            int keyVersion,
            @Nullable byte[] webhookSecretEncrypted,
            @Nullable byte[] webhookSecretIv
    ) {
        this.id = id != null ? id : UuidV7.generate();
        this.workspaceId = workspaceId;
        this.provider = provider;
        this.name = name;
        this.baseUrl = baseUrl;
        this.encryptedSecret = encryptedSecret;
        this.encryptionIv = encryptionIv;
        this.keyVersion = keyVersion;
        this.webhookSecretEncrypted = webhookSecretEncrypted;
        this.webhookSecretIv = webhookSecretIv;
        this.status = "ACTIVE";
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getWorkspaceId() {
        return workspaceId;
    }

    public IntegrationProvider getProvider() {
        return provider;
    }

    public String getName() {
        return name;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public byte[] getEncryptedSecret() {
        return encryptedSecret;
    }

    public byte[] getEncryptionIv() {
        return encryptionIv;
    }

    public int getKeyVersion() {
        return keyVersion;
    }

    public @Nullable byte[] getWebhookSecretEncrypted() {
        return webhookSecretEncrypted;
    }

    public @Nullable byte[] getWebhookSecretIv() {
        return webhookSecretIv;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
