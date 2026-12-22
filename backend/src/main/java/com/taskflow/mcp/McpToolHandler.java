package com.taskflow.mcp;

/**
 * Runs one MCP tool for the authenticated TaskFlow user.
 */
@FunctionalInterface
public interface McpToolHandler {

    /**
     * @param userId id of the signed-in user; all data access is scoped to them
     * @param args validated tool arguments
     * @return a JSON-serializable result
     */
    Object handle(Long userId, ToolArgs args);
}
