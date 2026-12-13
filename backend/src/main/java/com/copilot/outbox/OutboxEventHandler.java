package com.copilot.outbox;

public interface OutboxEventHandler {

    String eventType();

    void handle(OutboxEventEntity event);
}
