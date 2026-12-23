package com.taskflow.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class McpProtocolHandlerTest {

    private final ObjectMapper objectMapper = JsonMapper.builder().build();

    @Test
    void blocksWriteToolsByDefaultWithoutRunningTheHandler() throws Exception {
        McpToolService toolService = mock(McpToolService.class);
        AtomicBoolean invoked = new AtomicBoolean();
        McpTool deleteTool = new McpTool(
                "taskflow_delete_task",
                "Delete task",
                "Delete a task.",
                Map.of("type", "object"),
                false,
                false,
                true,
                null,
                (userId, args) -> {
                    invoked.set(true);
                    return Map.of("deleted", true);
                }
        );
        when(toolService.find("taskflow_delete_task")).thenReturn(Optional.of(deleteTool));
        McpProtocolHandler handler = new McpProtocolHandler(toolService, objectMapper, false);

        ObjectNode request = (ObjectNode) objectMapper.readTree("""
                {"jsonrpc":"2.0","id":7,"method":"tools/call","params":{
                  "name":"taskflow_delete_task",
                  "arguments":{"taskId":1}
                }}
                """);
        JsonNode response = handler.handle(1L, request);

        JsonNode result = response.path("result");
        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.path("content").get(0).path("text").asString())
                .contains("Write tools are disabled")
                .contains("MCP_ALLOW_WRITES");
        assertThat(invoked).isFalse();
        verify(toolService, never()).execute(anyLong(), eq(deleteTool), any());
    }

    @Test
    void allowsWriteToolsWhenExplicitlyEnabledForTrustedClients() throws Exception {
        McpToolService toolService = mock(McpToolService.class);
        McpTool deleteTool = new McpTool(
                "taskflow_delete_task",
                "Delete task",
                "Delete a task.",
                Map.of("type", "object"),
                false,
                false,
                true,
                null,
                (userId, args) -> Map.of("deleted", true)
        );
        when(toolService.find("taskflow_delete_task")).thenReturn(Optional.of(deleteTool));
        ObjectNode args = objectMapper.createObjectNode().put("taskId", 1);
        when(toolService.execute(eq(1L), eq(deleteTool), any(JsonNode.class)))
                .thenReturn(ToolExecution.success(
                        "taskflow_delete_task",
                        args,
                        "{\"deleted\":true}",
                        args
                ));
        McpProtocolHandler handler = new McpProtocolHandler(toolService, objectMapper, true);

        ObjectNode request = (ObjectNode) objectMapper.readTree("""
                {"jsonrpc":"2.0","id":8,"method":"tools/call","params":{
                  "name":"taskflow_delete_task",
                  "arguments":{"taskId":1}
                }}
                """);
        JsonNode result = handler.handle(1L, request).path("result");

        assertThat(result.path("isError").asBoolean(false)).isFalse();
        assertThat(result.path("content").get(0).path("text").asString())
                .isEqualTo("{\"deleted\":true}");
    }
}
