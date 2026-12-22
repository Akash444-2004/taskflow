package com.taskflow.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuration for the TaskFlow Copilot agent.
 *
 * <p>The provider is OpenAI-compatible by default, so OpenAI, Groq, OpenRouter,
 * Ollama or any other chat-completions endpoint can be used without code
 * changes. {@code AI_PROVIDER=mock} runs a small rule-based demo with no key.
 */
@ConfigurationProperties("app.ai")
public record AiProperties(
        @DefaultValue("openai") String provider,
        @DefaultValue("") String apiKey,
        @DefaultValue("https://api.openai.com/v1") String baseUrl,
        @DefaultValue("gpt-4o-mini") String model,
        @DefaultValue("8") int maxSteps
) {

    public AiProperties {
        if (provider == null
                || (!"openai".equalsIgnoreCase(provider) && !"mock".equalsIgnoreCase(provider))) {
            throw new IllegalArgumentException("app.ai.provider must be 'openai' or 'mock'.");
        }
        if (maxSteps < 1 || maxSteps > 20) {
            throw new IllegalArgumentException("app.ai.max-steps must be between 1 and 20.");
        }
    }

    public boolean isMock() {
        return "mock".equalsIgnoreCase(provider);
    }

    public boolean hasApiKey() {
        return apiKey != null && !apiKey.isBlank();
    }

    public boolean isConfigured() {
        return isMock() || hasApiKey();
    }
}
