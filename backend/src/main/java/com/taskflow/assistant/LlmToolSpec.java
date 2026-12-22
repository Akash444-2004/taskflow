package com.taskflow.assistant;

import java.util.Map;

/** Function definition exposed to the model for one TaskFlow MCP tool. */
public record LlmToolSpec(String name, String description, Map<String, Object> inputSchema) {
}
