package com.taskflow.assistant;

import java.util.List;

/**
 * Chat completion provider used by the Copilot agent. Implementations are
 * interchangeable so the model provider can be changed through configuration.
 */
public interface LlmClient {

    LlmResponse complete(List<LlmMessage> messages, List<LlmToolSpec> tools);
}
