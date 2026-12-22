package com.taskflow.mcp;

/**
 * Result of an MCP {@code tools/call}. Tool-level failures are reported as
 * {@code isError=true} with a readable message, matching the MCP spec.
 */
public record McpToolResult(boolean isError, String text) {

    public static McpToolResult success(String text) {
        return new McpToolResult(false, text);
    }

    public static McpToolResult error(String text) {
        return new McpToolResult(true, text);
    }
}
