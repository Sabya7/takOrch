package com.sabya.taskorch.api.dto;

import java.util.List;


public record WorkflowTask(
    String taskToken,
    String namespace,
    String workflowId,
    String runId,
    long previousStartedEventId,
    long startedEventId,
    List<HistoryEventDto> history
) {}
