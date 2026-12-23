package com.taskflow.mcp;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Stateless JSON-RPC 2.0 dispatcher for the MCP Streamable HTTP transport.
 *
 * <p>Only the {@code tools} capability is advertised. Each HTTP request is
 * self-contained; no session state is kept between requests.
 */
@Component
public class McpProtocolHandler {

    public static final String SERVER_NAME = "taskflow-mcp";
    public static final String SERVER_VERSION = "1.0.0";
    public static final String LATEST_PROTOCOL_VERSION = "2025-06-18";
    private static final List<String> SUPPORTED_PROTOCOL_VERSIONS =
            List.of(LATEST_PROTOCOL_VERSION, "2025-03-26", "2024-11-05");

    private static final int PARSE_ERROR = -32700;
    private static final int INVALID_REQUEST = -32600;
    private static final int METHOD_NOT_FOUND = -32601;
    private static final int INVALID_PARAMS = -32602;
    private static final int INTERNAL_ERROR = -32603;

    private static final Logger log = LoggerFactory.getLogger(McpProtocolHandler.class);

    private final McpToolService toolService;
    private final ObjectMapper objectMapper;
    private final boolean allowWrites;

    public McpProtocolHandler(
            McpToolService toolService,
            ObjectMapper objectMapper,
            @Value("${app.mcp.allow-writes:false}") boolean allowWrites
    ) {
        this.toolService = toolService;
        this.objectMapper = objectMapper;
        this.allowWrites = allowWrites;
    }

    /**
     * Handles one JSON-RPC message.
     *
     * @return the response envelope, or {@code null} for notifications which
     *         must not receive a response
     */
    public ObjectNode handle(Long userId, ObjectNode request) {
        JsonNode id = request.get("id");
        boolean notification = !request.has("id");

        JsonNode jsonrpc = request.get("jsonrpc");
        if (jsonrpc == null || !jsonrpc.isString() || !"2.0".equals(jsonrpc.asString())) {
            return notification ? null : error(id, INVALID_REQUEST, "Invalid JSON-RPC version.");
        }

        JsonNode methodNode = request.get("method");
        if (methodNode == null || !methodNode.isString() || !StringUtils.hasText(methodNode.asString())) {
            return notification ? null : error(id, INVALID_REQUEST, "Missing or invalid method.");
        }
        String method = methodNode.asString();
        JsonNode params = request.get("params");

        try {
            return switch (method) {
                case "initialize" -> notification ? null : success(id, initialize(params));
                case "ping" -> notification ? null : success(id, objectMapper.createObjectNode());
                case "tools/list" -> notification ? null : success(id, listTools());
                case "tools/call" -> notification ? null : callTool(userId, id, params);
                default -> {
                    if (method.startsWith("notifications/")) {
                        yield null;
                    }
                    yield notification ? null
                            : error(id, METHOD_NOT_FOUND, "Method not found: " + method);
                }
            };
        } catch (RuntimeException ex) {
            log.error("MCP request '{}' failed for user {}", method, userId, ex);
            return notification ? null : error(id, INTERNAL_ERROR, "Internal error.");
        }
    }

    /** Builds an {@code Invalid Request} error response for a malformed batch item. */
    public ObjectNode invalidRequest(JsonNode id, String message) {
        return error(id, INVALID_REQUEST, message);
    }

    public ObjectNode parseError(String message) {
        ObjectNode envelope = objectMapper.createObjectNode();
        envelope.put("jsonrpc", "2.0");
        envelope.putNull("id");
        ObjectNode error = envelope.putObject("error");
        error.put("code", PARSE_ERROR);
        error.put("message", message);
        return envelope;
    }

    private ObjectNode initialize(JsonNode params) {
        String requested = params != null && params.isObject() && params.path("protocolVersion").isString()
                ? params.path("protocolVersion").asString()
                : null;
        String negotiated = requested != null && SUPPORTED_PROTOCOL_VERSIONS.contains(requested)
                ? requested
                : LATEST_PROTOCOL_VERSION;

        ObjectNode result = objectMapper.createObjectNode();
        result.put("protocolVersion", negotiated);

        ObjectNode capabilities = result.putObject("capabilities");
        ObjectNode toolsCapability = capabilities.putObject("tools");
        toolsCapability.put("listChanged", false);

        ObjectNode serverInfo = result.putObject("serverInfo");
        serverInfo.put("name", SERVER_NAME);
        serverInfo.put("title", "TaskFlow MCP Server");
        serverInfo.put("version", SERVER_VERSION);

        result.put("instructions",
                "Tools for TaskFlow projects, tasks, members and comments. Every call runs as the "
                        + "authenticated TaskFlow user and respects project membership, roles and task "
                        + "rules. Read tools are safe to call freely. Write tools change data: "
                        + (allowWrites
                                ? "this endpoint has MCP_ALLOW_WRITES enabled for trusted clients, so "
                                        + "write tools execute immediately when called. Destructive tools "
                                        + "permanently remove data and are marked with destructiveHint."
                                : "write tools are disabled on this endpoint by default because they "
                                        + "cannot collect TaskFlow approvals. Use Ben in TaskFlow for "
                                        + "approved changes, or enable MCP_ALLOW_WRITES only for a "
                                        + "trusted client."));
        return result;
    }

    private ObjectNode listTools() {
        ObjectNode result = objectMapper.createObjectNode();
        ArrayNode tools = result.putArray("tools");
        for (McpTool tool : toolService.tools()) {
            ObjectNode node = tools.addObject();
            node.put("name", tool.name());
            node.put("title", tool.title());
            node.put("description", tool.description());
            node.set("inputSchema", objectMapper.valueToTree(tool.inputSchema()));

            ObjectNode annotations = node.putObject("annotations");
            annotations.put("title", tool.title());
            annotations.put("readOnlyHint", tool.readOnly());
            annotations.put("destructiveHint", tool.destructive());
            annotations.put("idempotentHint", tool.idempotent());
            annotations.put("openWorldHint", false);
        }
        return result;
    }

    private ObjectNode callTool(Long userId, JsonNode id, JsonNode params) {
        if (params == null || !params.isObject()) {
            return error(id, INVALID_PARAMS, "Invalid params: expected an object.");
        }
        JsonNode nameNode = params.get("name");
        if (nameNode == null || !nameNode.isString() || !StringUtils.hasText(nameNode.asString())) {
            return error(id, INVALID_PARAMS, "Invalid params: 'name' is required.");
        }
        String name = nameNode.asString();
        McpTool tool = toolService.find(name).orElse(null);
        if (tool == null) {
            return error(id, INVALID_PARAMS, "Unknown tool: " + name);
        }

        JsonNode args = params.get("arguments");
        if (args != null && !args.isNull() && !args.isObject()) {
            return error(id, INVALID_PARAMS, "Invalid params: 'arguments' must be an object.");
        }

        if (!tool.readOnly() && !allowWrites) {
            ObjectNode result = objectMapper.createObjectNode();
            ObjectNode content = result.putArray("content").addObject();
            content.put("type", "text");
            content.put("text", "Write tools are disabled on this MCP endpoint. TaskFlow's Ben "
                    + "assistant can propose this change with your explicit approval; a server "
                    + "administrator can enable MCP_ALLOW_WRITES for a trusted MCP client.");
            result.put("isError", true);
            return success(id, result);
        }

        ToolExecution execution = toolService.execute(userId, tool, args);

        ObjectNode result = objectMapper.createObjectNode();
        ObjectNode content = result.putArray("content").addObject();
        content.put("type", "text");
        content.put("text", execution.text());
        if (!execution.ok()) {
            result.put("isError", true);
        }
        return success(id, result);
    }

    private ObjectNode success(JsonNode id, ObjectNode result) {
        ObjectNode envelope = objectMapper.createObjectNode();
        envelope.put("jsonrpc", "2.0");
        envelope.set("id", id);
        envelope.set("result", result);
        return envelope;
    }

    private ObjectNode error(JsonNode id, int code, String message) {
        ObjectNode envelope = objectMapper.createObjectNode();
        envelope.put("jsonrpc", "2.0");
        if (id == null) {
            envelope.putNull("id");
        } else {
            envelope.set("id", id);
        }
        ObjectNode error = envelope.putObject("error");
        error.put("code", code);
        error.put("message", message);
        return envelope;
    }
}
