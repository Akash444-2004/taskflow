package com.taskflow.assistant;

import java.util.List;

/** One model completion: either final text, tool calls, or both. */
public record LlmResponse(String content, List<LlmToolCall> toolCalls) {

    public LlmResponse {
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }
}
