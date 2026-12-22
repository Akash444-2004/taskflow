package com.taskflow.assistant;

import java.time.Instant;
import java.util.UUID;

public record ConversationSummary(
        UUID id,
        String title,
        Instant createdAt,
        Instant updatedAt
) {
}
