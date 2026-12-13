package com.copilot.integration;

import com.copilot.common.util.UuidV7;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "webhook_deliveries")
public class WebhookDeliveryEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(name = "provider", nullable = false, length = 32)
    private IntegrationProvider provider;

    @Column(name = "delivery_id", nullable = false, length = 128)
    private String deliveryId;

    @Column(name = "event_type", nullable = false, length = 128)
    private String eventType;

    @Column(name = "signature_valid", nullable = false)
    private boolean signatureValid;

    @Column(name = "status", nullable = false, length = 32)
    private String status;

    @Column(name = "payload_hash", nullable = false, length = 64)
    private String payloadHash;

    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;

    protected WebhookDeliveryEntity() {}

    public WebhookDeliveryEntity(
            IntegrationProvider provider,
            String deliveryId,
            String eventType,
            boolean signatureValid,
            String status,
            String payloadHash
    ) {
        this.id = UuidV7.generate();
        this.provider = provider;
        this.deliveryId = deliveryId;
        this.eventType = eventType;
        this.signatureValid = signatureValid;
        this.status = status;
        this.payloadHash = payloadHash;
        this.receivedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public IntegrationProvider getProvider() {
        return provider;
    }

    public String getDeliveryId() {
        return deliveryId;
    }

    public String getEventType() {
        return eventType;
    }

    public boolean isSignatureValid() {
        return signatureValid;
    }

    public String getStatus() {
        return status;
    }

    public String getPayloadHash() {
        return payloadHash;
    }

    public Instant getReceivedAt() {
        return receivedAt;
    }
}
