package com.taskflow.repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.taskflow.entity.AssistantPendingAction;
import com.taskflow.enums.PendingActionStatus;

public interface AssistantPendingActionRepository
        extends JpaRepository<AssistantPendingAction, UUID> {

    Optional<AssistantPendingAction> findByIdAndConversationIdAndUserId(
            UUID id,
            UUID conversationId,
            Long userId
    );

    Optional<AssistantPendingAction> findFirstByConversationIdAndUserIdAndStatusOrderByCreatedAtDesc(
            UUID conversationId,
            Long userId,
            PendingActionStatus status
    );

    Optional<AssistantPendingAction> findFirstByUserIdAndStatusOrderByCreatedAtDesc(
            Long userId,
            PendingActionStatus status
    );

    @Modifying(flushAutomatically = true)
    @Query("""
            update AssistantPendingAction a
            set a.status = :next, a.resolvedAt = :now
            where a.conversation.id = :conversationId
              and a.user.id = :userId
              and a.status = :current
            """)
    int resolveAllForConversation(
            @Param("conversationId") UUID conversationId,
            @Param("userId") Long userId,
            @Param("current") PendingActionStatus current,
            @Param("next") PendingActionStatus next,
            @Param("now") Instant now
    );

    @Modifying(flushAutomatically = true)
    @Query("""
            update AssistantPendingAction a
            set a.status = :next, a.resolvedAt = :now
            where a.id = :id
              and a.user.id = :userId
              and a.status = :current
            """)
    int resolveOne(
            @Param("id") UUID id,
            @Param("userId") Long userId,
            @Param("current") PendingActionStatus current,
            @Param("next") PendingActionStatus next,
            @Param("now") Instant now
    );
}
