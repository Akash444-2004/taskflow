package com.taskflow.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.taskflow.entity.Comment;

public interface CommentRepository extends JpaRepository<Comment, Long> {

    @EntityGraph(attributePaths = "user")
    List<Comment> findAllByTaskIdOrderByCreatedAtAsc(Long taskId);

    Optional<Comment> findByIdAndUserId(Long commentId, Long userId);

    @EntityGraph(attributePaths = { "user", "task", "task.project" })
    @Query("""
            select c
            from Comment c
            where c.task.project.id in :projectIds
              and c.createdAt >= :fromInstant
              and c.createdAt < :toExclusive
            """)
    List<Comment> findInProjectsCreatedBetween(
            @Param("projectIds") Collection<Long> projectIds,
            @Param("fromInstant") Instant fromInstant,
            @Param("toExclusive") Instant toExclusive
    );

    @EntityGraph(attributePaths = { "user", "task", "task.project", "task.project.owner" })
    @Query("select c from Comment c where c.id = :commentId")
    Optional<Comment> findDetailedById(@Param("commentId") Long commentId);
}
