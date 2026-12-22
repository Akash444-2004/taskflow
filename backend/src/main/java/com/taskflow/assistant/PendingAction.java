package com.taskflow.assistant;

import java.time.Instant;

import tools.jackson.databind.JsonNode;

/**
 * A write tool call proposed by the model. The server owns the canonical
 * arguments; the browser only sends the id back after the user approves it.
 */
public record PendingAction(
        String id,
        String tool,
        JsonNode args,
        String title,
        String summary,
        boolean destructive,
        Instant expiresAt
) {
}
