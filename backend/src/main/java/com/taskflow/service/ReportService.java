package com.taskflow.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.taskflow.dto.user.UserSummary;
import com.taskflow.entity.Comment;
import com.taskflow.entity.Project;
import com.taskflow.entity.ProjectMember;
import com.taskflow.entity.Task;
import com.taskflow.enums.ProjectRole;
import com.taskflow.enums.TaskStatus;
import com.taskflow.exception.BadRequestException;
import com.taskflow.repository.CommentRepository;
import com.taskflow.repository.ProjectMemberRepository;
import com.taskflow.repository.ProjectRepository;
import com.taskflow.repository.TaskRepository;

/**
 * Read-only analytics used by Ben's reporting tools.
 *
 * <p>Everything is scoped to projects the signed-in user can access. TaskFlow
 * does not store a completion timestamp or a ranking score, so these reports
 * never invent one: period activity uses created/updated timestamps and due
 * dates, and rankings expose raw workload counts rather than a made-up score.
 */
@Service
public class ReportService {

    private static final int MAX_RANGE_DAYS = 366;
    private static final int MAX_LISTED_ITEMS = 20;
    private static final String COMPLETION_NOTE =
            "TaskFlow does not store a completion timestamp. Completed in this period is "
                    + "estimated from tasks that are currently COMPLETED and were updated in the period.";

    private final ProjectRepository projectRepository;
    private final ProjectMemberRepository projectMemberRepository;
    private final TaskRepository taskRepository;
    private final CommentRepository commentRepository;
    private final ProjectAccessService projectAccessService;

    public ReportService(
            ProjectRepository projectRepository,
            ProjectMemberRepository projectMemberRepository,
            TaskRepository taskRepository,
            CommentRepository commentRepository,
            ProjectAccessService projectAccessService
    ) {
        this.projectRepository = projectRepository;
        this.projectMemberRepository = projectMemberRepository;
        this.taskRepository = taskRepository;
        this.commentRepository = commentRepository;
        this.projectAccessService = projectAccessService;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> activityReport(Long userId, LocalDate from, LocalDate to) {
        if (from == null || to == null) {
            throw new BadRequestException("INVALID_DATE_RANGE", "Both from and to dates are required.");
        }
        if (to.isBefore(from)) {
            throw new BadRequestException("INVALID_DATE_RANGE", "The to date cannot be before the from date.");
        }
        if (ChronoUnit.DAYS.between(from, to) > MAX_RANGE_DAYS) {
            throw new BadRequestException(
                    "INVALID_DATE_RANGE",
                    "The reporting period must be at most " + MAX_RANGE_DAYS + " days."
            );
        }

        Instant fromInstant = from.atStartOfDay().toInstant(ZoneOffset.UTC);
        Instant toExclusive = to.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);

        List<Project> projects = projectRepository.findAllAccessibleByUserId(userId);
        List<Long> projectIds = projects.stream().map(Project::getId).toList();
        Map<Long, String> projectNames = new HashMap<>();
        for (Project project : projects) {
            projectNames.put(project.getId(), project.getName());
        }

        List<Task> tasks = projectIds.isEmpty()
                ? List.of()
                : taskRepository.findAllDetailedByProjectIds(projectIds);
        List<Comment> comments = projectIds.isEmpty()
                ? List.of()
                : commentRepository.findInProjectsCreatedBetween(projectIds, fromInstant, toExclusive);

        LocalDate today = LocalDate.now();
        List<Task> myCreated = new ArrayList<>();
        List<Task> myUpdated = new ArrayList<>();
        List<Task> myCompletedEstimate = new ArrayList<>();
        long myOpen = 0;
        long myOverdue = 0;
        long myHighPriorityOpen = 0;
        Map<TaskStatus, Long> myByStatus = new LinkedHashMap<>();
        for (TaskStatus status : TaskStatus.values()) {
            myByStatus.put(status, 0L);
        }

        List<Task> allCreated = new ArrayList<>();
        List<Task> allUpdated = new ArrayList<>();
        List<Task> allCompletedEstimate = new ArrayList<>();
        Map<String, Long> byStatus = new LinkedHashMap<>();
        for (TaskStatus status : TaskStatus.values()) {
            byStatus.put(status.name(), 0L);
        }

        for (Task task : tasks) {
            boolean createdInPeriod = inPeriod(task.getCreatedAt(), fromInstant, toExclusive);
            boolean updatedInPeriod = inPeriod(task.getUpdatedAt(), fromInstant, toExclusive);
            boolean completedNow = task.getStatus() == TaskStatus.COMPLETED;

            if (createdInPeriod) {
                allCreated.add(task);
            }
            if (updatedInPeriod) {
                allUpdated.add(task);
                if (completedNow) {
                    allCompletedEstimate.add(task);
                }
            }
            byStatus.merge(task.getStatus().name(), 1L, Long::sum);

            if (task.getAssignedTo() != null && userId.equals(task.getAssignedTo().getId())) {
                myByStatus.merge(task.getStatus(), 1L, Long::sum);
                if (!completedNow) {
                    myOpen++;
                    if (task.getDueDate() != null && task.getDueDate().isBefore(today)) {
                        myOverdue++;
                    }
                    if (task.getPriority() == com.taskflow.enums.TaskPriority.HIGH) {
                        myHighPriorityOpen++;
                    }
                }
                if (updatedInPeriod) {
                    myUpdated.add(task);
                    if (completedNow) {
                        myCompletedEstimate.add(task);
                    }
                }
            }
            if (task.getCreatedBy() != null && userId.equals(task.getCreatedBy().getId())
                    && createdInPeriod) {
                myCreated.add(task);
            }
        }

        List<Comment> myComments = comments.stream()
                .filter(comment -> comment.getUser() != null
                        && userId.equals(comment.getUser().getId()))
                .toList();

        Map<String, Object> activity = new LinkedHashMap<>();
        activity.put("from", from.toString());
        activity.put("to", to.toString());
        activity.put("scopeProjectCount", projects.size());
        activity.put("scopeProjects", projects.stream().map(Project::getName).toList());
        activity.put("notes", List.of(
                COMPLETION_NOTE,
                "updated in the period includes tasks that were created or edited in the period; "
                        + "TaskFlow keeps only the latest updated timestamp."
        ));

        Map<String, Object> projectActivity = new LinkedHashMap<>();
        projectActivity.put("tasksCreated", allCreated.size());
        projectActivity.put("tasksUpdated", allUpdated.size());
        projectActivity.put("tasksCompletedEstimate", allCompletedEstimate.size());
        projectActivity.put("commentsAdded", comments.size());
        projectActivity.put("currentTasksByStatus", byStatus);
        projectActivity.put("createdTasks", allCreated.stream()
                .sorted(Comparator.comparing(Task::getCreatedAt).reversed())
                .limit(MAX_LISTED_ITEMS)
                .map(task -> compactTask(task, projectNames))
                .toList());
        activity.put("projectActivity", projectActivity);

        Map<String, Object> mine = new LinkedHashMap<>();
        mine.put("tasksCreated", myCreated.size());
        mine.put("tasksUpdated", myUpdated.size());
        mine.put("tasksCompletedEstimate", myCompletedEstimate.size());
        mine.put("assignedTasksByStatus", myByStatus);
        mine.put("openAssignedTasks", myOpen);
        mine.put("overdueAssignedTasks", myOverdue);
        mine.put("highPriorityOpenAssignedTasks", myHighPriorityOpen);
        mine.put("commentsAdded", myComments.size());
        mine.put("createdTasks", myCreated.stream()
                .sorted(Comparator.comparing(Task::getCreatedAt).reversed())
                .limit(MAX_LISTED_ITEMS)
                .map(task -> compactTask(task, projectNames))
                .toList());
        mine.put("updatedAssignedTasks", myUpdated.stream()
                .sorted(Comparator.comparing(Task::getUpdatedAt).reversed())
                .limit(MAX_LISTED_ITEMS)
                .map(task -> compactTask(task, projectNames))
                .toList());
        mine.put("comments", myComments.stream()
                .sorted(Comparator.comparing(Comment::getCreatedAt).reversed())
                .limit(MAX_LISTED_ITEMS)
                .map(comment -> {
                    Map<String, Object> map = new LinkedHashMap<>();
                    map.put("commentId", comment.getId());
                    map.put("taskId", comment.getTask().getId());
                    map.put("taskTitle", comment.getTask().getTitle());
                    map.put("projectName", projectNames.get(comment.getTask().getProject().getId()));
                    String content = comment.getContent() == null ? "" : comment.getContent();
                    map.put("content", content.length() > 200
                            ? content.substring(0, 199) + "\u2026"
                            : content);
                    map.put("createdAt", comment.getCreatedAt());
                    return map;
                })
                .toList());
        activity.put("myActivity", mine);
        return activity;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> teamRanking(Long userId, Long projectId) {
        List<Project> projects;
        if (projectId != null) {
            projects = List.of(projectAccessService.requireMember(projectId, userId));
        } else {
            projects = projectRepository.findAllAccessibleByUserId(userId);
        }

        List<Long> projectIds = projects.stream().map(Project::getId).toList();
        List<Task> tasks = projectIds.isEmpty()
                ? List.of()
                : taskRepository.findAllDetailedByProjectIds(projectIds);

        Map<Long, MemberStats> stats = new LinkedHashMap<>();
        for (Project project : projects) {
            for (ProjectMember member : projectMemberRepository.findAllByProjectIdOrderByJoinedAtAsc(
                    project.getId())) {
                MemberStats memberStats = stats.computeIfAbsent(
                        member.getUser().getId(),
                        id -> new MemberStats(member.getUser())
                );
                memberStats.roles.add(projectRoleLabel(member.getProjectRole()) + " of " + project.getName());
            }
            // Defensive: an owner should always have a membership row, but the
            // report should still include them if legacy data lacks one.
            if (!stats.containsKey(project.getOwner().getId())) {
                MemberStats ownerStats = stats.computeIfAbsent(
                        project.getOwner().getId(),
                        id -> new MemberStats(project.getOwner())
                );
                ownerStats.roles.add("OWNER of " + project.getName());
            }
        }

        LocalDate today = LocalDate.now();
        for (Task task : tasks) {
            if (task.getAssignedTo() != null) {
                MemberStats assignee = stats.get(task.getAssignedTo().getId());
                if (assignee != null) {
                    assignee.assignedTotal++;
                    if (task.getStatus() == TaskStatus.COMPLETED) {
                        assignee.completed++;
                    } else {
                        assignee.open++;
                        if (task.getDueDate() != null && task.getDueDate().isBefore(today)) {
                            assignee.overdue++;
                        }
                    }
                    if (task.getPriority() == com.taskflow.enums.TaskPriority.HIGH
                            && task.getStatus() != TaskStatus.COMPLETED) {
                        assignee.highPriorityOpen++;
                    }
                }
            }
            if (task.getCreatedBy() != null) {
                MemberStats creator = stats.get(task.getCreatedBy().getId());
                if (creator != null) {
                    creator.created++;
                }
            }
        }

        List<MemberStats> ordered = new ArrayList<>(stats.values());
        ordered.sort(Comparator
                .comparingLong((MemberStats item) -> item.completed).reversed()
                .thenComparingLong(item -> item.open)
                .thenComparing(item -> item.user.getFullName(), String.CASE_INSENSITIVE_ORDER));

        List<Map<String, Object>> ranking = new ArrayList<>();
        int rank = 0;
        for (MemberStats item : ordered) {
            rank++;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("rank", rank);
            row.put("userId", item.user.getId());
            row.put("fullName", item.user.getFullName());
            row.put("roles", new ArrayList<>(item.roles));
            row.put("assignedTotal", item.assignedTotal);
            row.put("completed", item.completed);
            row.put("open", item.open);
            row.put("overdue", item.overdue);
            row.put("highPriorityOpen", item.highPriorityOpen);
            row.put("created", item.created);
            ranking.add(row);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("scopeProjectCount", projects.size());
        result.put("scopeProjects", projects.stream().map(Project::getName).toList());
        result.put("ordering",
                "Ordered by completed tasks assigned to the person (most first), then fewer open "
                        + "assigned tasks, then name. No composite score is stored or invented; "
                        + "use the raw counts and project roles to judge the team.");
        result.put("members", ranking);
        return result;
    }

    private static boolean inPeriod(Instant instant, Instant from, Instant toExclusive) {
        return instant != null && !instant.isBefore(from) && instant.isBefore(toExclusive);
    }

    private static String projectRoleLabel(ProjectRole role) {
        return role == null ? "MEMBER" : role.name();
    }

    private static Map<String, Object> compactTask(Task task, Map<Long, String> projectNames) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", task.getId());
        map.put("title", task.getTitle());
        map.put("projectId", task.getProject().getId());
        map.put("projectName", projectNames.get(task.getProject().getId()));
        map.put("status", task.getStatus().name());
        map.put("priority", task.getPriority().name());
        UserSummary assignee = task.getAssignedTo() == null
                ? null
                : UserSummary.from(task.getAssignedTo());
        if (assignee != null) {
            Map<String, Object> user = new LinkedHashMap<>();
            user.put("id", assignee.id());
            user.put("fullName", assignee.fullName());
            map.put("assignedTo", user);
        } else {
            map.put("assignedTo", null);
        }
        map.put("startDate", task.getStartDate());
        map.put("dueDate", task.getDueDate());
        map.put("createdAt", task.getCreatedAt());
        map.put("updatedAt", task.getUpdatedAt());
        return map;
    }

    private static final class MemberStats {
        private final com.taskflow.entity.User user;
        private final Set<String> roles = new LinkedHashSet<>();
        private long assignedTotal;
        private long completed;
        private long open;
        private long overdue;
        private long highPriorityOpen;
        private long created;

        private MemberStats(com.taskflow.entity.User user) {
            this.user = user;
        }
    }
}
