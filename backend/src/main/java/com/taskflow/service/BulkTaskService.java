package com.taskflow.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.taskflow.dto.task.TaskRequest;
import com.taskflow.dto.task.TaskResponse;
import com.taskflow.enums.TaskPriority;
import com.taskflow.enums.TaskStatus;
import com.taskflow.exception.BadRequestException;

/**
 * Transactional bulk task operations used by Ben's bulk MCP tools.
 *
 * <p>Each item is still validated and permission-checked by {@link TaskService}
 * exactly like a single-task request. All items run in one transaction, so a
 * failure on any item (for example an invalid status transition or a task the
 * user may not delete) rolls back the whole batch instead of leaving a partial
 * change behind.
 */
@Service
public class BulkTaskService {

    public static final int MAX_CREATE_ITEMS = 20;
    public static final int MAX_UPDATE_ITEMS = 50;
    public static final int MAX_DELETE_ITEMS = 50;

    private final TaskService taskService;

    public BulkTaskService(TaskService taskService) {
        this.taskService = taskService;
    }

    @Transactional
    public List<TaskResponse> create(Long projectId, Long userId, List<TaskRequest> requests) {
        if (requests == null || requests.isEmpty() || requests.size() > MAX_CREATE_ITEMS) {
            throw new BadRequestException(
                    "INVALID_BULK_SIZE",
                    "Create between 1 and " + MAX_CREATE_ITEMS + " tasks at a time."
            );
        }
        List<TaskResponse> created = new ArrayList<>();
        for (TaskRequest request : requests) {
            created.add(taskService.create(projectId, userId, request));
        }
        return created;
    }

    @Transactional
    public List<TaskResponse> update(
            Long userId,
            List<Long> taskIds,
            UpdateFields fields
    ) {
        List<Long> ids = validatedIds(taskIds, MAX_UPDATE_ITEMS, "update");
        List<TaskResponse> updated = new ArrayList<>();
        for (Long taskId : ids) {
            TaskResponse current = taskService.get(taskId, userId);
            TaskRequest merged = new TaskRequest(
                    fields.title() != null ? fields.title() : current.title(),
                    fields.descriptionProvided() ? fields.description() : current.description(),
                    fields.assigneeProvided()
                            ? fields.assignedToId()
                            : current.assignedTo() == null ? null : current.assignedTo().id(),
                    fields.priority() != null ? fields.priority() : current.priority(),
                    fields.status() != null ? fields.status() : current.status(),
                    fields.startProvided() ? fields.startDate() : current.startDate(),
                    fields.dueProvided() ? fields.dueDate() : current.dueDate()
            );
            updated.add(taskService.update(taskId, userId, merged));
        }
        return updated;
    }

    @Transactional
    public List<TaskResponse> delete(Long userId, List<Long> taskIds) {
        List<Long> ids = validatedIds(taskIds, MAX_DELETE_ITEMS, "delete");
        List<TaskResponse> deleted = new ArrayList<>();
        for (Long taskId : ids) {
            TaskResponse current = taskService.get(taskId, userId);
            taskService.delete(taskId, userId);
            deleted.add(current);
        }
        return deleted;
    }

    private static List<Long> validatedIds(List<Long> taskIds, int max, String verb) {
        if (taskIds == null || taskIds.isEmpty() || taskIds.size() > max) {
            throw new BadRequestException(
                    "INVALID_BULK_SIZE",
                    "You can " + verb + " between 1 and " + max + " tasks at a time."
            );
        }
        Set<Long> seen = new HashSet<>();
        List<Long> unique = new ArrayList<>();
        for (Long id : taskIds) {
            if (id == null || id < 1) {
                throw new BadRequestException("INVALID_TASK_ID", "Task ids must be positive.");
            }
            if (!seen.add(id)) {
                throw new BadRequestException(
                        "DUPLICATE_TASK_ID",
                        "Each task id can appear only once in a bulk request."
                );
            }
            unique.add(id);
        }
        return unique;
    }

    public record UpdateFields(
            String title,
            String description,
            boolean descriptionProvided,
            Long assignedToId,
            boolean assigneeProvided,
            TaskPriority priority,
            TaskStatus status,
            LocalDate startDate,
            boolean startProvided,
            LocalDate dueDate,
            boolean dueProvided
    ) {
    }
}
