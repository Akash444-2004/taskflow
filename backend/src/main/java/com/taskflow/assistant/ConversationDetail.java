package com.taskflow.assistant;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A complete, user-owned Copilot conversation. Returning the whole conversation
 * after every turn keeps the UI deterministic and lets it restore history after
 * navigation or a refresh.
 */
public record ConversationDetail(
        UUID id,
        String title,
        Instant createdAt,
        Instant updatedAt,
        List<ConversationMessage> messages,
        PendingAction pendingAction
) {

    public ConversationDetail {
        messages = messages == null ? List.of() : List.copyOf(messages);
    }
}
