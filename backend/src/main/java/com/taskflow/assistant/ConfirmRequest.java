package com.taskflow.assistant;

/** A write tool call the user has explicitly approved. */
public record ConfirmRequest(String tool, tools.jackson.databind.JsonNode args) {
}
