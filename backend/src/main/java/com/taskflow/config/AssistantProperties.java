package com.taskflow.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Limits and retention for the Copilot conversation store.
 */
@ConfigurationProperties("app.assistant")
public record AssistantProperties(
        @DefaultValue("PT15M") Duration pendingActionTtl,
        @DefaultValue("30") int chatPerMinute,
        @DefaultValue("50") int maxConversations
) {

    public AssistantProperties {
        if (pendingActionTtl == null
                || pendingActionTtl.isNegative()
                || pendingActionTtl.isZero()
                || pendingActionTtl.compareTo(Duration.ofMinutes(1)) < 0
                || pendingActionTtl.compareTo(Duration.ofHours(24)) > 0) {
            throw new IllegalArgumentException(
                    "app.assistant.pending-action-ttl must be between 1 minute and 24 hours."
            );
        }
        if (chatPerMinute < 1 || chatPerMinute > 1000) {
            throw new IllegalArgumentException(
                    "app.assistant.chat-per-minute must be between 1 and 1000."
            );
        }
        if (maxConversations < 1 || maxConversations > 500) {
            throw new IllegalArgumentException(
                    "app.assistant.max-conversations must be between 1 and 500."
            );
        }
    }
}
