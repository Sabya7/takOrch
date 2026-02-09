package com.sabya.taskorch.history;

import com.sabya.taskorch.api.dto.CommandDto;
import com.sabya.taskorch.common.*;
import com.sabya.taskorch.persistence.*;

import java.time.Instant;
import java.util.List;


public class HistoryService {

    private final ExecutionStore executionStore;
    private final HistoryStore historyStore;
    private final TaskQueueStore taskQueueStore;
    private final int numShards;

    public HistoryService(ExecutionStore executionStore, HistoryStore historyStore,
                          TaskQueueStore taskQueueStore, int numShards) {
        this.executionStore = executionStore;
        this.historyStore = historyStore;
        this.taskQueueStore = taskQueueStore;
        this.numShards = numShards;
    }

    
    public RunId startWorkflow(Namespace namespace, WorkflowId workflowId, String workflowType,
                               TaskQueue taskQueue, Payload input, WorkflowIdReusePolicy reusePolicy) {
        var latest = executionStore.findLatestByWorkflowId(namespace.getValue(), workflowId.getValue());
        if (latest.isPresent()) {
            var r = latest.get();
            if ("RUNNING".equals(r.status())) {
                throw new IllegalStateException("Workflow already running: " + workflowId);
            }
            boolean completed = true;
            if (reusePolicy == WorkflowIdReusePolicy.REJECT_DUPLICATE) {
                throw new IllegalStateException("Workflow already completed: " + workflowId);
            }
            if (reusePolicy == WorkflowIdReusePolicy.ALLOW_DUPLICATE_FAILED_ONLY) {
                boolean failed = "FAILED".equals(r.status()) || "CANCELED".equals(r.status())
                    || "TERMINATED".equals(r.status()) || "TIMED_OUT".equals(r.status());
                if (!failed) {
                    throw new IllegalStateException("Workflow already completed successfully: " + workflowId);
                }
            }
        }

        RunId runId = RunId.generate();
        Instant now = Instant.now();

        ExecutionRecord exec = new ExecutionRecord(
            namespace.getValue(), workflowId.getValue(), runId.getValue().toString(),
            workflowType, taskQueue.getValue(), WorkflowStatus.RUNNING.name(),
            now, null, 0L, new byte[0]
        );
        executionStore.save(exec);

        long eventId = historyStore.getNextEventId(namespace.getValue(), workflowId.getValue(), runId.getValue().toString());
        HistoryEventRecord started = new HistoryEventRecord(
            namespace.getValue(), workflowId.getValue(), runId.getValue().toString(),
            eventId, EventType.WORKFLOW_EXECUTION_STARTED.name(),
            input != null ? input.getData() : new byte[0], now
        );
        historyStore.append(started);

        long taskEventId = eventId + 1;
        historyStore.append(new HistoryEventRecord(
            namespace.getValue(), workflowId.getValue(), runId.getValue().toString(),
            taskEventId, EventType.WORKFLOW_TASK_SCHEDULED.name(), new byte[0], now
        ));

        String taskToken = runId.getValue().toString() + ":" + taskEventId;
        taskQueueStore.addWorkflowTask(namespace.getValue(), taskQueue.getValue(),
            new WorkflowTaskEnvelope(namespace.getValue(), workflowId.getValue(), runId.getValue().toString(),
                0L, taskEventId, taskToken));

        return runId;
    }

    
    public void recordWorkflowTaskStarted(Namespace namespace, WorkflowId workflowId, RunId runId, long startedEventId) {
        historyStore.append(new HistoryEventRecord(
            namespace.getValue(), workflowId.getValue(), runId.getValue().toString(),
            historyStore.getNextEventId(namespace.getValue(), workflowId.getValue(), runId.getValue().toString()),
            EventType.WORKFLOW_TASK_STARTED.name(), new byte[0], Instant.now()
        ));
    }

    
    public void respondWorkflowTaskCompleted(Namespace namespace, WorkflowId workflowId, RunId runId,
                                            long taskTokenSequence, List<CommandDto> commands,
                                            java.util.function.Function<CommandDto, byte[]> commandPayload) {
        var runKey = namespace.getValue() + ":" + workflowId.getValue() + ":" + runId.getValue();
        var exec = executionStore.findByRunId(namespace.getValue(), workflowId.getValue(), runId.getValue().toString())
            .orElseThrow(() -> new IllegalStateException("Execution not found: " + runKey));

        if (!"RUNNING".equals(exec.status())) {
            return;
        }

        long nextId = historyStore.getNextEventId(namespace.getValue(), workflowId.getValue(), runId.getValue().toString());
        Instant now = Instant.now();
        String taskQueue = exec.taskQueue();

        for (CommandDto cmd : commands) {
            if (CommandDto.COMPLETE_WORKFLOW.equals(cmd.commandType())) {
                historyStore.append(new HistoryEventRecord(
                    exec.namespace(), exec.workflowId(), exec.runId(), nextId++,
                    EventType.WORKFLOW_TASK_COMPLETED.name(), new byte[0], now
                ));
                historyStore.append(new HistoryEventRecord(
                    exec.namespace(), exec.workflowId(), exec.runId(), nextId++,
                    EventType.WORKFLOW_EXECUTION_COMPLETED.name(), cmd.payload() != null ? cmd.payload() : new byte[0], now
                ));
                executionStore.save(new ExecutionRecord(
                    exec.namespace(), exec.workflowId(), exec.runId(), exec.workflowType(), exec.taskQueue(),
                    WorkflowStatus.COMPLETED.name(), exec.startTime(), now, exec.lastProcessedEventId(), exec.mutableState()
                ));
                return;
            }
            if (CommandDto.SCHEDULE_ACTIVITY.equals(cmd.commandType())) {
                historyStore.append(new HistoryEventRecord(
                    exec.namespace(), exec.workflowId(), exec.runId(), nextId++,
                    EventType.WORKFLOW_TASK_COMPLETED.name(), new byte[0], now
                ));
                byte[] payload = commandPayload != null ? commandPayload.apply(cmd) : (cmd.payload() != null ? cmd.payload() : new byte[0]);
                String activityId = "act-" + nextId;
                historyStore.append(new HistoryEventRecord(
                    exec.namespace(), exec.workflowId(), exec.runId(), nextId++,
                    EventType.ACTIVITY_TASK_SCHEDULED.name(), payload, now
                ));
                String actTaskToken = exec.namespace() + "|" + exec.workflowId() + "|" + exec.runId() + "|" + activityId + "|1";
                taskQueueStore.addActivityTask(exec.namespace(), taskQueue, new ActivityTaskEnvelope(
                    actTaskToken, exec.namespace(), exec.workflowId(), exec.runId(),
                    activityId, "Activity", payload, 1
                ));
                executionStore.save(new ExecutionRecord(
                    exec.namespace(), exec.workflowId(), exec.runId(), exec.workflowType(), exec.taskQueue(),
                    exec.status(), exec.startTime(), exec.closeTime(), nextId - 1, exec.mutableState()
                ));

                long wfTaskId = nextId++;
                historyStore.append(new HistoryEventRecord(
                    exec.namespace(), exec.workflowId(), exec.runId(), wfTaskId,
                    EventType.WORKFLOW_TASK_SCHEDULED.name(), new byte[0], now
                ));
                taskQueueStore.addWorkflowTask(exec.namespace(), taskQueue,
                    new WorkflowTaskEnvelope(exec.namespace(), exec.workflowId(), exec.runId(), nextId - 2, wfTaskId, exec.runId() + ":" + wfTaskId));
                return;
            }
        }


        historyStore.append(new HistoryEventRecord(
            exec.namespace(), exec.workflowId(), exec.runId(), nextId++,
            EventType.WORKFLOW_TASK_COMPLETED.name(), new byte[0], now
        ));
        executionStore.save(new ExecutionRecord(
            exec.namespace(), exec.workflowId(), exec.runId(), exec.workflowType(), exec.taskQueue(),
            exec.status(), exec.startTime(), exec.closeTime(), nextId - 1, exec.mutableState()
        ));
        long wfTaskId = nextId;
        historyStore.append(new HistoryEventRecord(
            exec.namespace(), exec.workflowId(), exec.runId(), wfTaskId,
            EventType.WORKFLOW_TASK_SCHEDULED.name(), new byte[0], now
        ));
        taskQueueStore.addWorkflowTask(exec.namespace(), taskQueue,
            new WorkflowTaskEnvelope(exec.namespace(), exec.workflowId(), exec.runId(), nextId - 1, wfTaskId, exec.runId() + ":" + wfTaskId));
    }

    
    public void respondActivityTaskCompleted(String taskToken, byte[] result) {

        String[] parts = taskToken.split("\\|", 5);
        if (parts.length < 5) return;
        String ns = parts[0];
        String wfId = parts[1];
        String rId = parts[2];
        var exec = executionStore.findByRunId(ns, wfId, rId).orElse(null);
        if (exec == null || !"RUNNING".equals(exec.status())) return;
        long nextId = historyStore.getNextEventId(ns, wfId, rId);
        Instant now = Instant.now();
        historyStore.append(new HistoryEventRecord(ns, wfId, rId, nextId++, EventType.ACTIVITY_TASK_COMPLETED.name(), result != null ? result : new byte[0], now));
        historyStore.append(new HistoryEventRecord(ns, wfId, rId, nextId, EventType.WORKFLOW_TASK_SCHEDULED.name(), new byte[0], now));
        taskQueueStore.addWorkflowTask(ns, exec.taskQueue(),
            new WorkflowTaskEnvelope(ns, wfId, rId, nextId - 1, nextId, rId + ":" + nextId));
    }

    public ExecutionStore getExecutionStore() { return executionStore; }
    public HistoryStore getHistoryStore() { return historyStore; }
    public TaskQueueStore getTaskQueueStore() { return taskQueueStore; }
}
