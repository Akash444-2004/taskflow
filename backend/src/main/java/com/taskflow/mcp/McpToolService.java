package com.taskflow.mcp;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import com.taskflow.exception.ApiException;
import com.taskflow.exception.BadRequestException;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Executes MCP tools for a signed-in user.
 *
 * <p>This is the single choke point used by both the MCP HTTP endpoint and the
 * Copilot agent. Handlers only ever receive the authenticated user's id and
 * delegate to TaskFlow services, so the tool layer cannot bypass TaskFlow's
 * membership checks, validation or status-transition rules.
 */
@Service
public class McpToolService {

    private static final Logger log = LoggerFactory.getLogger(McpToolService.class);

    private final ObjectMapper objectMapper;
    private final List<McpTool> tools;
    private final Map<String, McpTool> toolsByName;

    public McpToolService(TaskFlowToolCatalog catalog, ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.tools = List.copyOf(catalog.tools());
        Map<String, McpTool> byName = new LinkedHashMap<>();
        for (McpTool tool : this.tools) {
            if (byName.put(tool.name(), tool) != null) {
                throw new IllegalStateException("Duplicate MCP tool name: " + tool.name());
            }
        }
        this.toolsByName = Collections.unmodifiableMap(byName);
    }

    public List<McpTool> tools() {
        return tools;
    }

    public Optional<McpTool> find(String name) {
        return StringUtils.hasText(name) ? Optional.ofNullable(toolsByName.get(name)) : Optional.empty();
    }

    /**
     * Validates raw tool arguments and returns a normalized JSON object.
     *
     * @throws McpToolInputException when the arguments do not match the schema
     */
    public ObjectNode prepare(McpTool tool, JsonNode rawArgs) {
        JsonNode candidate = rawArgs == null || rawArgs.isNull() ? objectMapper.createObjectNode() : rawArgs;
        if (!candidate.isObject()) {
            throw new McpToolInputException("Tool arguments must be a JSON object.");
        }
        ObjectNode args = (ObjectNode) candidate;
        tool.validator().accept(new ToolArgs(args));
        return args;
    }

    /** Validates and runs a tool, converting expected failures into error results. */
    public ToolExecution execute(Long userId, McpTool tool, JsonNode rawArgs) {
        ObjectNode args;
        try {
            args = prepare(tool, rawArgs);
        } catch (McpToolInputException ex) {
            return ToolExecution.failure(tool.name(), rawArgs, "Invalid arguments: " + ex.getMessage(), null);
        }
        return executePrepared(userId, tool, args);
    }

    /**
     * Runs a tool whose arguments already passed {@link #prepare}. Business
     * errors are returned as failed executions so MCP callers get
     * {@code isError=true} and the agent can explain what went wrong.
     */
    public ToolExecution executePrepared(Long userId, McpTool tool, ObjectNode args) {
        try {
            Object result = tool.handler().handle(userId, new ToolArgs(args));
            String text = objectMapper.writeValueAsString(result);
            JsonNode json = objectMapper.valueToTree(result);
            return ToolExecution.success(tool.name(), args, text, json);
        } catch (McpToolInputException ex) {
            return ToolExecution.failure(
                    tool.name(),
                    args,
                    "Invalid arguments: " + ex.getMessage(),
                    null
            );
        } catch (ApiException ex) {
            return ToolExecution.failure(tool.name(), args, ex.getMessage(), ex);
        } catch (RuntimeException ex) {
            log.error("MCP tool {} failed for user {}", tool.name(), userId, ex);
            return ToolExecution.failure(
                    tool.name(),
                    args,
                    "Something went wrong while running " + tool.name() + ".",
                    new ApiException(
                            HttpStatus.INTERNAL_SERVER_ERROR,
                            "TOOL_FAILED",
                            "Something went wrong while running " + tool.name() + "."
                    )
            );
        }
    }

    /**
     * Runs an approved write tool. Failures are surfaced as exceptions so the
     * Copilot API rejects the approval and the UI can keep the proposal open.
     */
    public ToolExecution executeApproved(Long userId, McpTool tool, ObjectNode args) {
        ToolExecution execution = executePrepared(userId, tool, args);
        if (execution.ok()) {
            return execution;
        }
        if (execution.error() != null) {
            throw execution.error();
        }
        throw new BadRequestException("TOOL_FAILED", execution.text());
    }
}
