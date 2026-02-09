package com.sabya.taskorch.persistence;


public interface TaskQueueStore {

    void addWorkflowTask(String namespace, String taskQueue, WorkflowTaskEnvelope task);

    void addActivityTask(String namespace, String taskQueue, ActivityTaskEnvelope task);

    
    WorkflowTaskEnvelope pollWorkflowTask(String namespace, String taskQueue, long timeoutMs);

    ActivityTaskEnvelope pollActivityTask(String namespace, String taskQueue, long timeoutMs);
}
