package com.sabya.taskorch.api.dto;


public record ActivityTask(
    String taskToken,
    String namespace,
    String workflowId,
    String runId,
    String activityId,
    String activityType,
    byte[] input,
    int attempt
) {}
