package com.taskflow.assistant;

/**
 * A tool call requested by the model.
 *
 * @param arguments JSON object encoded as text, matching the OpenAI chat
 *                  completions format
 */
public record LlmToolCall(String id, String name, String arguments) {
}
