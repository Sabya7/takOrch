package com.sabya.taskorch.persistence;

import java.util.Optional;


public interface ExecutionStore {

    void save(ExecutionRecord record);

    Optional<ExecutionRecord> findByRunId(String namespace, String workflowId, String runId);

    
    Optional<ExecutionRecord> findLatestByWorkflowId(String namespace, String workflowId);
}
