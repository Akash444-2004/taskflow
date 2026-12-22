package com.taskflow.mcp;

import com.taskflow.exception.ApiException;

import tools.jackson.databind.JsonNode;

/**
 * Outcome of running one MCP tool. Successful results carry both the JSON text
 * returned to MCP/LLM callers and the structured node so the agent can format
 * replies without parsing the text again.
 */
public record ToolExecution(
        String tool,
        JsonNode args,
        boolean ok,
        String text,
        JsonNode result,
        ApiException error
) {

    public static ToolExecution success(String tool, JsonNode args, String text, JsonNode result) {
        return new ToolExecution(tool, args, true, text, result, null);
    }

    public static ToolExecution failure(String tool, JsonNode args, String text, ApiException error) {
        return new ToolExecution(tool, args, false, text, null, error);
    }
}
