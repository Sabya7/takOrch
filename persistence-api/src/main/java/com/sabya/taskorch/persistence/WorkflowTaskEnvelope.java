package com.sabya.taskorch.persistence;


public record WorkflowTaskEnvelope(
    String namespace,
    String workflowId,
    String runId,
    long previousStartedEventId,
    long startedEventId,
    String taskToken
) {}
