package com.taskflow.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.taskflow.assistant.LlmClient;
import com.taskflow.assistant.MockLlmClient;
import com.taskflow.assistant.OpenAiLlmClient;

import tools.jackson.databind.ObjectMapper;

/**
 * Wires the configurable model provider used by the Copilot agent.
 * {@code AI_PROVIDER=mock} selects the offline rule-based demo; {@code auto}
 * (the default) uses the OpenAI-compatible provider when {@code AI_API_KEY}
 * is set and falls back to the demo otherwise. {@code AI_PROVIDER=openai}
 * always uses the configured provider and reports missing configuration with
 * HTTP 503. The provider speaks the OpenAI chat-completions protocol and can
 * point at any compatible endpoint through {@code AI_BASE_URL}.
 */
@Configuration
@EnableConfigurationProperties({ AiProperties.class, AssistantProperties.class })
public class AiConfig {

    @Bean
    public LlmClient llmClient(AiProperties properties, ObjectMapper objectMapper) {
        if (properties.isMock()) {
            return new MockLlmClient(objectMapper);
        }
        return new OpenAiLlmClient(properties, objectMapper);
    }
}
