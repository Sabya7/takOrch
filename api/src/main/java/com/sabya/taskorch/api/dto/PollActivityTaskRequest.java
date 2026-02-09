package com.sabya.taskorch.api.dto;


public record PollActivityTaskRequest(
    String namespace,
    String taskQueue,
    String identity
) {}
