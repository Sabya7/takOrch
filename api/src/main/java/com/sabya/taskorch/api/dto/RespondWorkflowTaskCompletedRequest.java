package com.sabya.taskorch.api.dto;

import java.util.List;


public record RespondWorkflowTaskCompletedRequest(
    String namespace,
    String workflowId,
    String runId,
    long taskTokenOrSequence,
    List<CommandDto> commands
) {}
