package com.taskflow.repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.taskflow.entity.Task;
import com.taskflow.enums.TaskPriority;
import com.taskflow.enums.TaskStatus;

public interface TaskRepository extends JpaRepository<Task, Long> {

    @EntityGraph(attributePaths = { "assignedTo", "createdBy" })
    Page<Task> findByProjectId(Long projectId, Pageable pageable);

    @EntityGraph(attributePaths = { "project", "assignedTo", "createdBy" })
    Page<Task> findByAssignedToId(Long userId, Pageable pageable);

    @EntityGraph(attributePaths = { "project", "assignedTo", "createdBy" })
    Optional<Task> findByIdAndProjectId(Long taskId, Long projectId);

    @EntityGraph(attributePaths = { "project", "project.owner", "assignedTo", "createdBy" })
    @Query("select t from Task t where t.id = :taskId")
    Optional<Task> findDetailedById(@Param("taskId") Long taskId);

    @EntityGraph(attributePaths = { "assignedTo", "createdBy" })
    @Query("""
            select t
            from Task t
            where t.project.id = :projectId
              and (:status is null or t.status = :status)
              and (:priority is null or t.priority = :priority)
              and (:assigneeId is null or t.assignedTo.id = :assigneeId)
              and (
                    :pattern is null
                    or lower(t.title) like :pattern
                    or lower(t.description) like :pattern
              )
            """)
    Page<Task> search(
            @Param("projectId") Long projectId,
            @Param("status") TaskStatus status,
            @Param("priority") TaskPriority priority,
            @Param("assigneeId") Long assigneeId,
            @Param("pattern") String pattern,
            Pageable pageable
    );

    @EntityGraph(attributePaths = { "project", "project.owner", "assignedTo", "createdBy" })
    @Query("""
            select t
            from Task t
            where t.assignedTo.id = :userId
              and (
                    t.project.owner.id = :userId
                    or exists (
                        select 1
                        from ProjectMember pm
                        where pm.project.id = t.project.id
                          and pm.user.id = :userId
                    )
              )
              and (:status is null or t.status = :status)
            """)
    Page<Task> findAssignedToUser(
            @Param("userId") Long userId,
            @Param("status") TaskStatus status,
            Pageable pageable
    );

    @EntityGraph(attributePaths = { "project", "project.owner", "assignedTo", "createdBy" })
    @Query("""
            select t
            from Task t
            where t.assignedTo.id = :userId
              and (
                    t.project.owner.id = :userId
                    or exists (
                        select 1
                        from ProjectMember pm
                        where pm.project.id = t.project.id
                          and pm.user.id = :userId
                    )
              )
              and t.status <> :completed
              and t.dueDate is not null
            order by t.dueDate asc
            """)
    List<Task> findUpcomingForUser(
            @Param("userId") Long userId,
            @Param("completed") TaskStatus completed,
            Pageable pageable
    );

    @Query("""
            select count(t) as totalCount,
                   count(case when t.status = :completed then 1 else null end) as completedCount,
                   count(case when t.dueDate < :today and t.status <> :completed then 1 else null end)
                       as overdueCount,
                   count(case when t.dueDate between :today and :dueThrough
                                   and t.status <> :completed then 1 else null end) as dueSoonCount,
                   count(case when t.status = :todo then 1 else null end) as todoCount,
                   count(case when t.status = :inProgress then 1 else null end) as inProgressCount
            from Task t
            where t.assignedTo.id = :userId
              and (
                    t.project.owner.id = :userId
                    or exists (
                        select 1
                        from ProjectMember pm
                        where pm.project.id = t.project.id
                          and pm.user.id = :userId
                    )
              )
            """)
    AssignedTaskStats dashboardStats(
            @Param("userId") Long userId,
            @Param("today") LocalDate today,
            @Param("dueThrough") LocalDate dueThrough,
            @Param("completed") TaskStatus completed,
            @Param("todo") TaskStatus todo,
            @Param("inProgress") TaskStatus inProgress
    );

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update Task t
            set t.assignedTo = null,
                t.updatedAt = current_timestamp
            where t.project.id = :projectId
              and t.assignedTo.id = :userId
            """)
    int unassignFromProjectMember(
            @Param("projectId") Long projectId,
            @Param("userId") Long userId
    );

    long countByProjectId(Long projectId);

    long countByProjectIdAndStatus(Long projectId, TaskStatus status);

    long countByAssignedToId(Long userId);

    long countByAssignedToIdAndStatus(Long userId, TaskStatus status);

    long countByAssignedToIdAndDueDateBetweenAndStatusNot(
            Long userId,
            LocalDate from,
            LocalDate to,
            TaskStatus status
    );

    long countByStatus(TaskStatus status);

    long countByAssignedToIdAndDueDateBeforeAndStatusNot(
            Long userId,
            LocalDate date,
            TaskStatus status
    );

    @Query("""
            select t.project.id as projectId,
                   count(t) as taskCount,
                   sum(case when t.status = :completed then 1 else 0 end) as completedTaskCount
            from Task t
            where t.project.id in :projectIds
            group by t.project.id
            """)
    List<ProjectTaskCount> countByProjectIds(
            @Param("projectIds") Collection<Long> projectIds,
            @Param("completed") TaskStatus completed
    );

    interface ProjectTaskCount {
        Long getProjectId();

        Long getTaskCount();

        Long getCompletedTaskCount();
    }

    interface AssignedTaskStats {
        Long getTotalCount();

        Long getCompletedCount();

        Long getOverdueCount();

        Long getDueSoonCount();

        Long getTodoCount();

        Long getInProgressCount();
    }
}
