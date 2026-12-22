package com.taskflow.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.taskflow.entity.AssistantConversation;

public interface AssistantConversationRepository extends JpaRepository<AssistantConversation, UUID> {

    Optional<AssistantConversation> findByIdAndUserId(UUID id, Long userId);

    long countByUserId(Long userId);

    @Query("""
            select c
            from AssistantConversation c
            where c.user.id = :userId
            order by c.updatedAt desc, c.createdAt desc
            """)
    List<AssistantConversation> findRecentForUser(@Param("userId") Long userId, Pageable pageable);
}
