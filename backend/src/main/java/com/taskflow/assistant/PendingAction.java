package com.taskflow.assistant;

import java.time.Instant;
import java.util.List;

import tools.jackson.databind.JsonNode;

/**
 * A write tool call proposed by the model. The server owns the canonical
 * arguments; the browser only sends the id back after the user approves it.
 *
 * <p>{@code details} is a server-rendered, human-readable preview of every
 * affected item and changed value so the approval card never hides the payload
 * that will actually be written.
 */
public record PendingAction(
        String id,
        String tool,
        JsonNode args,
        String title,
        String summary,
        List<String> details,
        boolean destructive,
        Instant expiresAt
) {

    public PendingAction {
        details = details == null ? List.of() : List.copyOf(details);
    }
}
