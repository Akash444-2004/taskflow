package com.taskflow.assistant;

import java.util.List;

/**
 * One Copilot chat turn. {@code confirm} is present only when the user approved
 * a previously proposed change; in that case the server executes exactly that
 * tool and ignores the conversation history.
 */
public record ChatRequest(List<ChatMessage> messages, ConfirmRequest confirm) {
}
