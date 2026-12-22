package com.taskflow.assistant;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.taskflow.security.TaskFlowUserPrincipal;

/**
 * Ben's conversation API. Every endpoint is scoped to the signed-in user, so
 * one account can never read, approve or delete another account's chat.
 */
@RestController
@RequestMapping("/api/assistant")
public class AssistantController {

    private final AgentService agentService;
    private final ConversationService conversationService;

    public AssistantController(
            AgentService agentService,
            ConversationService conversationService
    ) {
        this.agentService = agentService;
        this.conversationService = conversationService;
    }

    @GetMapping("/conversations")
    public List<ConversationSummary> listConversations(
            @AuthenticationPrincipal TaskFlowUserPrincipal principal
    ) {
        return conversationService.list(principal.id());
    }

    @PostMapping("/conversations")
    @ResponseStatus(HttpStatus.CREATED)
    public ConversationDetail createConversation(
            @AuthenticationPrincipal TaskFlowUserPrincipal principal,
            @RequestBody(required = false) RenameConversationRequest request
    ) {
        return conversationService.create(
                principal.id(),
                request == null ? null : request.title()
        );
    }

    @GetMapping("/conversations/{conversationId}")
    public ConversationDetail getConversation(
            @AuthenticationPrincipal TaskFlowUserPrincipal principal,
            @PathVariable UUID conversationId
    ) {
        return conversationService.get(principal.id(), conversationId);
    }

    @PatchMapping("/conversations/{conversationId}")
    public ConversationSummary renameConversation(
            @AuthenticationPrincipal TaskFlowUserPrincipal principal,
            @PathVariable UUID conversationId,
            @RequestBody RenameConversationRequest request
    ) {
        return conversationService.rename(
                principal.id(),
                conversationId,
                request == null ? null : request.title()
        );
    }

    @DeleteMapping("/conversations/{conversationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteConversation(
            @AuthenticationPrincipal TaskFlowUserPrincipal principal,
            @PathVariable UUID conversationId
    ) {
        conversationService.delete(principal.id(), conversationId);
    }

    @PostMapping("/conversations/{conversationId}/messages")
    public ConversationDetail sendMessage(
            @AuthenticationPrincipal TaskFlowUserPrincipal principal,
            @PathVariable UUID conversationId,
            @RequestBody SendMessageRequest request
    ) {
        return agentService.sendMessage(
                principal.id(),
                conversationId,
                request == null ? null : request.content()
        );
    }

    @PostMapping("/conversations/{conversationId}/actions/{actionId}/confirm")
    public ConversationDetail confirmAction(
            @AuthenticationPrincipal TaskFlowUserPrincipal principal,
            @PathVariable UUID conversationId,
            @PathVariable UUID actionId
    ) {
        return agentService.confirmAction(principal.id(), conversationId, actionId);
    }

    @PostMapping("/conversations/{conversationId}/actions/{actionId}/cancel")
    public ConversationDetail cancelAction(
            @AuthenticationPrincipal TaskFlowUserPrincipal principal,
            @PathVariable UUID conversationId,
            @PathVariable UUID actionId
    ) {
        return agentService.cancelAction(principal.id(), conversationId, actionId);
    }

    /**
     * Original stateless chat endpoint kept for compatibility. It still stores
     * the conversation and only approves server-owned proposals.
     */
    @PostMapping("/chat")
    public ChatResponse chat(
            @AuthenticationPrincipal TaskFlowUserPrincipal principal,
            @RequestBody ChatRequest request
    ) {
        return agentService.chat(principal.id(), request);
    }
}
