package com.taskflow.mcp;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.taskflow.security.TaskFlowUserPrincipal;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Streamable HTTP endpoint for the TaskFlow MCP server.
 *
 * <p>{@code POST /mcp} accepts JSON-RPC 2.0 requests authenticated with the
 * same TaskFlow bearer token as the REST API. The endpoint is stateless and
 * returns JSON responses (not SSE streams); notifications are acknowledged
 * with {@code 202 Accepted}. It is protected by the regular API security
 * filter chain, so requests without a valid token receive {@code 401}.
 */
@RestController
public class McpController {

    private static final int MAX_BATCH_ITEMS = 20;

    private final McpProtocolHandler protocolHandler;
    private final ObjectMapper objectMapper;

    public McpController(McpProtocolHandler protocolHandler, ObjectMapper objectMapper) {
        this.protocolHandler = protocolHandler;
        this.objectMapper = objectMapper;
    }

    @PostMapping(value = "/mcp", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<JsonNode> handle(
            @AuthenticationPrincipal TaskFlowUserPrincipal principal,
            @RequestBody(required = false) String body
    ) {
        if (body == null || body.isBlank()) {
            return badRequest(protocolHandler.parseError("Request body is empty."));
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(body);
        } catch (JacksonException ex) {
            return badRequest(protocolHandler.parseError("Parse error: malformed JSON."));
        }

        if (root == null) {
            return badRequest(protocolHandler.parseError("Parse error: empty JSON value."));
        }
        if (root.isObject()) {
            return respond(protocolHandler.handle(principal.id(), (ObjectNode) root));
        }
        if (root.isArray()) {
            if (root.isEmpty()) {
                return badRequest(protocolHandler.invalidRequest(null, "Invalid Request: empty batch."));
            }
            if (root.size() > MAX_BATCH_ITEMS) {
                return badRequest(protocolHandler.invalidRequest(
                        null,
                        "Invalid Request: batch too large (at most " + MAX_BATCH_ITEMS + " items)."
                ));
            }
            ArrayNode responses = objectMapper.createArrayNode();
            for (JsonNode item : root) {
                if (!item.isObject()) {
                    responses.add(protocolHandler.invalidRequest(null, "Invalid Request."));
                    continue;
                }
                ObjectNode response = protocolHandler.handle(principal.id(), (ObjectNode) item);
                if (response != null) {
                    responses.add(response);
                }
            }
            if (responses.isEmpty()) {
                return ResponseEntity.status(HttpStatus.ACCEPTED).build();
            }
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(responses);
        }
        return badRequest(protocolHandler.invalidRequest(null, "Invalid Request: expected a JSON object or array."));
    }

    private ResponseEntity<JsonNode> respond(ObjectNode response) {
        if (response == null) {
            return ResponseEntity.status(HttpStatus.ACCEPTED).build();
        }
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(response);
    }

    private ResponseEntity<JsonNode> badRequest(JsonNode error) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .contentType(MediaType.APPLICATION_JSON)
                .body(error);
    }
}
