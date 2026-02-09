package com.sabya.taskorch.api.dto;


public record PollWorkflowTaskRequest(
    String namespace,
    String taskQueue,
    String identity,
    long longPollTimeoutSeconds
) {}
