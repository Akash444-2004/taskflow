package com.taskflow.assistant;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.taskflow.entity.AssistantActionAudit;
import com.taskflow.entity.AssistantPendingAction;
import com.taskflow.repository.AssistantActionAuditRepository;

/**
 * Durable audit trail for Ben approvals. Failed approvals are written in a
 * separate transaction so the audit survives the rollback that keeps the
 * proposal open for the user.
 */
@Service
public class AssistantAuditService {

    private static final int DETAIL_LIMIT = 2000;

    private final AssistantActionAuditRepository repository;

    public AssistantAuditService(AssistantActionAuditRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public void executed(Long userId, UUID conversationId, AssistantPendingAction action, String detail) {
        record(userId, conversationId, action, "EXECUTED", detail);
    }

    @Transactional
    public void cancelled(Long userId, UUID conversationId, AssistantPendingAction action, String detail) {
        record(userId, conversationId, action, "CANCELLED", detail);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void failed(Long userId, UUID conversationId, AssistantPendingAction action, String detail) {
        record(userId, conversationId, action, "FAILED", detail);
    }

    private void record(
            Long userId,
            UUID conversationId,
            AssistantPendingAction action,
            String outcome,
            String detail
    ) {
        AssistantActionAudit audit = new AssistantActionAudit();
        audit.setUserId(userId);
        audit.setConversationId(conversationId);
        audit.setActionId(action.getId());
        audit.setToolName(action.getToolName());
        audit.setArgsJson(action.getArgsJson());
        audit.setOutcome(outcome);
        audit.setDetail(truncate(detail));
        repository.save(audit);
    }

    private static String truncate(String detail) {
        if (detail == null) {
            return null;
        }
        return detail.length() <= DETAIL_LIMIT
                ? detail
                : detail.substring(0, DETAIL_LIMIT - 1) + "\u2026";
    }
}
