package com.taskflow.assistant;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.taskflow.security.TaskFlowUserPrincipal;

/**
 * Chat endpoint used by the TaskFlow Copilot page. Protected by the normal API
 * bearer-token authentication and rate limiter.
 */
@RestController
@RequestMapping("/api/assistant")
public class AssistantController {

    private final AgentService agentService;

    public AssistantController(AgentService agentService) {
        this.agentService = agentService;
    }

    @PostMapping("/chat")
    public ChatResponse chat(
            @AuthenticationPrincipal TaskFlowUserPrincipal principal,
            @RequestBody ChatRequest request
    ) {
        return agentService.chat(principal.id(), request);
    }
}
