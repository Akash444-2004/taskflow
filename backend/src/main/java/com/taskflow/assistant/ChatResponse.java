package com.taskflow.assistant;

import java.util.List;

/**
 * Assistant reply. {@code pendingAction} is present when the model wants to
 * change TaskFlow data and is waiting for the user's approval.
 */
public record ChatResponse(String reply, List<ToolTrace> tools, PendingAction pendingAction) {

    public ChatResponse {
        tools = tools == null ? List.of() : List.copyOf(tools);
    }

    /** Convenience for tests. */
    public static ChatResponse text(String reply) {
        return new ChatResponse(reply, List.of(), null);
    }
}
