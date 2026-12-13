package com.copilot.outbox;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface OutboxEventRepository extends JpaRepository<OutboxEventEntity, UUID> {

    @Query(
            value = """
                    SELECT *
                    FROM outbox_events
                    WHERE status IN ('PENDING', 'RETRY_SCHEDULED')
                      AND next_attempt_at <= :now
                    ORDER BY created_at ASC
                    LIMIT :batchSize
                    FOR UPDATE SKIP LOCKED
                    """,
            nativeQuery = true
    )
    List<OutboxEventEntity> claimDueBatch(@Param("now") Instant now, @Param("batchSize") int batchSize);

    @Modifying
    @Query("""
            UPDATE OutboxEventEntity e
            SET e.status = com.copilot.outbox.OutboxStatus.RETRY_SCHEDULED,
                e.lockedBy = null,
                e.lockedAt = null,
                e.nextAttemptAt = :now,
                e.lastError = 'Stale processing lock reclaimed by sweeper'
            WHERE e.status = com.copilot.outbox.OutboxStatus.PROCESSING
              AND e.lockedAt < :cutoff
            """)
    int sweepStaleLocks(@Param("cutoff") Instant cutoff, @Param("now") Instant now);

    long countByStatusIn(Collection<OutboxStatus> statuses);

    List<OutboxEventEntity> findByAggregateIdOrderByCreatedAtAsc(UUID aggregateId);
}
