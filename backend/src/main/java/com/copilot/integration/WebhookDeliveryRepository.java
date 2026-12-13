package com.copilot.integration;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface WebhookDeliveryRepository extends JpaRepository<WebhookDeliveryEntity, UUID> {

    boolean existsByProviderAndDeliveryId(IntegrationProvider provider, String deliveryId);

    Optional<WebhookDeliveryEntity> findByProviderAndDeliveryId(IntegrationProvider provider, String deliveryId);
}
