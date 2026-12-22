package com.taskflow.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import com.sun.net.httpserver.HttpServer;
import com.taskflow.config.AiProperties;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class OpenAiLlmClientTest {

    private final ObjectMapper objectMapper = JsonMapper.builder().build();
    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void sendsOpenAiCompatibleRequestAndParsesToolCalls() throws Exception {
        String response = """
                {"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[{"id":"call_abc","type":"function","function":{"name":"taskflow_create_task","arguments":"{\\"projectId\\":4,\\"title\\":\\"Write docs\\"}"}}]}}]}
                """;
        AtomicReference<String> capturedPath = new AtomicReference<>();
        AtomicReference<String> capturedAuth = new AtomicReference<>();
        AtomicReference<String> capturedBody = new AtomicReference<>();
        String baseUrl = startServer(200, response, capturedPath, capturedAuth, capturedBody) + "/";

        AiProperties properties = new AiProperties("openai", "sk-test", baseUrl, "demo-model", 6);
        OpenAiLlmClient client = new OpenAiLlmClient(properties, objectMapper);

        List<LlmMessage> messages = List.of(
                LlmMessage.system("You are a test."),
                LlmMessage.user("Create a task"),
                LlmMessage.assistantToolCalls("", List.of(
                        new LlmToolCall("call_1", "taskflow_overdue_tasks", "{}"))),
                LlmMessage.tool("call_1", "{\"count\":0}")
        );
        List<LlmToolSpec> tools = List.of(new LlmToolSpec(
                "taskflow_create_task",
                "Create a task",
                Map.of(
                        "type", "object",
                        "properties", Map.of("projectId", Map.of("type", "integer")),
                        "required", List.of("projectId")
                )
        ));

        LlmResponse result = client.complete(messages, tools);

        assertThat(capturedPath.get()).isEqualTo("/v1/chat/completions");
        assertThat(capturedAuth.get()).isEqualTo("Bearer sk-test");

        JsonNode request = objectMapper.readTree(capturedBody.get());
        assertThat(request.path("model").asString()).isEqualTo("demo-model");
        JsonNode requestMessages = request.path("messages");
        assertThat(requestMessages.size()).isEqualTo(4);
        assertThat(requestMessages.get(0).path("role").asString()).isEqualTo("system");
        assertThat(requestMessages.get(0).path("content").asString()).isEqualTo("You are a test.");
        assertThat(requestMessages.get(1).path("role").asString()).isEqualTo("user");
        assertThat(requestMessages.get(2).path("role").asString()).isEqualTo("assistant");
        assertThat(requestMessages.get(2).path("tool_calls").get(0).path("id").asString())
                .isEqualTo("call_1");
        assertThat(requestMessages.get(2).path("tool_calls").get(0).path("function").path("name").asString())
                .isEqualTo("taskflow_overdue_tasks");
        assertThat(requestMessages.get(3).path("role").asString()).isEqualTo("tool");
        assertThat(requestMessages.get(3).path("tool_call_id").asString()).isEqualTo("call_1");
        assertThat(requestMessages.get(3).path("content").asString()).isEqualTo("{\"count\":0}");

        JsonNode requestTools = request.path("tools");
        assertThat(requestTools.get(0).path("type").asString()).isEqualTo("function");
        assertThat(requestTools.get(0).path("function").path("name").asString())
                .isEqualTo("taskflow_create_task");
        assertThat(requestTools.get(0).path("function").path("parameters").path("required").get(0).asString())
                .isEqualTo("projectId");

        assertThat(result.toolCalls()).hasSize(1);
        assertThat(result.toolCalls().get(0).id()).isEqualTo("call_abc");
        assertThat(result.toolCalls().get(0).name()).isEqualTo("taskflow_create_task");
        assertThat(result.toolCalls().get(0).arguments())
                .isEqualTo("{\"projectId\":4,\"title\":\"Write docs\"}");
    }

    @Test
    void parsesTextReply() throws Exception {
        String response = """
                {"choices":[{"message":{"role":"assistant","content":"All done."}}]}
                """;
        AtomicReference<String> ignored = new AtomicReference<>();
        String baseUrl = startServer(200, response, ignored, new AtomicReference<>(), new AtomicReference<>());

        OpenAiLlmClient client = new OpenAiLlmClient(
                new AiProperties("openai", "sk-test", baseUrl, "demo-model", 3),
                objectMapper
        );

        LlmResponse result = client.complete(List.of(LlmMessage.user("hi")), List.of());

        assertThat(result.content()).isEqualTo("All done.");
        assertThat(result.toolCalls()).isEmpty();
    }

    @Test
    void reportsProviderFailuresAndMissingConfiguration() throws Exception {
        AtomicReference<String> ignored = new AtomicReference<>();
        String errorBaseUrl = startServer(500, "{\"error\":{\"message\":\"boom\"}}",
                ignored, new AtomicReference<>(), new AtomicReference<>());
        OpenAiLlmClient failing = new OpenAiLlmClient(
                new AiProperties("openai", "sk-test", errorBaseUrl, "demo-model", 3),
                objectMapper
        );
        assertThatThrownBy(() -> failing.complete(List.of(LlmMessage.user("hi")), List.of()))
                .isInstanceOf(AiProviderException.class)
                .satisfies(error -> {
                    AiProviderException providerError = (AiProviderException) error;
                    assertThat(providerError.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(providerError.getCode()).isEqualTo("AI_PROVIDER_ERROR");
                });

        OpenAiLlmClient malformed = new OpenAiLlmClient(
                new AiProperties("openai", "sk-test", errorBaseUrl, "demo-model", 3),
                objectMapper
        );
        server.stop(0);
        String malformedBaseUrl = startServer(200, "{\"unexpected\":true}", ignored,
                new AtomicReference<>(), new AtomicReference<>());
        malformed = new OpenAiLlmClient(
                new AiProperties("openai", "sk-test", malformedBaseUrl, "demo-model", 3),
                objectMapper
        );
        OpenAiLlmClient finalMalformed = malformed;
        assertThatThrownBy(() -> finalMalformed.complete(List.of(LlmMessage.user("hi")), List.of()))
                .isInstanceOf(AiProviderException.class);

        OpenAiLlmClient unconfigured = new OpenAiLlmClient(
                new AiProperties("openai", "", "http://127.0.0.1:1/v1", "demo-model", 3),
                objectMapper
        );
        assertThatThrownBy(() -> unconfigured.complete(List.of(LlmMessage.user("hi")), List.of()))
                .isInstanceOf(AiUnavailableException.class)
                .satisfies(error -> {
                    AiUnavailableException unavailable = (AiUnavailableException) error;
                    assertThat(unavailable.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(unavailable.getCode()).isEqualTo("AI_NOT_CONFIGURED");
                });
    }

    @Test
    void validatesProviderConfiguration() {
        assertThat(new AiProperties("mock", "", "https://example.test/v1", "m", 4).isMock()).isTrue();
        assertThat(new AiProperties("mock", "", "https://example.test/v1", "m", 4).isConfigured())
                .isTrue();
        assertThat(new AiProperties("openai", "", "https://example.test/v1", "m", 4).isConfigured())
                .isFalse();
        AiProperties autoWithoutKey = new AiProperties("auto", "", "https://example.test/v1", "m", 4);
        assertThat(autoWithoutKey.isAuto()).isTrue();
        assertThat(autoWithoutKey.isMock()).isTrue();
        assertThat(autoWithoutKey.isConfigured()).isTrue();
        AiProperties autoWithKey = new AiProperties("auto", "sk-test", "https://example.test/v1", "m", 4);
        assertThat(autoWithKey.isMock()).isFalse();
        assertThat(autoWithKey.isConfigured()).isTrue();
        assertThatThrownBy(() -> new AiProperties("anthropic", "k", "https://example.test/v1", "m", 4))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AiProperties("openai", "k", "https://example.test/v1", "m", 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private String startServer(
            int status,
            String responseBody,
            AtomicReference<String> capturedPath,
            AtomicReference<String> capturedAuth,
            AtomicReference<String> capturedBody
    ) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            capturedPath.set(exchange.getRequestURI().getPath());
            capturedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            capturedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }
}
