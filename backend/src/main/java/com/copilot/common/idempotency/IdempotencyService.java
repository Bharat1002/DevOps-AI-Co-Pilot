package com.copilot.common.idempotency;

import com.copilot.common.error.ApiException;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

@Service
public class IdempotencyService {

    private static final Duration DEFAULT_TTL = Duration.ofHours(24);

    public record IdempotentOutcome<T>(
            int status,
            T body,
            boolean replayed
    ) {}

    private final IdempotencyKeyRepository repository;
    private final JsonMapper jsonMapper;

    public IdempotencyService(IdempotencyKeyRepository repository, JsonMapper jsonMapper) {
        this.repository = repository;
        this.jsonMapper = jsonMapper;
    }

    @Transactional
    public <T> IdempotentOutcome<T> execute(
            UUID workspaceId,
            @Nullable UUID actorUserId,
            @Nullable String idempotencyKey,
            String endpoint,
            Object requestPayload,
            int successStatus,
            Class<T> responseType,
            Supplier<T> action
    ) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return new IdempotentOutcome<>(successStatus, action.get(), false);
        }

        String trimmedKey = idempotencyKey.trim();
        if (trimmedKey.length() > 128) {
            throw ApiException.badRequest("invalid-idempotency-key", "Idempotency-Key must be at most 128 characters.");
        }

        String requestHash = hashPayload(requestPayload);
        Optional<IdempotencyKeyEntity> existingOpt = repository
                .findByWorkspaceIdAndEndpointAndIdempotencyKey(workspaceId, endpoint, trimmedKey);

        if (existingOpt.isPresent()) {
            IdempotencyKeyEntity existing = existingOpt.get();
            if (existing.getExpiresAt().isAfter(Instant.now())) {
                if (!existing.getRequestHash().equals(requestHash)) {
                    throw ApiException.conflict(
                            "idempotency-key-conflict",
                            "Idempotency-Key was already used with a different request payload."
                    );
                }
                T cached = jsonMapper.convertValue(existing.getResponseBody(), responseType);
                return new IdempotentOutcome<>(existing.getResponseStatus(), cached, true);
            }
            repository.delete(existing);
            repository.flush();
        }

        T result = action.get();
        Map<String, Object> bodyMap = jsonMapper.convertValue(result, new TypeReference<>() {});
        repository.save(new IdempotencyKeyEntity(
                workspaceId,
                actorUserId,
                trimmedKey,
                endpoint,
                requestHash,
                successStatus,
                bodyMap,
                Instant.now().plus(DEFAULT_TTL)
        ));

        return new IdempotentOutcome<>(successStatus, result, false);
    }

    private String hashPayload(Object payload) {
        try {
            String canonical = jsonMapper.writeValueAsString(payload);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashed);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
