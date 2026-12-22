package com.taskflow.assistant;

/** Request body for sending one user message to a stored conversation. */
public record SendMessageRequest(String content) {
}
