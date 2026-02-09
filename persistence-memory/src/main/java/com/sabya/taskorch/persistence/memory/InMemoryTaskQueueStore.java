package com.sabya.taskorch.persistence.memory;

import com.sabya.taskorch.persistence.ActivityTaskEnvelope;
import com.sabya.taskorch.persistence.TaskQueueStore;
import com.sabya.taskorch.persistence.WorkflowTaskEnvelope;

import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;


public class InMemoryTaskQueueStore implements TaskQueueStore {

    private final Map<String, BlockingQueue<WorkflowTaskEnvelope>> workflowQueues = new ConcurrentHashMap<>();
    private final Map<String, BlockingQueue<ActivityTaskEnvelope>> activityQueues = new ConcurrentHashMap<>();

    private static String key(String namespace, String taskQueue) {
        return namespace + ":" + taskQueue;
    }

    @Override
    public void addWorkflowTask(String namespace, String taskQueue, WorkflowTaskEnvelope task) {
        workflowQueues.computeIfAbsent(key(namespace, taskQueue), k -> new LinkedBlockingQueue<>()).add(task);
    }

    @Override
    public void addActivityTask(String namespace, String taskQueue, ActivityTaskEnvelope task) {
        activityQueues.computeIfAbsent(key(namespace, taskQueue), k -> new LinkedBlockingQueue<>()).add(task);
    }

    @Override
    public WorkflowTaskEnvelope pollWorkflowTask(String namespace, String taskQueue, long timeoutMs) {
        try {
            BlockingQueue<WorkflowTaskEnvelope> q = workflowQueues.computeIfAbsent(key(namespace, taskQueue), k -> new LinkedBlockingQueue<>());
            return timeoutMs <= 0 ? q.poll() : q.poll(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    @Override
    public ActivityTaskEnvelope pollActivityTask(String namespace, String taskQueue, long timeoutMs) {
        try {
            BlockingQueue<ActivityTaskEnvelope> q = activityQueues.computeIfAbsent(key(namespace, taskQueue), k -> new LinkedBlockingQueue<>());
            return timeoutMs <= 0 ? q.poll() : q.poll(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }
}
