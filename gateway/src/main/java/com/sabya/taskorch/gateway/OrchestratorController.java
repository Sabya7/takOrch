package com.sabya.taskorch.gateway;

import com.sabya.taskorch.api.dto.*;
import com.sabya.taskorch.common.*;
import com.sabya.taskorch.history.HistoryService;
import com.sabya.taskorch.matching.MatchingService;
import com.sabya.taskorch.persistence.HistoryEventRecord;
import com.sabya.taskorch.persistence.WorkflowTaskEnvelope;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.stream.Collectors;


@RestController
@RequestMapping("/api/v1")
public class OrchestratorController {

    private final HistoryService historyService;
    private final MatchingService matchingService;

    public OrchestratorController(HistoryService historyService, MatchingService matchingService) {
        this.historyService = historyService;
        this.matchingService = matchingService;
    }

    @PostMapping("/namespaces/{namespace}/workflows")
    public ResponseEntity<StartWorkflowResponse> startWorkflow(
            @PathVariable String namespace,
            @RequestBody StartWorkflowRequest req) {
        Namespace ns = new Namespace(req.namespace() != null ? req.namespace() : namespace);
        WorkflowId wfId = new WorkflowId(req.workflowId());
        TaskQueue tq = new TaskQueue(req.taskQueue());
        WorkflowIdReusePolicy policy = req.workflowIdReusePolicy() == null || req.workflowIdReusePolicy().isEmpty()
            ? WorkflowIdReusePolicy.ALLOW_DUPLICATE
            : WorkflowIdReusePolicy.valueOf(req.workflowIdReusePolicy());
        Payload input = req.input() != null ? new Payload(req.input()) : null;
        RunId runId = historyService.startWorkflow(ns, wfId, req.workflowType(), tq, input, policy);
        return ResponseEntity.ok(new StartWorkflowResponse(runId.getValue().toString()));
    }

    @PostMapping("/namespaces/{namespace}/task-queues/{taskQueue}/workflow-tasks/poll")
    public ResponseEntity<WorkflowTask> pollWorkflowTask(
            @PathVariable String namespace,
            @PathVariable String taskQueue,
            @RequestParam(required = false) String identity,
            @RequestParam(required = false, defaultValue = "20") long longPollTimeoutSeconds) {
        PollWorkflowTaskRequest req = new PollWorkflowTaskRequest(namespace, taskQueue, identity != null ? identity : "worker", longPollTimeoutSeconds);
        WorkflowTaskEnvelope env = matchingService.pollWorkflowTaskEnvelope(req);
        if (env == null) {
            return ResponseEntity.noContent().build();
        }
        List<HistoryEventRecord> events = historyService.getHistoryStore().getHistory(env.namespace(), env.workflowId(), env.runId());
        List<HistoryEventDto> history = events.stream()
            .map(e -> new HistoryEventDto(e.eventId(), e.eventType(), e.payload()))
            .collect(Collectors.toList());
        WorkflowTask task = new WorkflowTask(env.taskToken(), env.namespace(), env.workflowId(), env.runId(),
            env.previousStartedEventId(), env.startedEventId(), history);
        return ResponseEntity.ok(task);
    }

    @PostMapping("/namespaces/{namespace}/workflows/{workflowId}/runs/{runId}/workflow-task/completed")
    public ResponseEntity<Void> respondWorkflowTaskCompleted(
            @PathVariable String namespace,
            @PathVariable String workflowId,
            @PathVariable String runId,
            @RequestBody RespondWorkflowTaskCompletedRequest req) {
        historyService.respondWorkflowTaskCompleted(
            new Namespace(namespace),
            new WorkflowId(workflowId),
            new RunId(java.util.UUID.fromString(runId)),
            req.taskTokenOrSequence(),
            req.commands() != null ? req.commands() : List.of(),
            cmd -> cmd.payload()
        );
        return ResponseEntity.ok().build();
    }

    @PostMapping("/namespaces/{namespace}/task-queues/{taskQueue}/activity-tasks/poll")
    public ResponseEntity<ActivityTask> pollActivityTask(
            @PathVariable String namespace,
            @PathVariable String taskQueue,
            @RequestParam(required = false) String identity) {
        PollActivityTaskRequest req = new PollActivityTaskRequest(namespace, taskQueue, identity != null ? identity : "worker");
        ActivityTask task = matchingService.pollActivityTask(req);
        return task == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(task);
    }

    @PostMapping("/activity-tasks/completed")
    public ResponseEntity<Void> respondActivityTaskCompleted(@RequestBody RespondActivityTaskCompletedRequest req) {
        historyService.respondActivityTaskCompleted(req.taskToken(), req.result());
        return ResponseEntity.ok().build();
    }

    @PostMapping("/activity-tasks/failed")
    public ResponseEntity<Void> respondActivityTaskFailed(@RequestBody RespondActivityTaskFailedRequest req) {

        return ResponseEntity.ok().build();
    }
}
