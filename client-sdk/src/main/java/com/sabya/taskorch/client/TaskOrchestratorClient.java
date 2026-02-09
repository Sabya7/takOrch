package com.sabya.taskorch.client;

import com.sabya.taskorch.api.dto.StartWorkflowRequest;
import com.sabya.taskorch.api.dto.StartWorkflowResponse;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;


public class TaskOrchestratorClient {

    private final String baseUrl;
    private final HttpClient httpClient;

    public TaskOrchestratorClient(String baseUrl) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    
    public StartWorkflowResponse startWorkflow(String namespace, String workflowId, String workflowType,
                                               String taskQueue, byte[] input) throws Exception {
        String json = String.format(
            "{\"namespace\":\"%s\",\"workflowId\":\"%s\",\"workflowType\":\"%s\",\"taskQueue\":\"%s\",\"workflowIdReusePolicy\":\"ALLOW_DUPLICATE\"}",
            escape(namespace), escape(workflowId), escape(workflowType), escape(taskQueue)
        );
        if (input != null && input.length > 0) {
            json = json.replace("}", ",\"input\":\"" + java.util.Base64.getEncoder().encodeToString(input) + "\"}");
        }
        HttpRequest req = HttpRequest.newBuilder()
            .uri(URI.create(baseUrl + "/api/v1/namespaces/" + namespace + "/workflows"))
            .header("Content-Type", "application/json")
            .timeout(Duration.ofSeconds(30))
            .POST(HttpRequest.BodyPublishers.ofString(json))
            .build();
        HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (res.statusCode() != 200) {
            throw new RuntimeException("Start workflow failed: " + res.statusCode() + " " + res.body());
        }
        String runId = res.body().replaceAll(".*\"runId\"\\s*:\\s*\"([^\"]+)\".*", "$1");
        return new StartWorkflowResponse(runId);
    }

    private static String escape(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
