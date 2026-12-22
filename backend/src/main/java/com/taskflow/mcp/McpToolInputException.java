package com.taskflow.mcp;

/**
 * Thrown when tool arguments do not match the tool's input schema.
 */
public class McpToolInputException extends RuntimeException {

    public McpToolInputException(String message) {
        super(message);
    }
}
