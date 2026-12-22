package com.taskflow.mcp;

import java.util.Map;
import java.util.function.Consumer;

/**
 * Definition of a single TaskFlow MCP tool.
 *
 * @param annotations mirror the MCP {@code ToolAnnotations} hints. The agent
 *                    uses {@code readOnly} to decide whether a call needs
 *                    explicit user confirmation and {@code destructive} to
 *                    highlight irreversible changes in the approval card.
 * @param validator   checks arguments without side effects. The agent runs it
 *                    before proposing a write so malformed calls can be
 *                    corrected by the model instead of being shown to the user.
 */
public record McpTool(
        String name,
        String title,
        String description,
        Map<String, Object> inputSchema,
        boolean readOnly,
        boolean idempotent,
        boolean destructive,
        Consumer<ToolArgs> validator,
        McpToolHandler handler
) {

    public McpTool {
        validator = validator == null ? args -> { } : validator;
    }
}
