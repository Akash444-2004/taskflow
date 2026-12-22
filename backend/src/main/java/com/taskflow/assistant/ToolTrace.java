package com.taskflow.assistant;

import tools.jackson.databind.JsonNode;

/** A tool that was actually executed, shown as a small trace in the chat UI. */
public record ToolTrace(String tool, JsonNode args, boolean ok, String resultPreview) {
}
