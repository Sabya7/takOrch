package com.sabya.taskorch.persistence.memory;

import com.sabya.taskorch.persistence.HistoryEventRecord;
import com.sabya.taskorch.persistence.HistoryStore;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;


public class InMemoryHistoryStore implements HistoryStore {

    private final Map<String, List<HistoryEventRecord>> byRun = new ConcurrentHashMap<>();

    private static String key(String namespace, String workflowId, String runId) {
        return namespace + ":" + workflowId + ":" + runId;
    }

    @Override
    public void append(HistoryEventRecord event) {
        byRun.computeIfAbsent(key(event.namespace(), event.workflowId(), event.runId()), k -> new ArrayList<>())
            .add(event);
    }

    @Override
    public List<HistoryEventRecord> getHistory(String namespace, String workflowId, String runId) {
        List<HistoryEventRecord> list = byRun.get(key(namespace, workflowId, runId));
        return list == null ? List.of() : new ArrayList<>(list);
    }

    @Override
    public long getNextEventId(String namespace, String workflowId, String runId) {
        List<HistoryEventRecord> list = byRun.get(key(namespace, workflowId, runId));
        return list == null ? 1L : list.size() + 1L;
    }
}
