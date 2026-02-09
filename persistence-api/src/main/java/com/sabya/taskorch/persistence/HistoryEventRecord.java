package com.sabya.taskorch.persistence;

import java.time.Instant;


public record HistoryEventRecord(
    String namespace,
    String workflowId,
    String runId,
    long eventId,
    String eventType,
    byte[] payload,
    Instant createdAt
) {}
