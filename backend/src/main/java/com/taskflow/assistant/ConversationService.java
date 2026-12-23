package com.taskflow.assistant;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import com.taskflow.config.AssistantProperties;
import com.taskflow.entity.AssistantConversation;
import com.taskflow.entity.AssistantMessage;
import com.taskflow.entity.AssistantPendingAction;
import com.taskflow.enums.AssistantMessageRole;
import com.taskflow.enums.PendingActionStatus;
import com.taskflow.exception.ApiException;
import com.taskflow.exception.BadRequestException;
import com.taskflow.exception.NotFoundException;
import com.taskflow.repository.AssistantConversationRepository;
import com.taskflow.repository.AssistantMessageRepository;
import com.taskflow.repository.AssistantPendingActionRepository;
import com.taskflow.repository.UserRepository;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Owns Ben conversation history and server-side approvals.
 *
 * <p>Every lookup is scoped by both conversation id and user id. A user who
 * guesses another user's conversation or action id gets a normal not-found
 * response and cannot read, approve or delete anything that is not theirs.
 */
@Service
public class ConversationService {

    private static final int MAX_MESSAGE_LENGTH = 8000;
    private static final int MAX_TITLE_LENGTH = 120;
    private static final int TITLE_PREVIEW_LENGTH = 60;
    private static final int MAX_LLM_HISTORY = 40;

    private final AssistantConversationRepository conversationRepository;
    private final AssistantMessageRepository messageRepository;
    private final AssistantPendingActionRepository pendingActionRepository;
    private final UserRepository userRepository;
    private final AssistantProperties properties;
    private final ObjectMapper objectMapper;

    public ConversationService(
            AssistantConversationRepository conversationRepository,
            AssistantMessageRepository messageRepository,
            AssistantPendingActionRepository pendingActionRepository,
            UserRepository userRepository,
            AssistantProperties properties,
            ObjectMapper objectMapper
    ) {
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.pendingActionRepository = pendingActionRepository;
        this.userRepository = userRepository;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public ConversationDetail create(Long userId, String requestedTitle) {
        if (conversationRepository.countByUserId(userId) >= properties.maxConversations()) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "CONVERSATION_LIMIT",
                    "You have reached the maximum of " + properties.maxConversations()
                            + " saved conversations. Delete an old conversation and try again."
            );
        }
        String title = normalizeTitle(requestedTitle);
        AssistantConversation conversation = new AssistantConversation();
        conversation.setUser(userRepository.getReferenceById(userId));
        conversation.setTitle(title);
        conversationRepository.saveAndFlush(conversation);
        return detail(conversation, null);
    }

    @Transactional(readOnly = true)
    public List<ConversationSummary> list(Long userId) {
        return conversationRepository.findRecentForUser(
                        userId,
                        PageRequest.of(0, properties.maxConversations())
                ).stream()
                .map(conversation -> new ConversationSummary(
                        conversation.getId(),
                        conversation.getTitle(),
                        conversation.getCreatedAt(),
                        conversation.getUpdatedAt()
                ))
                .toList();
    }

    @Transactional
    public ConversationDetail get(Long userId, UUID conversationId) {
        AssistantConversation conversation = requireConversation(userId, conversationId);
        AssistantPendingAction pending = pendingActionRepository
                .findFirstByConversationIdAndUserIdAndStatusOrderByCreatedAtDesc(
                        conversationId,
                        userId,
                        PendingActionStatus.PENDING
                )
                .orElse(null);

        if (pending != null && !pending.getExpiresAt().isAfter(Instant.now())) {
            pending.setStatus(PendingActionStatus.EXPIRED);
            pending.setResolvedAt(Instant.now());
            pendingActionRepository.save(pending);
            pending = null;
        }

        return detail(conversation, pending);
    }

    @Transactional
    public ConversationSummary rename(Long userId, UUID conversationId, String requestedTitle) {
        AssistantConversation conversation = requireConversation(userId, conversationId);
        conversation.setTitle(normalizeTitle(requestedTitle));
        conversation.touch(Instant.now());
        return new ConversationSummary(
                conversation.getId(),
                conversation.getTitle(),
                conversation.getCreatedAt(),
                conversation.getUpdatedAt()
        );
    }

    @Transactional
    public void delete(Long userId, UUID conversationId) {
        AssistantConversation conversation = requireConversation(userId, conversationId);
        conversationRepository.delete(conversation);
    }

    @Transactional
    public AssistantMessage appendUserMessage(Long userId, UUID conversationId, String content) {
        String message = normalizeMessage(content);
        ensureRateLimit(userId);

        AssistantConversation conversation = requireConversation(userId, conversationId);
        Instant now = Instant.now();
        pendingActionRepository.resolveAllForConversation(
                conversationId,
                userId,
                PendingActionStatus.PENDING,
                PendingActionStatus.SUPERSEDED,
                now
        );

        if ("New chat".equals(conversation.getTitle())) {
            conversation.setTitle(titleFrom(message));
        }
        conversation.touch(now);
        conversationRepository.save(conversation);

        AssistantMessage stored = new AssistantMessage();
        stored.setConversation(conversation);
        stored.setRole(AssistantMessageRole.USER);
        stored.setContent(message);
        stored.setToolTraces("[]");
        return messageRepository.saveAndFlush(stored);
    }

    @Transactional
    public AssistantMessage appendAssistantMessage(
            Long userId,
            UUID conversationId,
            String content,
            List<ToolTrace> traces
    ) {
        AssistantConversation conversation = requireConversation(userId, conversationId);
        conversation.touch(Instant.now());
        conversationRepository.save(conversation);

        AssistantMessage stored = new AssistantMessage();
        stored.setConversation(conversation);
        stored.setRole(AssistantMessageRole.ASSISTANT);
        stored.setContent(content == null ? "" : content.trim());
        stored.setToolTraces(serializeTraces(traces));
        return messageRepository.saveAndFlush(stored);
    }

    @Transactional
    public ConversationDetail completeTurn(
            Long userId,
            UUID conversationId,
            String reply,
            List<ToolTrace> traces,
            PendingProposal proposal
    ) {
        AssistantConversation conversation = requireConversation(userId, conversationId);
        Instant now = Instant.now();
        AssistantPendingAction pending = null;

        if (proposal != null) {
            pendingActionRepository.resolveAllForConversation(
                    conversationId,
                    userId,
                    PendingActionStatus.PENDING,
                    PendingActionStatus.SUPERSEDED,
                    now
            );
            pending = new AssistantPendingAction();
            pending.setConversation(conversation);
            pending.setUser(userRepository.getReferenceById(userId));
            pending.setToolName(proposal.tool().name());
            pending.setArgsJson(objectMapper.writeValueAsString(proposal.args()));
            pending.setTitle(proposal.title());
            pending.setSummary(proposal.summary());
            pending.setDetailsJson(serializeDetails(proposal.details()));
            pending.setDestructive(proposal.tool().destructive());
            pending.setStatus(PendingActionStatus.PENDING);
            pending.setExpiresAt(now.plus(properties.pendingActionTtl()));
            pendingActionRepository.saveAndFlush(pending);
        }

        AssistantMessage stored = new AssistantMessage();
        stored.setConversation(conversation);
        stored.setRole(AssistantMessageRole.ASSISTANT);
        stored.setContent(reply == null ? "" : reply.trim());
        stored.setToolTraces(serializeTraces(traces));
        messageRepository.saveAndFlush(stored);

        conversation.touch(now);
        conversationRepository.save(conversation);
        return detail(conversation, pending);
    }

    @Transactional(readOnly = true)
    public java.util.Optional<PendingActionHandle> latestPending(Long userId) {
        return pendingActionRepository
                .findFirstByUserIdAndStatusOrderByCreatedAtDesc(userId, PendingActionStatus.PENDING)
                .map(action -> new PendingActionHandle(
                        action.getConversation().getId(),
                        action.getId(),
                        action.getToolName(),
                        parseArgs(action.getArgsJson()),
                        action.getExpiresAt()
                ));
    }

    public AssistantPendingAction requireAction(
            Long userId,
            UUID conversationId,
            UUID actionId
    ) {
        requireConversation(userId, conversationId);
        return pendingActionRepository
                .findByIdAndConversationIdAndUserId(actionId, conversationId, userId)
                .orElseThrow(() -> new NotFoundException(
                        "APPROVAL_NOT_FOUND",
                        "That proposed change was not found in this conversation."
                ));
    }

    public void ensureActionPending(AssistantPendingAction action, Instant now) {
        if (action.getStatus() != PendingActionStatus.PENDING) {
            throw new BadRequestException(
                    "APPROVAL_NOT_PENDING",
                    "That proposed change is no longer awaiting approval."
            );
        }
        if (!action.getExpiresAt().isAfter(now)) {
            throw new BadRequestException(
                    "APPROVAL_EXPIRED",
                    "That proposed change has expired. Ask Ben to propose it again."
            );
        }
    }

    public void claimForConfirmation(AssistantPendingAction action, Long userId, Instant now) {
        int updated = pendingActionRepository.resolveOne(
                action.getId(),
                userId,
                PendingActionStatus.PENDING,
                PendingActionStatus.CONFIRMED,
                now
        );
        if (updated != 1) {
            throw new BadRequestException(
                    "APPROVAL_NOT_PENDING",
                    "That proposed change has already been handled."
            );
        }
    }

    @Transactional
    public AssistantPendingAction cancelAction(
            Long userId,
            UUID conversationId,
            UUID actionId
    ) {
        AssistantPendingAction action = requireAction(userId, conversationId, actionId);
        if (action.getStatus() != PendingActionStatus.PENDING
                && action.getStatus() != PendingActionStatus.EXPIRED) {
            throw new BadRequestException(
                    "APPROVAL_NOT_PENDING",
                    "That proposed change is no longer awaiting approval."
            );
        }

        Instant now = Instant.now();
        int updated = pendingActionRepository.resolveOne(
                actionId,
                userId,
                action.getStatus(),
                PendingActionStatus.CANCELLED,
                now
        );
        if (updated != 1) {
            throw new BadRequestException(
                    "APPROVAL_NOT_PENDING",
                    "That proposed change has already been handled."
            );
        }
        action.setStatus(PendingActionStatus.CANCELLED);
        action.setResolvedAt(now);

        AssistantConversation conversation = requireConversation(userId, conversationId);
        conversation.touch(now);
        conversationRepository.save(conversation);
        return action;
    }

    @Transactional(readOnly = true)
    public List<LlmMessage> llmHistory(Long userId, UUID conversationId) {
        requireConversation(userId, conversationId);
        List<AssistantMessage> messages =
                messageRepository.findAllByConversationIdOrderByCreatedAtAscIdAsc(conversationId);
        int from = Math.max(0, messages.size() - MAX_LLM_HISTORY);
        List<LlmMessage> history = new ArrayList<>();
        for (AssistantMessage message : messages.subList(from, messages.size())) {
            history.add(new LlmMessage(
                    message.getRole() == AssistantMessageRole.USER ? "user" : "assistant",
                    message.getContent(),
                    null,
                    null
            ));
        }
        return history;
    }

    @Transactional(readOnly = true)
    public ConversationDetail detailFor(Long userId, UUID conversationId) {
        AssistantConversation conversation = requireConversation(userId, conversationId);
        AssistantPendingAction pending = pendingActionRepository
                .findFirstByConversationIdAndUserIdAndStatusOrderByCreatedAtDesc(
                        conversationId,
                        userId,
                        PendingActionStatus.PENDING
                )
                .orElse(null);
        return detail(conversation, pending);
    }

    public ConversationDetail detail(AssistantConversation conversation, AssistantPendingAction pending) {
        List<ConversationMessage> messages = messageRepository
                .findAllByConversationIdOrderByCreatedAtAscIdAsc(conversation.getId())
                .stream()
                .map(this::toConversationMessage)
                .toList();
        return new ConversationDetail(
                conversation.getId(),
                conversation.getTitle(),
                conversation.getCreatedAt(),
                conversation.getUpdatedAt(),
                messages,
                pending == null ? null : toPendingAction(pending)
        );
    }

    public PendingAction toPendingAction(AssistantPendingAction action) {
        JsonNode args = parseArgs(action.getArgsJson());
        return new PendingAction(
                action.getId().toString(),
                action.getToolName(),
                args,
                action.getTitle(),
                action.getSummary(),
                parseDetails(action.getDetailsJson()),
                action.isDestructive(),
                action.getExpiresAt()
        );
    }

    private String serializeDetails(List<String> details) {
        if (details == null || details.isEmpty()) {
            return "[]";
        }
        try {
            return objectMapper.writeValueAsString(details);
        } catch (RuntimeException ex) {
            return "[]";
        }
    }

    private List<String> parseDetails(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            JsonNode root = objectMapper.readTree(json);
            if (root == null || !root.isArray()) {
                return List.of();
            }
            List<String> details = new ArrayList<>();
            for (JsonNode node : root) {
                if (node.isString() && !node.asString().isBlank()) {
                    details.add(node.asString());
                }
            }
            return details;
        } catch (RuntimeException ex) {
            return List.of();
        }
    }

    private JsonNode parseArgs(String json) {
        try {
            JsonNode node = objectMapper.readTree(json);
            return node == null ? objectMapper.createObjectNode() : node;
        } catch (RuntimeException ex) {
            return objectMapper.createObjectNode();
        }
    }

    private ConversationMessage toConversationMessage(AssistantMessage message) {
        return new ConversationMessage(
                "m-" + message.getId(),
                message.getRole() == AssistantMessageRole.USER ? "user" : "assistant",
                message.getContent(),
                parseTraces(message.getToolTraces()),
                message.getCreatedAt()
        );
    }

    private List<ToolTrace> parseTraces(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            JsonNode root = objectMapper.readTree(json);
            if (!root.isArray()) {
                return List.of();
            }
            List<ToolTrace> traces = new ArrayList<>();
            for (JsonNode node : root) {
                traces.add(new ToolTrace(
                        node.path("tool").asString(""),
                        node.get("args"),
                        node.path("ok").asBoolean(false),
                        node.path("resultPreview").asString("")
                ));
            }
            return traces;
        } catch (RuntimeException ex) {
            return List.of();
        }
    }

    private String serializeTraces(List<ToolTrace> traces) {
        if (traces == null || traces.isEmpty()) {
            return "[]";
        }
        try {
            return objectMapper.writeValueAsString(traces);
        } catch (RuntimeException ex) {
            return "[]";
        }
    }

    private AssistantConversation requireConversation(Long userId, UUID conversationId) {
        if (conversationId == null) {
            throw new NotFoundException("CONVERSATION_NOT_FOUND", "Conversation not found.");
        }
        return conversationRepository.findByIdAndUserId(conversationId, userId)
                .orElseThrow(() -> new NotFoundException(
                        "CONVERSATION_NOT_FOUND",
                        "Conversation not found."
                ));
    }

    private void ensureRateLimit(Long userId) {
        // Serialize concurrent sends from the same user while we count recent
        // messages, so two simultaneous requests cannot both slip past the limit.
        userRepository.findByIdForUpdate(userId);
        long recent = messageRepository.countRecentForUser(
                userId,
                AssistantMessageRole.USER,
                Instant.now().minus(Duration.ofMinutes(1))
        );
        if (recent >= properties.chatPerMinute()) {
            throw new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "ASSISTANT_RATE_LIMITED",
                    "You're sending messages too quickly. Please wait a minute and try again."
            );
        }
    }

    private static String normalizeMessage(String content) {
        if (!StringUtils.hasText(content)) {
            throw new BadRequestException("INVALID_REQUEST", "A message is required.");
        }
        String normalized = content.trim();
        if (normalized.length() > MAX_MESSAGE_LENGTH) {
            throw new BadRequestException(
                    "INVALID_REQUEST",
                    "Each message must be at most " + MAX_MESSAGE_LENGTH + " characters."
            );
        }
        return normalized;
    }

    private static String normalizeTitle(String title) {
        if (!StringUtils.hasText(title)) {
            return "New chat";
        }
        String normalized = title.trim().replaceAll("\\s+", " ");
        if (normalized.length() > MAX_TITLE_LENGTH) {
            normalized = normalized.substring(0, MAX_TITLE_LENGTH - 1) + "\u2026";
        }
        return normalized;
    }

    private static String titleFrom(String content) {
        String normalized = content.trim().replaceAll("\\s+", " ");
        if (normalized.length() > TITLE_PREVIEW_LENGTH) {
            normalized = normalized.substring(0, TITLE_PREVIEW_LENGTH - 1).trim() + "\u2026";
        }
        return normalizeTitle(normalized.isEmpty() ? "New chat" : normalized);
    }
}
