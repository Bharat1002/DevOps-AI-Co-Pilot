package com.copilot.common.idempotency;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface IdempotencyKeyRepository extends JpaRepository<IdempotencyKeyEntity, UUID> {

    Optional<IdempotencyKeyEntity> findByWorkspaceIdAndEndpointAndIdempotencyKey(
            UUID workspaceId,
            String endpoint,
            String idempotencyKey
    );
}
