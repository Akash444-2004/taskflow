package com.taskflow.assistant;

import org.springframework.http.HttpStatus;

import com.taskflow.exception.ApiException;

/** Raised when the assistant is used without a usable provider configuration. */
public class AiUnavailableException extends ApiException {

    public AiUnavailableException() {
        super(
                HttpStatus.SERVICE_UNAVAILABLE,
                "AI_NOT_CONFIGURED",
                "The TaskFlow Copilot is not configured yet. Set AI_API_KEY on the backend, "
                        + "or use AI_PROVIDER=mock for the offline demo."
        );
    }
}
