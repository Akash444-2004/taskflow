package com.taskflow.assistant;

import java.util.List;

import com.taskflow.mcp.McpTool;

import tools.jackson.databind.node.ObjectNode;

/** A validated write call that should become the conversation's next approval. */
public record PendingProposal(
        McpTool tool,
        ObjectNode args,
        String title,
        String summary,
        List<String> details
) {

    public PendingProposal {
        details = details == null ? List.of() : List.copyOf(details);
    }
}
