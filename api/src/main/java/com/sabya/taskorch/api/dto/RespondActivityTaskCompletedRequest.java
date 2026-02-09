package com.sabya.taskorch.api.dto;


public record RespondActivityTaskCompletedRequest(
    String taskToken,
    byte[] result
) {}
