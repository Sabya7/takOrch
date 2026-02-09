package com.sabya.taskorch.api.dto;


public record StartWorkflowRequest(
    String namespace,
    String workflowId,
    String workflowType,
    String taskQueue,
    byte[] input,
    String workflowIdReusePolicy
) {}
