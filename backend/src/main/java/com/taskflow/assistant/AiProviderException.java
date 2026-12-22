package com.taskflow.assistant;

import org.springframework.http.HttpStatus;

import com.taskflow.exception.ApiException;

/** Raised when the upstream model provider fails or returns an unusable reply. */
public class AiProviderException extends ApiException {

    public AiProviderException() {
        this(null);
    }

    public AiProviderException(Throwable cause) {
        super(
                HttpStatus.BAD_GATEWAY,
                "AI_PROVIDER_ERROR",
                "The AI provider could not complete the request. Please try again.",
                cause
        );
    }
}
