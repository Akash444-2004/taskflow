package com.taskflow.assistant;

import java.time.Instant;
import java.util.List;

/** One persisted chat message returned to the Copilot UI. */
public record ConversationMessage(
        String id,
        String role,
        String content,
        List<ToolTrace> tools,
        Instant createdAt
) {

    public ConversationMessage {
        tools = tools == null ? List.of() : List.copyOf(tools);
    }
}
