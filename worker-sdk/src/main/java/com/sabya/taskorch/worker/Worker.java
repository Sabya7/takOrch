package com.sabya.taskorch.worker;

import com.sabya.taskorch.api.dto.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;


public class Worker {

    private final String baseUrl;
    private final HttpClient httpClient;

    public Worker(String baseUrl) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    
    public WorkflowTask pollWorkflowTask(String namespace, String taskQueue, long timeoutSeconds) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
            .uri(URI.create(baseUrl + "/api/v1/namespaces/" + namespace + "/task-queues/" + taskQueue + "/workflow-tasks/poll?longPollTimeoutSeconds=" + timeoutSeconds))
            .timeout(Duration.ofSeconds(timeoutSeconds + 5))
            .POST(HttpRequest.BodyPublishers.noBody())
            .build();
        HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (res.statusCode() == 204) return null;
        if (res.statusCode() != 200) throw new RuntimeException("Poll failed: " + res.statusCode());

        return parseWorkflowTask(res.body());
    }

    
    public void respondWorkflowTaskCompleted(String namespace, String workflowId, String runId,
                                             long taskTokenOrSequence, List<CommandDto> commands) throws Exception {
        String json = String.format(
            "{\"namespace\":\"%s\",\"workflowId\":\"%s\",\"runId\":\"%s\",\"taskTokenOrSequence\":%d,\"commands\":[]}",
            escape(namespace), escape(workflowId), escape(runId), taskTokenOrSequence
        );
        if (commands != null && !commands.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (CommandDto c : commands) {
                if (sb.length() > 0) sb.append(",");
                sb.append("{\"commandType\":\"").append(escape(c.commandType())).append("\",\"payload\":");
                sb.append(c.payload() != null ? "\"" + java.util.Base64.getEncoder().encodeToString(c.payload()) + "\"" : "null");
                sb.append("}");
            }
            json = json.replace("\"commands\":[]", "\"commands\":[" + sb + "]");
        }
        HttpRequest req = HttpRequest.newBuilder()
            .uri(URI.create(baseUrl + "/api/v1/namespaces/" + namespace + "/workflows/" + workflowId + "/runs/" + runId + "/workflow-task/completed"))
            .header("Content-Type", "application/json")
            .timeout(Duration.ofSeconds(30))
            .POST(HttpRequest.BodyPublishers.ofString(json))
            .build();
        HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (res.statusCode() != 200) throw new RuntimeException("Respond failed: " + res.statusCode() + " " + res.body());
    }

    
    public ActivityTask pollActivityTask(String namespace, String taskQueue) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
            .uri(URI.create(baseUrl + "/api/v1/namespaces/" + namespace + "/task-queues/" + taskQueue + "/activity-tasks/poll"))
            .timeout(Duration.ofSeconds(30))
            .POST(HttpRequest.BodyPublishers.noBody())
            .build();
        HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (res.statusCode() == 204) return null;
        if (res.statusCode() != 200) throw new RuntimeException("Poll activity failed: " + res.statusCode());
        return parseActivityTask(res.body());
    }

    
    public void respondActivityTaskCompleted(String taskToken, byte[] result) throws Exception {
        String payload = result != null ? "\"" + java.util.Base64.getEncoder().encodeToString(result) + "\"" : "null";
        String json = "{\"taskToken\":\"" + escape(taskToken) + "\",\"result\":" + payload + "}";
        HttpRequest req = HttpRequest.newBuilder()
            .uri(URI.create(baseUrl + "/api/v1/activity-tasks/completed"))
            .header("Content-Type", "application/json")
            .timeout(Duration.ofSeconds(30))
            .POST(HttpRequest.BodyPublishers.ofString(json))
            .build();
        HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (res.statusCode() != 200) throw new RuntimeException("Activity completed failed: " + res.statusCode());
    }

    private static String escape(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static WorkflowTask parseWorkflowTask(String json) {
        String taskToken = extractString(json, "taskToken");
        String namespace = extractString(json, "namespace");
        String workflowId = extractString(json, "workflowId");
        String runId = extractString(json, "runId");
        long prev = Long.parseLong(extractNumber(json, "previousStartedEventId"));
        long started = Long.parseLong(extractNumber(json, "startedEventId"));
        return new WorkflowTask(taskToken, namespace, workflowId, runId, prev, started, List.of());
    }

    private static ActivityTask parseActivityTask(String json) {
        String taskToken = extractString(json, "taskToken");
        String namespace = extractString(json, "namespace");
        String workflowId = extractString(json, "workflowId");
        String runId = extractString(json, "runId");
        String activityId = extractString(json, "activityId");
        String activityType = extractString(json, "activityType");
        int attempt = Integer.parseInt(extractNumber(json, "attempt"));
        return new ActivityTask(taskToken, namespace, workflowId, runId, activityId, activityType, new byte[0], attempt);
    }

    private static String extractString(String json, String key) {
        int i = json.indexOf("\"" + key + "\"");
        if (i < 0) return "";
        i = json.indexOf(":", i) + 1;
        int start = json.indexOf("\"", i) + 1;
        int end = json.indexOf("\"", start);
        return end > start ? json.substring(start, end) : "";
    }

    private static String extractNumber(String json, String key) {
        int i = json.indexOf("\"" + key + "\"");
        if (i < 0) return "0";
        i = json.indexOf(":", i) + 1;
        StringBuilder sb = new StringBuilder();
        while (i < json.length()) {
            char c = json.charAt(i++);
            if (Character.isDigit(c) || c == '-') sb.append(c);
            else if (sb.length() > 0) break;
        }
        return sb.length() > 0 ? sb.toString() : "0";
    }
}
