package com.sabya.taskorch.matching;

import com.sabya.taskorch.api.dto.*;
import com.sabya.taskorch.persistence.*;


public class MatchingService {

    private final TaskQueueStore taskQueueStore;

    public MatchingService(TaskQueueStore taskQueueStore) {
        this.taskQueueStore = taskQueueStore;
    }

    
    public WorkflowTaskEnvelope pollWorkflowTaskEnvelope(PollWorkflowTaskRequest req) {
        long timeoutMs = req.longPollTimeoutSeconds() > 0 ? req.longPollTimeoutSeconds() * 1000L : 5000L;
        return taskQueueStore.pollWorkflowTask(req.namespace(), req.taskQueue(), timeoutMs);
    }

    public ActivityTask pollActivityTask(PollActivityTaskRequest req) {
        ActivityTaskEnvelope env = taskQueueStore.pollActivityTask(req.namespace(), req.taskQueue(), 5000L);
        if (env == null) return null;
        return new ActivityTask(
            env.taskToken(), env.namespace(), env.workflowId(), env.runId(),
            env.activityId(), env.activityType(), env.input(), env.attempt()
        );
    }

    
    public TaskQueueStore getTaskQueueStore() {
        return taskQueueStore;
    }
}
