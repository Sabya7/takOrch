package com.sabya.taskorch.persistence.memory;

import com.sabya.taskorch.persistence.ExecutionRecord;
import com.sabya.taskorch.persistence.ExecutionStore;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;


public class InMemoryExecutionStore implements ExecutionStore {

    private final Map<String, ExecutionRecord> byRunId = new ConcurrentHashMap<>();

    private static String key(String namespace, String workflowId, String runId) {
        return namespace + ":" + workflowId + ":" + runId;
    }

    @Override
    public void save(ExecutionRecord record) {
        byRunId.put(key(record.namespace(), record.workflowId(), record.runId()), record);
    }

    @Override
    public Optional<ExecutionRecord> findByRunId(String namespace, String workflowId, String runId) {
        return Optional.ofNullable(byRunId.get(key(namespace, workflowId, runId)));
    }

    @Override
    public Optional<ExecutionRecord> findLatestByWorkflowId(String namespace, String workflowId) {
        return byRunId.values().stream()
            .filter(r -> r.namespace().equals(namespace) && r.workflowId().equals(workflowId))
            .max((a, b) -> a.startTime().compareTo(b.startTime()));
    }
}
