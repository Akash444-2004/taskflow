package com.taskflow.assistant;

import java.util.List;

/** Provider-neutral representation of one chat message sent to the LLM. */
public record LlmMessage(
        String role,
        String content,
        String toolCallId,
        List<LlmToolCall> toolCalls
) {

    public static LlmMessage system(String content) {
        return new LlmMessage("system", content, null, null);
    }

    public static LlmMessage user(String content) {
        return new LlmMessage("user", content, null, null);
    }

    public static LlmMessage assistant(String content) {
        return new LlmMessage("assistant", content, null, null);
    }

    public static LlmMessage assistantToolCalls(String content, List<LlmToolCall> toolCalls) {
        return new LlmMessage("assistant", content, null, List.copyOf(toolCalls));
    }

    public static LlmMessage tool(String toolCallId, String content) {
        return new LlmMessage("tool", content, toolCallId, null);
    }
}
