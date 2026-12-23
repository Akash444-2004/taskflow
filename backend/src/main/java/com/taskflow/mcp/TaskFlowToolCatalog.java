package com.taskflow.mcp;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import com.taskflow.dto.comment.CommentRequest;
import com.taskflow.dto.comment.CommentResponse;
import com.taskflow.dto.common.PageResponse;
import com.taskflow.dto.project.AddProjectMemberRequest;
import com.taskflow.dto.project.ProjectMemberResponse;
import com.taskflow.dto.project.ProjectRequest;
import com.taskflow.dto.project.ProjectResponse;
import com.taskflow.dto.task.TaskRequest;
import com.taskflow.dto.task.TaskResponse;
import com.taskflow.dto.user.UserSummary;
import com.taskflow.entity.Project;
import com.taskflow.entity.Task;
import com.taskflow.enums.ProjectStatus;
import com.taskflow.enums.TaskPriority;
import com.taskflow.enums.TaskStatus;
import com.taskflow.service.BulkTaskService;
import com.taskflow.service.CommentService;
import com.taskflow.service.DashboardService;
import com.taskflow.service.ProjectService;
import com.taskflow.service.ReportService;
import com.taskflow.service.TaskService;
import com.taskflow.service.UserService;

/**
 * Defines the TaskFlow MCP tools. Every handler receives the signed-in user's
 * id and delegates to the regular TaskFlow services, so membership rules,
 * owner checks, validation and status transitions apply exactly as they do in
 * the REST API. The agent never touches repositories or the database directly.
 */
@Component
public class TaskFlowToolCatalog {

    private static final List<String> TASK_STATUS_VALUES = List.of("TODO", "IN_PROGRESS", "COMPLETED");
    private static final List<String> TASK_PRIORITY_VALUES = List.of("LOW", "MEDIUM", "HIGH");
    private static final List<String> PROJECT_STATUS_VALUES =
            List.of("PLANNING", "ACTIVE", "ON_HOLD", "COMPLETED");
    private static final int DUE_SOON_DAYS = 7;
    private static final String DATE_DESCRIPTION = "ISO date (YYYY-MM-DD).";
    private static final String ASSIGNMENT_NOTE =
            "TaskFlow enforces one-step status transitions: TODO -> IN_PROGRESS, "
                    + "IN_PROGRESS -> TODO or COMPLETED, COMPLETED -> IN_PROGRESS.";
    private static final Pattern EMAIL = Pattern.compile(
            "^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$"
    );

    private final TaskService taskService;
    private final ProjectService projectService;
    private final DashboardService dashboardService;
    private final UserService userService;
    private final CommentService commentService;
    private final ReportService reportService;
    private final BulkTaskService bulkTaskService;
    private final List<McpTool> tools;

    public TaskFlowToolCatalog(
            TaskService taskService,
            ProjectService projectService,
            DashboardService dashboardService,
            UserService userService,
            CommentService commentService,
            ReportService reportService,
            BulkTaskService bulkTaskService
    ) {
        this.taskService = taskService;
        this.projectService = projectService;
        this.dashboardService = dashboardService;
        this.userService = userService;
        this.commentService = commentService;
        this.reportService = reportService;
        this.bulkTaskService = bulkTaskService;
        this.tools = buildTools();
    }

    public List<McpTool> tools() {
        return tools;
    }

    private List<McpTool> buildTools() {
        return List.of(
                read(
                        "taskflow_whoami",
                        "Who am I",
                        "Return the signed-in TaskFlow user. Use it to resolve 'me' and 'my tasks'.",
                        ToolSchemas.object(ToolSchemas.props(), List.of()),
                        (userId, args) -> userService.getById(userId)
                ),
                read(
                        "taskflow_list_projects",
                        "List projects",
                        "List projects the signed-in user belongs to, most recently updated first. "
                                + "Use this to find a project id before listing tasks, managing members "
                                + "or changing a project.",
                        ToolSchemas.object(ToolSchemas.props(
                                "status", ToolSchemas.enumString("Filter by project status.", PROJECT_STATUS_VALUES),
                                "search", ToolSchemas.string("Match project name or description.", null, 100),
                                "limit", ToolSchemas.integer("Maximum projects (default 20).", 1, 50)
                        ), List.of()),
                        (userId, args) -> {
                            ProjectStatus status = args.optionalEnum("status", ProjectStatus.class);
                            String search = args.optionalString("search");
                            int limit = args.optionalInt("limit", 1, 50, 20);
                            PageResponse<ProjectResponse> page = projectService.list(
                                    userId,
                                    status,
                                    search,
                                    PageRequest.of(0, limit, Sort.by(Sort.Direction.DESC, Project::getUpdatedAt))
                            );
                            Map<String, Object> result = new LinkedHashMap<>();
                            result.put("total", page.totalElements());
                            result.put("projects", page.content());
                            return result;
                        }
                ),
                read(
                        "taskflow_get_project",
                        "Get project",
                        "Get one project by id, including its status, owner and task counts.",
                        ToolSchemas.object(ToolSchemas.props(
                                "projectId", ToolSchemas.integer("TaskFlow project id.", 1, Long.MAX_VALUE)
                        ), List.of("projectId")),
                        (userId, args) -> projectService.get(args.requiredLong("projectId"), userId)
                ),
                read(
                        "taskflow_project_summary",
                        "Summarize project",
                        "Get a project with its members, task counts, overdue tasks and tasks due in the "
                                + "next 7 days. Use this for 'summarize project X' and status questions.",
                        ToolSchemas.object(ToolSchemas.props(
                                "projectId", ToolSchemas.integer("TaskFlow project id.", 1, Long.MAX_VALUE)
                        ), List.of("projectId")),
                        (userId, args) -> projectSummary(userId, args.requiredLong("projectId"))
                ),
                read(
                        "taskflow_list_members",
                        "List project members",
                        "List the members of a project with their user ids and emails. Use the ids to "
                                + "assign a task or remove a member.",
                        ToolSchemas.object(ToolSchemas.props(
                                "projectId", ToolSchemas.integer("TaskFlow project id.", 1, Long.MAX_VALUE)
                        ), List.of("projectId")),
                        (userId, args) -> projectService.listMembers(args.requiredLong("projectId"), userId)
                ),
                read(
                        "taskflow_list_tasks",
                        "List tasks",
                        "List tasks with optional filters. Pass projectId to scope to one project; without it "
                                + "the tool searches every project the user belongs to. " + ASSIGNMENT_NOTE,
                        ToolSchemas.object(ToolSchemas.props(
                                "projectId", ToolSchemas.integer("Scope to one project.", 1, Long.MAX_VALUE),
                                "status", ToolSchemas.enumString("Filter by task status.", TASK_STATUS_VALUES),
                                "priority", ToolSchemas.enumString("Filter by priority.", TASK_PRIORITY_VALUES),
                                "assignedToId", ToolSchemas.integer("Filter by assignee user id.", 1, Long.MAX_VALUE),
                                "assignedToMe", ToolSchemas.bool("Only tasks assigned to the signed-in user."),
                                "openOnly", ToolSchemas.bool(
                                        "Only outstanding tasks (TODO or IN_PROGRESS), excluding completed."
                                ),
                                "search", ToolSchemas.string("Match title, project or description.", null, 160),
                                "limit", ToolSchemas.integer("Maximum tasks (default 100).", 1, 200)
                        ), List.of()),
                        (userId, args) -> {
                            Long projectId = args.optionalLong("projectId", 1, Long.MAX_VALUE);
                            TaskStatus status = args.optionalEnum("status", TaskStatus.class);
                            TaskPriority priority = args.optionalEnum("priority", TaskPriority.class);
                            Long assignedToId = args.optionalLong("assignedToId", 1, Long.MAX_VALUE);
                            boolean assignedToMe = args.optionalBoolean("assignedToMe", false);
                            boolean openOnly = args.optionalBoolean("openOnly", false);
                            String search = args.optionalString("search");
                            int limit = args.optionalInt("limit", 1, 200, 100);

                            List<TaskResponse> tasks;
                            if (projectId != null) {
                                tasks = taskService.list(
                                        projectId,
                                        userId,
                                        status,
                                        priority,
                                        assignedToId,
                                        search,
                                        openOnly,
                                        PageRequest.of(0, limit, Sort.by(Sort.Direction.ASC, Task::getCreatedAt))
                                ).content();
                            } else if (assignedToMe) {
                                Predicate<TaskResponse> filter = localFilter(priority, assignedToId, search);
                                if (openOnly) {
                                    filter = filter.and(task -> task.status() != TaskStatus.COMPLETED);
                                }
                                tasks = taskService.assignedToMe(
                                                userId,
                                                status,
                                                PageRequest.of(0, 100, Sort.by(Sort.Direction.ASC, Task::getDueDate))
                                        ).content().stream()
                                        .filter(filter)
                                        .limit(limit)
                                        .toList();
                            } else {
                                tasks = listAcrossProjects(
                                        userId,
                                        status,
                                        priority,
                                        assignedToId,
                                        search,
                                        openOnly,
                                        limit
                                );
                            }
                            return taskList(tasks);
                        }
                ),
                read(
                        "taskflow_my_tasks",
                        "My tasks",
                        "List tasks assigned to the signed-in user, soonest due date first. Use this for "
                                + "'what should I work on' and 'my tasks' questions.",
                        ToolSchemas.object(ToolSchemas.props(
                                "status", ToolSchemas.enumString("Filter by task status.", TASK_STATUS_VALUES),
                                "limit", ToolSchemas.integer("Maximum tasks (default 50).", 1, 100)
                        ), List.of()),
                        (userId, args) -> {
                            TaskStatus status = args.optionalEnum("status", TaskStatus.class);
                            int limit = args.optionalInt("limit", 1, 100, 50);
                            PageResponse<TaskResponse> page = taskService.assignedToMe(
                                    userId,
                                    status,
                                    PageRequest.of(0, limit, Sort.by(Sort.Direction.ASC, Task::getDueDate))
                            );
                            Map<String, Object> result = taskList(page.content());
                            result.put("total", page.totalElements());
                            return result;
                        }
                ),
                read(
                        "taskflow_overdue_tasks",
                        "Overdue tasks",
                        "List open tasks whose due date is before today, oldest first. "
                                + "Optionally scope to one project.",
                        ToolSchemas.object(ToolSchemas.props(
                                "projectId", ToolSchemas.integer("Scope to one project.", 1, Long.MAX_VALUE),
                                "limit", ToolSchemas.integer("Maximum tasks (default 50).", 1, 100)
                        ), List.of()),
                        (userId, args) -> {
                            Long projectId = args.optionalLong("projectId", 1, Long.MAX_VALUE);
                            int limit = args.optionalInt("limit", 1, 100, 50);
                            List<TaskResponse> candidates = projectId != null
                                    ? taskService.list(
                                            projectId,
                                            userId,
                                            null,
                                            null,
                                            null,
                                            null,
                                            PageRequest.of(0, 200, Sort.by(Sort.Direction.ASC, Task::getDueDate))
                                    ).content()
                                    : listAcrossProjects(userId, null, null, null, null, false, 200);
                            LocalDate today = LocalDate.now();
                            List<TaskResponse> overdue = candidates.stream()
                                    .filter(task -> task.status() != TaskStatus.COMPLETED)
                                    .filter(task -> task.dueDate() != null && task.dueDate().isBefore(today))
                                    .sorted(Comparator.comparing(TaskResponse::dueDate))
                                    .limit(limit)
                                    .toList();
                            return taskList(overdue);
                        }
                ),
                read(
                        "taskflow_dashboard",
                        "Dashboard",
                        "Get the user's dashboard: project and task counts, tasks by status, overdue and "
                                + "due-soon counts, upcoming tasks and recent projects.",
                        ToolSchemas.object(ToolSchemas.props(), List.of()),
                        (userId, args) -> dashboardService.get(userId)
                ),
                read(
                        "taskflow_activity_report",
                        "Activity report",
                        "Analyze project and personal activity for an inclusive ISO date range "
                                + "(YYYY-MM-DD). Returns tasks created, updated, completed (estimated; "
                                + "TaskFlow has no completion timestamp), comments, and the signed-in "
                                + "user's open/overdue workload across every accessible project.",
                        ToolSchemas.object(ToolSchemas.props(
                                "from", ToolSchemas.string("Inclusive start date. " + DATE_DESCRIPTION, 10, 10),
                                "to", ToolSchemas.string("Inclusive end date. " + DATE_DESCRIPTION, 10, 10)
                        ), List.of("from", "to")),
                        (userId, args) -> reportService.activityReport(
                                userId,
                                args.requiredDate("from"),
                                args.requiredDate("to")
                        )
                ),
                read(
                        "taskflow_team_ranking",
                        "Team ranking",
                        "Compare members' workload across every accessible project (or one project): "
                                + "project roles, assigned/open/completed/overdue tasks. Ordered by "
                                + "completed tasks, then fewer open tasks, then name; no invented score.",
                        ToolSchemas.object(ToolSchemas.props(
                                "projectId", ToolSchemas.integer(
                                        "Optional project id; omit to include all accessible projects.",
                                        1,
                                        Long.MAX_VALUE
                                )
                        ), List.of()),
                        (userId, args) -> reportService.teamRanking(
                                userId,
                                args.optionalLong("projectId", 1, Long.MAX_VALUE)
                        )
                ),
                read(
                        "taskflow_get_task",
                        "Get task",
                        "Get one task by id with its description, assignee, dates and status.",
                        ToolSchemas.object(ToolSchemas.props(
                                "taskId", ToolSchemas.integer("TaskFlow task id.", 1, Long.MAX_VALUE)
                        ), List.of("taskId")),
                        (userId, args) -> taskService.get(args.requiredLong("taskId"), userId)
                ),
                read(
                        "taskflow_list_comments",
                        "List task comments",
                        "List comments on a task, oldest first. Use this before deleting a comment or when "
                                + "the user asks what people discussed on a task.",
                        ToolSchemas.object(ToolSchemas.props(
                                "taskId", ToolSchemas.integer("Task whose comments should be listed.", 1, Long.MAX_VALUE)
                        ), List.of("taskId")),
                        (userId, args) -> commentService.list(args.requiredLong("taskId"), userId)
                ),
                write(
                        "taskflow_create_task",
                        "Create task",
                        "Create a task in a project. Resolve the projectId first with taskflow_list_projects. "
                                + DATE_DESCRIPTION,
                        ToolSchemas.object(ToolSchemas.props(
                                "projectId", ToolSchemas.integer("Project that will own the task.", 1, Long.MAX_VALUE),
                                "title", ToolSchemas.string("Short task title.", 2, 160),
                                "description", ToolSchemas.string("Optional details.", null, 5000),
                                "priority", ToolSchemas.enumString("Defaults to MEDIUM.", TASK_PRIORITY_VALUES),
                                "status", ToolSchemas.enumString("Defaults to TODO.", TASK_STATUS_VALUES),
                                "startDate", ToolSchemas.string("Optional start date. " + DATE_DESCRIPTION),
                                "dueDate", ToolSchemas.string("Optional due date. " + DATE_DESCRIPTION),
                                "assignedToId", ToolSchemas.integer(
                                        "Optional assignee user id from taskflow_list_members.", 1, Long.MAX_VALUE
                                )
                        ), List.of("projectId", "title")),
                        false,
                        false,
                        TaskFlowToolCatalog::validateCreateTask,
                        (userId, args) -> {
                            Long projectId = args.requiredLong("projectId");
                            TaskRequest request = new TaskRequest(
                                    args.requiredString("title", 2, 160),
                                    args.optionalString("description", 5000),
                                    args.optionalLong("assignedToId", 1, Long.MAX_VALUE),
                                    args.optionalEnum("priority", TaskPriority.class),
                                    args.optionalEnum("status", TaskStatus.class),
                                    args.optionalDate("startDate"),
                                    args.optionalDate("dueDate")
                            );
                            TaskResponse task = taskService.create(projectId, userId, request);
                            Map<String, Object> result = new LinkedHashMap<>();
                            result.put("created", true);
                            result.put("task", task);
                            return result;
                        }
                ),
                write(
                        "taskflow_update_task",
                        "Update task",
                        "Change a task's status, priority, assignee, title, description or dates. Only send "
                                + "the fields that should change. " + ASSIGNMENT_NOTE,
                        ToolSchemas.object(ToolSchemas.props(
                                "taskId", ToolSchemas.integer("Task to update.", 1, Long.MAX_VALUE),
                                "title", ToolSchemas.string("New title.", 2, 160),
                                "description", ToolSchemas.string("New description.", null, 5000),
                                "status", ToolSchemas.enumString("New status.", TASK_STATUS_VALUES),
                                "priority", ToolSchemas.enumString("New priority.", TASK_PRIORITY_VALUES),
                                "assignedToId", ToolSchemas.nullable(ToolSchemas.integer(
                                        "New assignee user id, or null to unassign.", 1, Long.MAX_VALUE
                                )),
                                "startDate", ToolSchemas.nullable(
                                        ToolSchemas.string("New start date, or null to clear. " + DATE_DESCRIPTION)
                                ),
                                "dueDate", ToolSchemas.nullable(
                                        ToolSchemas.string("New due date, or null to clear. " + DATE_DESCRIPTION)
                                )
                        ), List.of("taskId")),
                        true,
                        false,
                        TaskFlowToolCatalog::validateUpdateTask,
                        (userId, args) -> updateTask(userId, args)
                ),
                write(
                        "taskflow_bulk_create_tasks",
                        "Bulk create tasks",
                        "Create 1 to " + BulkTaskService.MAX_CREATE_ITEMS + " tasks in one approved, "
                                + "atomic change in a single project. Each task has its own title and "
                                + "optional fields. " + DATE_DESCRIPTION,
                        ToolSchemas.object(ToolSchemas.props(
                                "projectId", ToolSchemas.integer(
                                        "Project that will own all the tasks.", 1, Long.MAX_VALUE
                                ),
                                "tasks", ToolSchemas.array(
                                        ToolSchemas.object(ToolSchemas.props(
                                                "title", ToolSchemas.string("Short task title.", 2, 160),
                                                "description", ToolSchemas.string("Optional details.", null, 5000),
                                                "priority", ToolSchemas.enumString(
                                                        "Defaults to MEDIUM.", TASK_PRIORITY_VALUES
                                                ),
                                                "status", ToolSchemas.enumString(
                                                        "Defaults to TODO.", TASK_STATUS_VALUES
                                                ),
                                                "startDate", ToolSchemas.string(
                                                        "Optional start date. " + DATE_DESCRIPTION
                                                ),
                                                "dueDate", ToolSchemas.string(
                                                        "Optional due date. " + DATE_DESCRIPTION
                                                ),
                                                "assignedToId", ToolSchemas.integer(
                                                        "Optional assignee user id from taskflow_list_members.",
                                                        1,
                                                        Long.MAX_VALUE
                                                )
                                        ), List.of("title")),
                                        "Tasks to create.",
                                        1,
                                        BulkTaskService.MAX_CREATE_ITEMS
                                )
                        ), List.of("projectId", "tasks")),
                        false,
                        false,
                        TaskFlowToolCatalog::validateBulkCreateTasks,
                        (userId, args) -> bulkCreateTasks(userId, args)
                ),
                write(
                        "taskflow_bulk_update_tasks",
                        "Bulk update tasks",
                        "Update 1 to " + BulkTaskService.MAX_UPDATE_ITEMS + " tasks with the same "
                                + "changes in one approved, atomic change. Send only the fields that "
                                + "should change; every task must pass the normal permission and "
                                + "status-transition rules or nothing is changed. " + ASSIGNMENT_NOTE,
                        ToolSchemas.object(ToolSchemas.props(
                                "taskIds", ToolSchemas.array(
                                        ToolSchemas.integer("Task id.", 1, Long.MAX_VALUE),
                                        "Distinct task ids to update (all must be accessible).",
                                        1,
                                        BulkTaskService.MAX_UPDATE_ITEMS
                                ),
                                "status", ToolSchemas.enumString("New status for every listed task.", TASK_STATUS_VALUES),
                                "priority", ToolSchemas.enumString(
                                        "New priority for every listed task.", TASK_PRIORITY_VALUES
                                ),
                                "assignedToId", ToolSchemas.nullable(ToolSchemas.integer(
                                        "New assignee user id for every listed task, or null to unassign.",
                                        1,
                                        Long.MAX_VALUE
                                )),
                                "startDate", ToolSchemas.nullable(
                                        ToolSchemas.string("New start date, or null to clear. " + DATE_DESCRIPTION)
                                ),
                                "dueDate", ToolSchemas.nullable(
                                        ToolSchemas.string("New due date, or null to clear. " + DATE_DESCRIPTION)
                                )
                        ), List.of("taskIds")),
                        false,
                        false,
                        TaskFlowToolCatalog::validateBulkUpdateTasks,
                        (userId, args) -> bulkUpdateTasks(userId, args)
                ),
                write(
                        "taskflow_bulk_delete_tasks",
                        "Bulk delete tasks",
                        "Permanently delete 1 to " + BulkTaskService.MAX_DELETE_ITEMS + " tasks and "
                                + "their comments in one approved, atomic change. Every task must be "
                                + "deletable by the signed-in user or nothing is deleted. Cannot be undone.",
                        ToolSchemas.object(ToolSchemas.props(
                                "taskIds", ToolSchemas.array(
                                        ToolSchemas.integer("Task id.", 1, Long.MAX_VALUE),
                                        "Distinct task ids to delete.",
                                        1,
                                        BulkTaskService.MAX_DELETE_ITEMS
                                )
                        ), List.of("taskIds")),
                        false,
                        true,
                        args -> args.requiredLongArray(
                                "taskIds",
                                1,
                                BulkTaskService.MAX_DELETE_ITEMS
                        ),
                        (userId, args) -> bulkDeleteTasks(userId, args)
                ),
                write(
                        "taskflow_delete_task",
                        "Delete task",
                        "Permanently delete a task and its comments. Only the project owner or the task "
                                + "creator can delete a task. This cannot be undone.",
                        ToolSchemas.object(ToolSchemas.props(
                                "taskId", ToolSchemas.integer("Task to delete.", 1, Long.MAX_VALUE)
                        ), List.of("taskId")),
                        true,
                        true,
                        args -> args.requiredLong("taskId"),
                        (userId, args) -> {
                            Long taskId = args.requiredLong("taskId");
                            TaskResponse task = taskService.get(taskId, userId);
                            taskService.delete(taskId, userId);
                            Map<String, Object> result = new LinkedHashMap<>();
                            result.put("deleted", true);
                            result.put("taskId", taskId);
                            result.put("title", task.title());
                            result.put("projectId", task.projectId());
                            return result;
                        }
                ),
                write(
                        "taskflow_create_project",
                        "Create project",
                        "Create a project owned by the signed-in user. " + DATE_DESCRIPTION,
                        ToolSchemas.object(ToolSchemas.props(
                                "name", ToolSchemas.string("Project name.", 2, 120),
                                "description", ToolSchemas.string("Optional details.", null, 5000),
                                "status", ToolSchemas.enumString("Defaults to ACTIVE.", PROJECT_STATUS_VALUES),
                                "startDate", ToolSchemas.string("Optional start date. " + DATE_DESCRIPTION),
                                "dueDate", ToolSchemas.string("Optional due date. " + DATE_DESCRIPTION)
                        ), List.of("name")),
                        false,
                        false,
                        TaskFlowToolCatalog::validateCreateProject,
                        (userId, args) -> {
                            ProjectRequest request = new ProjectRequest(
                                    args.requiredString("name", 2, 120),
                                    args.optionalString("description", 5000),
                                    args.optionalDate("startDate"),
                                    args.optionalDate("dueDate"),
                                    args.optionalEnum("status", ProjectStatus.class)
                            );
                            ProjectResponse project = projectService.create(userId, request);
                            Map<String, Object> result = new LinkedHashMap<>();
                            result.put("created", true);
                            result.put("project", project);
                            return result;
                        }
                ),
                write(
                        "taskflow_update_project",
                        "Update project",
                        "Change a project's name, description, status or dates. Only the project owner can "
                                + "update it. Only send the fields that should change.",
                        ToolSchemas.object(ToolSchemas.props(
                                "projectId", ToolSchemas.integer("Project to update.", 1, Long.MAX_VALUE),
                                "name", ToolSchemas.string("New project name.", 2, 120),
                                "description", ToolSchemas.nullable(
                                        ToolSchemas.string("New description, or null to clear.", null, 5000)
                                ),
                                "status", ToolSchemas.enumString("New status.", PROJECT_STATUS_VALUES),
                                "startDate", ToolSchemas.nullable(
                                        ToolSchemas.string("New start date, or null to clear. " + DATE_DESCRIPTION)
                                ),
                                "dueDate", ToolSchemas.nullable(
                                        ToolSchemas.string("New due date, or null to clear. " + DATE_DESCRIPTION)
                                )
                        ), List.of("projectId")),
                        true,
                        false,
                        TaskFlowToolCatalog::validateUpdateProject,
                        (userId, args) -> updateProject(userId, args)
                ),
                write(
                        "taskflow_delete_project",
                        "Delete project",
                        "Permanently delete a project, its tasks, comments and memberships. Only the project "
                                + "owner can delete it. This cannot be undone.",
                        ToolSchemas.object(ToolSchemas.props(
                                "projectId", ToolSchemas.integer("Project to delete.", 1, Long.MAX_VALUE)
                        ), List.of("projectId")),
                        true,
                        true,
                        args -> args.requiredLong("projectId"),
                        (userId, args) -> {
                            Long projectId = args.requiredLong("projectId");
                            ProjectResponse project = projectService.get(projectId, userId);
                            projectService.delete(projectId, userId);
                            Map<String, Object> result = new LinkedHashMap<>();
                            result.put("deleted", true);
                            result.put("projectId", projectId);
                            result.put("name", project.name());
                            result.put("taskCount", project.taskCount());
                            return result;
                        }
                ),
                write(
                        "taskflow_add_project_member",
                        "Add project member",
                        "Add an existing TaskFlow account to a project by email. Only the project owner can "
                                + "add members.",
                        ToolSchemas.object(ToolSchemas.props(
                                "projectId", ToolSchemas.integer("Project to add the member to.", 1, Long.MAX_VALUE),
                                "email", ToolSchemas.string("Email address of the existing TaskFlow account.", 3, 255)
                        ), List.of("projectId", "email")),
                        false,
                        false,
                        TaskFlowToolCatalog::validateAddMember,
                        (userId, args) -> {
                            Long projectId = args.requiredLong("projectId");
                            ProjectMemberResponse member = projectService.addMember(
                                    projectId,
                                    userId,
                                    new AddProjectMemberRequest(args.requiredString("email", 3, 255))
                            );
                            Map<String, Object> result = new LinkedHashMap<>();
                            result.put("added", true);
                            result.put("projectId", projectId);
                            result.put("member", member);
                            return result;
                        }
                ),
                write(
                        "taskflow_remove_project_member",
                        "Remove project member",
                        "Remove a member from a project by user id. Only the project owner can remove members; "
                                + "the owner cannot be removed.",
                        ToolSchemas.object(ToolSchemas.props(
                                "projectId", ToolSchemas.integer("Project id.", 1, Long.MAX_VALUE),
                                "memberUserId", ToolSchemas.integer(
                                        "User id from taskflow_list_members.", 1, Long.MAX_VALUE
                                )
                        ), List.of("projectId", "memberUserId")),
                        true,
                        true,
                        args -> {
                            args.requiredLong("projectId");
                            args.requiredLong("memberUserId");
                        },
                        (userId, args) -> {
                            Long projectId = args.requiredLong("projectId");
                            Long memberUserId = args.requiredLong("memberUserId");
                            projectService.removeMember(projectId, userId, memberUserId);
                            Map<String, Object> result = new LinkedHashMap<>();
                            result.put("removed", true);
                            result.put("projectId", projectId);
                            result.put("memberUserId", memberUserId);
                            return result;
                        }
                ),
                write(
                        "taskflow_leave_project",
                        "Leave project",
                        "Leave a project the signed-in user belongs to. The project owner cannot leave; they "
                                + "must transfer or delete the project instead.",
                        ToolSchemas.object(ToolSchemas.props(
                                "projectId", ToolSchemas.integer("Project to leave.", 1, Long.MAX_VALUE)
                        ), List.of("projectId")),
                        true,
                        true,
                        args -> args.requiredLong("projectId"),
                        (userId, args) -> {
                            Long projectId = args.requiredLong("projectId");
                            projectService.leave(projectId, userId);
                            Map<String, Object> result = new LinkedHashMap<>();
                            result.put("left", true);
                            result.put("projectId", projectId);
                            return result;
                        }
                ),
                write(
                        "taskflow_add_comment",
                        "Add comment",
                        "Add a comment to a task in a project the signed-in user belongs to.",
                        ToolSchemas.object(ToolSchemas.props(
                                "taskId", ToolSchemas.integer("Task to comment on.", 1, Long.MAX_VALUE),
                                "content", ToolSchemas.string("Comment text.", 1, 5000)
                        ), List.of("taskId", "content")),
                        false,
                        false,
                        args -> {
                            args.requiredLong("taskId");
                            args.requiredString("content", 1, 5000);
                        },
                        (userId, args) -> {
                            CommentResponse comment = commentService.create(
                                    args.requiredLong("taskId"),
                                    userId,
                                    new CommentRequest(args.requiredString("content", 1, 5000))
                            );
                            Map<String, Object> result = new LinkedHashMap<>();
                            result.put("created", true);
                            result.put("comment", comment);
                            return result;
                        }
                ),
                write(
                        "taskflow_delete_comment",
                        "Delete comment",
                        "Permanently delete a comment. Only the comment author or the project owner can delete "
                                + "it. This cannot be undone.",
                        ToolSchemas.object(ToolSchemas.props(
                                "commentId", ToolSchemas.integer("Comment to delete.", 1, Long.MAX_VALUE)
                        ), List.of("commentId")),
                        true,
                        true,
                        args -> args.requiredLong("commentId"),
                        (userId, args) -> {
                            Long commentId = args.requiredLong("commentId");
                            commentService.delete(commentId, userId, false);
                            Map<String, Object> result = new LinkedHashMap<>();
                            result.put("deleted", true);
                            result.put("commentId", commentId);
                            return result;
                        }
                )
        );
    }

    private McpTool read(
            String name,
            String title,
            String description,
            Map<String, Object> schema,
            McpToolHandler handler
    ) {
        return new McpTool(name, title, description, schema, true, true, false, null, handler);
    }

    private McpTool write(
            String name,
            String title,
            String description,
            Map<String, Object> schema,
            boolean idempotent,
            boolean destructive,
            Consumer<ToolArgs> validator,
            McpToolHandler handler
    ) {
        return new McpTool(
                name,
                title,
                description,
                schema,
                false,
                idempotent,
                destructive,
                validator,
                handler
        );
    }

    private static void validateCreateTask(ToolArgs args) {
        args.requiredLong("projectId");
        args.requiredString("title", 2, 160);
        args.optionalString("description", 5000);
        args.optionalEnum("priority", TaskPriority.class);
        args.optionalEnum("status", TaskStatus.class);
        args.optionalDate("startDate");
        args.optionalDate("dueDate");
        args.optionalLong("assignedToId", 1, Long.MAX_VALUE);
    }

    private static void validateUpdateTask(ToolArgs args) {
        args.requiredLong("taskId");
        boolean anyField = false;
        if (args.has("title")) {
            args.requiredString("title", 2, 160);
            anyField = true;
        }
        if (args.has("description")) {
            args.optionalString("description", 5000);
            anyField = true;
        }
        if (args.has("priority")) {
            args.optionalEnum("priority", TaskPriority.class);
            anyField = true;
        }
        if (args.has("status")) {
            args.optionalEnum("status", TaskStatus.class);
            anyField = true;
        }
        if (args.has("assignedToId") || args.hasExplicitNull("assignedToId")) {
            if (args.has("assignedToId")) {
                args.requiredLong("assignedToId");
            }
            anyField = true;
        }
        if (args.has("startDate") || args.hasExplicitNull("startDate")) {
            args.optionalDate("startDate");
            anyField = true;
        }
        if (args.has("dueDate") || args.hasExplicitNull("dueDate")) {
            args.optionalDate("dueDate");
            anyField = true;
        }
        if (!anyField) {
            throw new McpToolInputException("Provide at least one field to update.");
        }
    }

    private static void validateCreateProject(ToolArgs args) {
        args.requiredString("name", 2, 120);
        args.optionalString("description", 5000);
        args.optionalEnum("status", ProjectStatus.class);
        args.optionalDate("startDate");
        args.optionalDate("dueDate");
    }

    private static void validateUpdateProject(ToolArgs args) {
        args.requiredLong("projectId");
        boolean anyField = false;
        if (args.has("name")) {
            args.requiredString("name", 2, 120);
            anyField = true;
        }
        if (args.has("description") || args.hasExplicitNull("description")) {
            args.optionalString("description", 5000);
            anyField = true;
        }
        if (args.has("status")) {
            args.optionalEnum("status", ProjectStatus.class);
            anyField = true;
        }
        if (args.hasExplicitNull("status")) {
            throw new McpToolInputException("'status' cannot be null.");
        }
        if (args.has("startDate") || args.hasExplicitNull("startDate")) {
            args.optionalDate("startDate");
            anyField = true;
        }
        if (args.has("dueDate") || args.hasExplicitNull("dueDate")) {
            args.optionalDate("dueDate");
            anyField = true;
        }
        if (!anyField) {
            throw new McpToolInputException("Provide at least one field to update.");
        }
    }

    private static void validateAddMember(ToolArgs args) {
        args.requiredLong("projectId");
        String email = args.requiredString("email", 3, 255);
        if (!EMAIL.matcher(email).matches()) {
            throw new McpToolInputException("'email' must be a valid email address.");
        }
    }

    private static void validateBulkCreateTasks(ToolArgs args) {
        args.requiredLong("projectId");
        var tasks = args.requiredArray("tasks", 1, BulkTaskService.MAX_CREATE_ITEMS);
        int index = 0;
        for (var item : tasks) {
            index++;
            if (!item.isObject()) {
                throw new McpToolInputException("'tasks' item " + index + " must be an object.");
            }
            ToolArgs task = new ToolArgs(item);
            task.requiredString("title", 2, 160);
            task.optionalString("description", 5000);
            task.optionalEnum("priority", TaskPriority.class);
            task.optionalEnum("status", TaskStatus.class);
            task.optionalDate("startDate");
            task.optionalDate("dueDate");
            task.optionalLong("assignedToId", 1, Long.MAX_VALUE);
        }
    }

    private static void validateBulkUpdateTasks(ToolArgs args) {
        List<Long> taskIds = args.requiredLongArray(
                "taskIds",
                1,
                BulkTaskService.MAX_UPDATE_ITEMS
        );
        Set<Long> unique = new HashSet<>();
        for (int i = 0; i < taskIds.size(); i++) {
            if (!unique.add(taskIds.get(i))) {
                throw new McpToolInputException(
                        "'taskIds' item " + (i + 1) + " duplicates task #" + taskIds.get(i) + "."
                );
            }
        }
        boolean anyField = false;
        if (args.hasExplicitNull("status") || args.hasExplicitNull("priority")) {
            throw new McpToolInputException("'status' and 'priority' cannot be null.");
        }
        if (args.has("status")) {
            args.optionalEnum("status", TaskStatus.class);
            anyField = true;
        }
        if (args.has("priority")) {
            args.optionalEnum("priority", TaskPriority.class);
            anyField = true;
        }
        if (args.has("assignedToId") || args.hasExplicitNull("assignedToId")) {
            if (args.has("assignedToId")) {
                args.requiredLong("assignedToId");
            }
            anyField = true;
        }
        if (args.has("startDate") || args.hasExplicitNull("startDate")) {
            args.optionalDate("startDate");
            anyField = true;
        }
        if (args.has("dueDate") || args.hasExplicitNull("dueDate")) {
            args.optionalDate("dueDate");
            anyField = true;
        }
        if (!anyField) {
            throw new McpToolInputException("Provide at least one field to update.");
        }
    }

    private Map<String, Object> bulkCreateTasks(Long userId, ToolArgs args) {
        Long projectId = args.requiredLong("projectId");
        List<TaskRequest> requests = new ArrayList<>();
        for (var item : args.requiredArray("tasks", 1, BulkTaskService.MAX_CREATE_ITEMS)) {
            ToolArgs task = new ToolArgs(item);
            requests.add(new TaskRequest(
                    task.requiredString("title", 2, 160),
                    task.optionalString("description", 5000),
                    task.optionalLong("assignedToId", 1, Long.MAX_VALUE),
                    task.optionalEnum("priority", TaskPriority.class),
                    task.optionalEnum("status", TaskStatus.class),
                    task.optionalDate("startDate"),
                    task.optionalDate("dueDate")
            ));
        }
        List<TaskResponse> created = bulkTaskService.create(projectId, userId, requests);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("created", true);
        result.put("projectId", projectId);
        result.put("count", created.size());
        result.put("tasks", created);
        return result;
    }

    private Map<String, Object> bulkUpdateTasks(Long userId, ToolArgs args) {
        List<Long> taskIds = args.requiredLongArray(
                "taskIds",
                1,
                BulkTaskService.MAX_UPDATE_ITEMS
        );
        boolean assigneeProvided = args.has("assignedToId") || args.hasExplicitNull("assignedToId");
        Long assignedToId = args.has("assignedToId") ? args.requiredLong("assignedToId") : null;
        boolean startProvided = args.has("startDate") || args.hasExplicitNull("startDate");
        LocalDate startDate = startProvided ? args.optionalDate("startDate") : null;
        boolean dueProvided = args.has("dueDate") || args.hasExplicitNull("dueDate");
        LocalDate dueDate = dueProvided ? args.optionalDate("dueDate") : null;

        BulkTaskService.UpdateFields fields = new BulkTaskService.UpdateFields(
                null,
                null,
                false,
                assignedToId,
                assigneeProvided,
                args.has("priority") ? args.optionalEnum("priority", TaskPriority.class) : null,
                args.has("status") ? args.optionalEnum("status", TaskStatus.class) : null,
                startDate,
                startProvided,
                dueDate,
                dueProvided
        );
        List<TaskResponse> updated = bulkTaskService.update(userId, taskIds, fields);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("updated", true);
        result.put("count", updated.size());
        result.put("tasks", updated);
        return result;
    }

    private Map<String, Object> bulkDeleteTasks(Long userId, ToolArgs args) {
        List<Long> taskIds = args.requiredLongArray(
                "taskIds",
                1,
                BulkTaskService.MAX_DELETE_ITEMS
        );
        List<TaskResponse> deleted = bulkTaskService.delete(userId, taskIds);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("deleted", true);
        result.put("count", deleted.size());
        result.put("taskIds", taskIds);
        result.put("tasks", deleted.stream().map(TaskFlowToolCatalog::compactTask).toList());
        return result;
    }

    private Map<String, Object> projectSummary(Long userId, Long projectId) {
        ProjectResponse project = projectService.get(projectId, userId);
        List<ProjectMemberResponse> members = projectService.listMembers(projectId, userId);
        PageResponse<TaskResponse> page = taskService.list(
                projectId,
                userId,
                null,
                null,
                null,
                null,
                PageRequest.of(0, 200, Sort.by(Sort.Direction.ASC, Task::getCreatedAt))
        );

        LocalDate today = LocalDate.now();
        LocalDate soon = today.plusDays(DUE_SOON_DAYS);
        List<TaskResponse> tasks = page.content();
        List<TaskResponse> open = tasks.stream()
                .filter(task -> task.status() != TaskStatus.COMPLETED)
                .toList();

        List<TaskResponse> overdue = open.stream()
                .filter(task -> task.dueDate() != null && task.dueDate().isBefore(today))
                .sorted(Comparator.comparing(TaskResponse::dueDate))
                .toList();
        List<TaskResponse> dueSoon = open.stream()
                .filter(task -> task.dueDate() != null
                        && !task.dueDate().isBefore(today)
                        && !task.dueDate().isAfter(soon))
                .sorted(Comparator.comparing(TaskResponse::dueDate))
                .toList();

        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("total", page.totalElements());
        counts.put("todo", tasks.stream().filter(task -> task.status() == TaskStatus.TODO).count());
        counts.put("inProgress", tasks.stream()
                .filter(task -> task.status() == TaskStatus.IN_PROGRESS)
                .count());
        counts.put("completed", tasks.stream()
                .filter(task -> task.status() == TaskStatus.COMPLETED)
                .count());
        counts.put("overdue", overdue.size());
        counts.put("dueSoon", dueSoon.size());
        counts.put("unassigned", open.stream().filter(task -> task.assignedTo() == null).count());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("project", project);
        result.put("members", members);
        result.put("taskCounts", counts);
        result.put("overdueTasks", overdue.stream().map(TaskFlowToolCatalog::compactTask).toList());
        result.put("dueSoonTasks", dueSoon.stream().map(TaskFlowToolCatalog::compactTask).toList());
        return result;
    }

    private Map<String, Object> updateTask(Long userId, ToolArgs args) {
        Long taskId = args.requiredLong("taskId");

        boolean anyField = false;
        String title = null;
        if (args.has("title")) {
            title = args.requiredString("title", 2, 160);
            anyField = true;
        }
        boolean descriptionProvided = args.has("description");
        String description = descriptionProvided ? args.optionalString("description", 5000) : null;
        anyField |= descriptionProvided;

        TaskPriority priority = null;
        if (args.has("priority")) {
            priority = args.optionalEnum("priority", TaskPriority.class);
            anyField = true;
        }
        TaskStatus status = null;
        if (args.has("status")) {
            status = args.optionalEnum("status", TaskStatus.class);
            anyField = true;
        }

        boolean assignedProvided = false;
        Long assignedToId = null;
        if (args.has("assignedToId") || args.hasExplicitNull("assignedToId")) {
            assignedProvided = true;
            assignedToId = args.has("assignedToId")
                    ? args.requiredLong("assignedToId")
                    : null;
            anyField = true;
        }

        boolean startProvided = false;
        LocalDate startDate = null;
        if (args.has("startDate") || args.hasExplicitNull("startDate")) {
            startProvided = true;
            startDate = args.optionalDate("startDate");
            anyField = true;
        }

        boolean dueProvided = false;
        LocalDate dueDate = null;
        if (args.has("dueDate") || args.hasExplicitNull("dueDate")) {
            dueProvided = true;
            dueDate = args.optionalDate("dueDate");
            anyField = true;
        }

        if (!anyField) {
            throw new McpToolInputException("Provide at least one field to update.");
        }

        TaskResponse current = taskService.get(taskId, userId);
        TaskRequest merged = new TaskRequest(
                title != null ? title : current.title(),
                descriptionProvided ? description : current.description(),
                assignedProvided ? assignedToId
                        : current.assignedTo() == null ? null : current.assignedTo().id(),
                priority != null ? priority : current.priority(),
                status != null ? status : current.status(),
                startProvided ? startDate : current.startDate(),
                dueProvided ? dueDate : current.dueDate()
        );

        TaskResponse updated = taskService.update(taskId, userId, merged);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("updated", true);
        result.put("task", updated);
        return result;
    }

    private Map<String, Object> updateProject(Long userId, ToolArgs args) {
        Long projectId = args.requiredLong("projectId");
        ProjectResponse current = projectService.get(projectId, userId);

        boolean anyField = false;
        String name = null;
        if (args.has("name")) {
            name = args.requiredString("name", 2, 120);
            anyField = true;
        }

        boolean descriptionProvided = args.has("description") || args.hasExplicitNull("description");
        String description = descriptionProvided ? args.optionalString("description", 5000) : null;
        anyField |= descriptionProvided;

        ProjectStatus status = null;
        if (args.has("status")) {
            status = args.optionalEnum("status", ProjectStatus.class);
            anyField = true;
        }

        boolean startProvided = args.has("startDate") || args.hasExplicitNull("startDate");
        LocalDate startDate = startProvided ? args.optionalDate("startDate") : null;
        anyField |= startProvided;

        boolean dueProvided = args.has("dueDate") || args.hasExplicitNull("dueDate");
        LocalDate dueDate = dueProvided ? args.optionalDate("dueDate") : null;
        anyField |= dueProvided;

        if (!anyField) {
            throw new McpToolInputException("Provide at least one field to update.");
        }

        ProjectRequest merged = new ProjectRequest(
                name != null ? name : current.name(),
                descriptionProvided ? description : current.description(),
                startProvided ? startDate : current.startDate(),
                dueProvided ? dueDate : current.dueDate(),
                status != null ? status : current.status()
        );
        ProjectResponse updated = projectService.update(projectId, userId, merged);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("updated", true);
        result.put("project", updated);
        return result;
    }

    private List<TaskResponse> listAcrossProjects(
            Long userId,
            TaskStatus status,
            TaskPriority priority,
            Long assignedToId,
            String search,
            boolean openOnly,
            int limit
    ) {
        List<ProjectResponse> projects = projectService.allAccessible(userId);

        List<TaskResponse> collected = new ArrayList<>();
        for (ProjectResponse project : projects) {
            if (collected.size() >= limit) {
                break;
            }
            int pageNumber = 0;
            PageResponse<TaskResponse> page;
            do {
                page = taskService.list(
                        project.id(),
                        userId,
                        status,
                        priority,
                        assignedToId,
                        search,
                        openOnly,
                        PageRequest.of(
                                pageNumber++,
                                100,
                                Sort.by(Sort.Direction.ASC, Task::getCreatedAt)
                        )
                );
                for (TaskResponse task : page.content()) {
                    collected.add(task);
                    if (collected.size() >= limit) {
                        break;
                    }
                }
            } while (!page.last() && collected.size() < limit && pageNumber < 100);
        }
        return collected;
    }

    private static Predicate<TaskResponse> localFilter(
            TaskPriority priority,
            Long assignedToId,
            String search
    ) {
        String term = StringUtils.hasText(search) ? search.trim().toLowerCase(Locale.ROOT) : null;
        return task -> {
            if (priority != null && task.priority() != priority) {
                return false;
            }
            if (assignedToId != null
                    && (task.assignedTo() == null || !assignedToId.equals(task.assignedTo().id()))) {
                return false;
            }
            if (term != null) {
                String haystack = ((task.title() == null ? "" : task.title()) + " "
                        + (task.projectName() == null ? "" : task.projectName()) + " "
                        + (task.description() == null ? "" : task.description()))
                        .toLowerCase(Locale.ROOT);
                return haystack.contains(term);
            }
            return true;
        };
    }

    private static Map<String, Object> taskList(List<TaskResponse> tasks) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("count", tasks.size());
        result.put("tasks", tasks.stream().map(TaskFlowToolCatalog::compactTask).toList());
        return result;
    }

    private static Map<String, Object> compactTask(TaskResponse task) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", task.id());
        map.put("title", task.title());
        map.put("projectId", task.projectId());
        map.put("projectName", task.projectName());
        map.put("status", task.status());
        map.put("priority", task.priority());
        map.put("assignedTo", compactUser(task.assignedTo()));
        map.put("dueDate", task.dueDate());
        map.put("startDate", task.startDate());
        return map;
    }

    private static Map<String, Object> compactUser(UserSummary user) {
        if (user == null) {
            return null;
        }
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", user.id());
        map.put("fullName", user.fullName());
        return map;
    }
}
