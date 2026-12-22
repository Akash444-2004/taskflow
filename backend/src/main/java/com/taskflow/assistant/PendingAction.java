package com.taskflow.assistant;

import tools.jackson.databind.JsonNode;

/**
 * A write tool call proposed by the model. Nothing has been changed yet; the
 * client shows this and sends it back in {@link ConfirmRequest} after approval.
 */
public record PendingAction(String id, String tool, JsonNode args, String title, String summary) {
}
