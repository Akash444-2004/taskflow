package com.taskflow.assistant;

import java.time.Instant;
import java.util.UUID;

import tools.jackson.databind.JsonNode;

/** Server-owned reference used by the legacy stateless chat adapter. */
public record PendingActionHandle(
        UUID conversationId,
        UUID actionId,
        String toolName,
        JsonNode args,
        Instant expiresAt
) {
}
