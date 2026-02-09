package com.sabya.taskorch.persistence;


public record ActivityTaskEnvelope(
    String taskToken,
    String namespace,
    String workflowId,
    String runId,
    String activityId,
    String activityType,
    byte[] input,
    int attempt
) {}
