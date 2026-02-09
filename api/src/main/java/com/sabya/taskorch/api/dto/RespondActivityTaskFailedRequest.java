package com.sabya.taskorch.api.dto;


public record RespondActivityTaskFailedRequest(
    String taskToken,
    String reason,
    boolean nonRetryable
) {}
