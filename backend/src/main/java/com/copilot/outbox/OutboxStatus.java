package com.copilot.outbox;

public enum OutboxStatus {
    PENDING,
    PROCESSING,
    PUBLISHED,
    RETRY_SCHEDULED,
    DEAD_LETTER
}
