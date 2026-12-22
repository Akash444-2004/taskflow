package com.taskflow.repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.taskflow.entity.AssistantMessage;
import com.taskflow.enums.AssistantMessageRole;

public interface AssistantMessageRepository extends JpaRepository<AssistantMessage, Long> {

    List<AssistantMessage> findAllByConversationIdOrderByCreatedAtAscIdAsc(UUID conversationId);

    @Query("""
            select count(m)
            from AssistantMessage m
            where m.conversation.user.id = :userId
              and m.role = :role
              and m.createdAt >= :since
            """)
    long countRecentForUser(
            @Param("userId") Long userId,
            @Param("role") AssistantMessageRole role,
            @Param("since") Instant since
    );
}
