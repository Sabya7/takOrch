package com.sabya.taskorch.persistence;

import java.util.List;


public interface HistoryStore {

    void append(HistoryEventRecord event);

    List<HistoryEventRecord> getHistory(String namespace, String workflowId, String runId);

    
    long getNextEventId(String namespace, String workflowId, String runId);
}
