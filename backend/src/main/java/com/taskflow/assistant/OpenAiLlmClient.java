package com.taskflow.assistant;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.taskflow.config.AiProperties;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * OpenAI-compatible chat completions client. Works with OpenAI and any
 * provider exposing the same {@code /chat/completions} contract (Groq,
 * OpenRouter, Ollama, vLLM, ...) by changing {@code AI_BASE_URL} and
 * {@code AI_MODEL}.
 */
public class OpenAiLlmClient implements LlmClient {

    private static final Logger log = LoggerFactory.getLogger(OpenAiLlmClient.class);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(60);
    private static final int LOG_BODY_LIMIT = 500;

    private final AiProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public OpenAiLlmClient(AiProperties properties, ObjectMapper objectMapper) {
        this(properties, objectMapper, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build());
    }

    OpenAiLlmClient(AiProperties properties, ObjectMapper objectMapper, HttpClient httpClient) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    @Override
    public LlmResponse complete(List<LlmMessage> messages, List<LlmToolSpec> tools) {
        if (!properties.hasApiKey()) {
            throw new AiUnavailableException();
        }

        String baseUrl = properties.baseUrl() == null ? "" : properties.baseUrl().trim();
        while (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }

        URI uri;
        try {
            uri = URI.create(baseUrl + "/chat/completions");
        } catch (IllegalArgumentException ex) {
            log.error("Invalid AI base URL: {}", properties.baseUrl());
            throw new AiProviderException(ex);
        }

        String requestBody;
        try {
            requestBody = objectMapper.writeValueAsString(buildRequestBody(messages, tools));
        } catch (RuntimeException ex) {
            log.error("Could not encode AI provider request", ex);
            throw new AiProviderException(ex);
        }

        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(REQUEST_TIMEOUT)
                .header("Authorization", "Bearer " + properties.apiKey())
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                .build();

        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AiProviderException(ex);
        } catch (IOException | RuntimeException ex) {
            log.warn("AI provider request failed: {}", ex.getMessage());
            throw new AiProviderException(ex);
        }

        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            log.warn("AI provider returned HTTP {}: {}",
                    response.statusCode(), truncate(response.body(), LOG_BODY_LIMIT));
            throw new AiProviderException();
        }

        try {
            return parseResponse(objectMapper.readTree(response.body()));
        } catch (RuntimeException ex) {
            log.warn("Could not parse AI provider response: {}", ex.getMessage());
            throw new AiProviderException(ex);
        }
    }

    private ObjectNode buildRequestBody(List<LlmMessage> messages, List<LlmToolSpec> tools) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("model", properties.model());

        ArrayNode messageNodes = root.putArray("messages");
        for (LlmMessage message : messages) {
            ObjectNode node = messageNodes.addObject();
            node.put("role", message.role());

            if ("tool".equals(message.role())) {
                node.put("tool_call_id", message.toolCallId());
                node.put("content", message.content() == null ? "" : message.content());
                continue;
            }

            if ("assistant".equals(message.role())
                    && message.toolCalls() != null
                    && !message.toolCalls().isEmpty()) {
                if (message.content() == null || message.content().isBlank()) {
                    node.putNull("content");
                } else {
                    node.put("content", message.content());
                }
                ArrayNode calls = node.putArray("tool_calls");
                for (LlmToolCall call : message.toolCalls()) {
                    ObjectNode callNode = calls.addObject();
                    callNode.put("id", call.id());
                    callNode.put("type", "function");
                    ObjectNode function = callNode.putObject("function");
                    function.put("name", call.name());
                    function.put("arguments", call.arguments() == null ? "{}" : call.arguments());
                }
                continue;
            }

            node.put("content", message.content() == null ? "" : message.content());
        }

        if (tools != null && !tools.isEmpty()) {
            ArrayNode toolNodes = root.putArray("tools");
            for (LlmToolSpec tool : tools) {
                ObjectNode toolNode = toolNodes.addObject();
                toolNode.put("type", "function");
                ObjectNode function = toolNode.putObject("function");
                function.put("name", tool.name());
                function.put("description", tool.description());
                function.set("parameters", objectMapper.valueToTree(tool.inputSchema()));
            }
        }

        return root;
    }

    private LlmResponse parseResponse(JsonNode root) {
        if (root == null || !root.isObject()) {
            throw new AiProviderException();
        }
        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            throw new AiProviderException();
        }
        JsonNode message = choices.get(0).path("message");
        if (!message.isObject()) {
            throw new AiProviderException();
        }

        String content = message.path("content").isString()
                ? message.path("content").asString()
                : null;

        List<LlmToolCall> toolCalls = new ArrayList<>();
        JsonNode callsNode = message.path("tool_calls");
        if (callsNode.isArray()) {
            int index = 0;
            for (JsonNode callNode : callsNode) {
                index++;
                JsonNode function = callNode.path("function");
                String name = function.path("name").isString() ? function.path("name").asString() : "";
                if (name.isBlank()) {
                    continue;
                }
                String id = callNode.path("id").isString() && !callNode.path("id").asString().isBlank()
                        ? callNode.path("id").asString()
                        : "call_" + index;

                JsonNode argumentsNode = function.get("arguments");
                String arguments;
                if (argumentsNode == null || argumentsNode.isNull()) {
                    arguments = "{}";
                } else if (argumentsNode.isString()) {
                    arguments = argumentsNode.asString();
                } else {
                    arguments = objectMapper.writeValueAsString(argumentsNode);
                }
                toolCalls.add(new LlmToolCall(id, name, arguments));
            }
        }

        return new LlmResponse(content, toolCalls);
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength) + "...";
    }
}
