package com.sabya.taskorch.persistence;

import java.time.Instant;


public record ExecutionRecord(
    String namespace,
    String workflowId,
    String runId,
    String workflowType,
    String taskQueue,
    String status,
    Instant startTime,
    Instant closeTime,
    long lastProcessedEventId,
    byte[] mutableState
) {}
