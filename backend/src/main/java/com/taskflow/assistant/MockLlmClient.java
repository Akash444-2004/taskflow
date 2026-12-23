package com.taskflow.assistant;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Rule-based stand-in for a real LLM so the Copilot can be demoed and tested
 * without an API key ({@code AI_PROVIDER=mock}). It speaks the same
 * {@link LlmClient} protocol as {@link OpenAiLlmClient}: it returns tool calls,
 * reads the tool results appended to the conversation, and finally writes a
 * short answer. Write tools are never executed here; the agent still pauses
 * them for user approval exactly as it does with a real model.
 */
public class MockLlmClient implements LlmClient {

    private static final int MAX_LISTED = 10;
    private static final Pattern QUOTED = Pattern.compile(
            "[\"'\u201c\u2018]([^\"'\u201d\u2019]{2,160})[\"'\u201d\u2019]");
    private static final Pattern NAMED_TITLE = Pattern.compile(
            "(?i)\\b(?:called|titled|named)\\s+(.+?)(?=\\s+(?:in|with|due|by|priority|assigned)\\b|$)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PROJECT_ID = Pattern.compile(
            "\\bproject\\s*(?:id\\s*)?#?\\s*(\\d+)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern TASK_ID = Pattern.compile(
            "(?:\\btask\\s*#?|#)\\s*(\\d+)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern PRIORITY = Pattern.compile(
            "\\b(?:priority\\s+(high|medium|low)|(high|medium|low)\\s+priority)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DUE_DATE = Pattern.compile(
            "\\bdue(?:\\s+date)?(?:\\s+(?:on|by|to))?\\s*:?\\s*(\\d{4}-\\d{2}-\\d{2})\\b"
                    + "|\\bby\\s+(\\d{4}-\\d{2}-\\d{2})\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern START_DATE = Pattern.compile(
            "\\bstart(?:ing)?(?:\\s+date)?(?:\\s+(?:on|by|to))?\\s*:?\\s*(\\d{4}-\\d{2}-\\d{2})\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern COMMENT_ID = Pattern.compile(
            "\\bcomment\\s*#?\\s*(\\d+)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern MEMBER_USER_ID = Pattern.compile(
            "\\b(?:user|member)\\s*#?\\s*(\\d+)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern PROJECT_NAME = Pattern.compile(
            "\\bproject\\s+(?:called\\s+|titled\\s+|named\\s+)?(.+?)"
                    + "(?=\\s+(?:with|due|starting|status|as)\\b|$)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern RENAMED_PROJECT = Pattern.compile(
            "\\b(?:rename|retitle)\\s+(?:the\\s+)?project\\b.*?\\bto\\s+(.+)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PROJECT_NAME_CHANGE = Pattern.compile(
            "\\bname\\s*(?:to|:)\\s*(.+)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ISO_DATE = Pattern.compile("\\b(\\d{4}-\\d{2}-\\d{2})\\b");
    private static final Pattern BULK_ARROW = Pattern.compile("\\s*(?:->|=>|\\u2192)\\s*");
    private static final Pattern BULK_STATUS_LEAD = Pattern.compile(
            "^(?:move|change|set|mark|update|put|turn|reopen)\\b.*\\ball\\b.*\\btasks?\\b.*");
    private static final Pattern BULK_SPLIT = Pattern.compile(
            "(?i)\\s+(?:to|into|as)\\s+|\\s*(?:->|=>|\\u2192)\\s*");
    private static final String HELP = """
            I'm Ben, TaskFlow's agentic assistant. I can use TaskFlow's MCP tools for you, for example:
            - "What's overdue?"
            - "List my projects"
            - "Show my tasks" or "Show all outstanding tasks"
            - "Summarize project Launch"
            - "Create a project called Website"
            - "Rename project Launch to Launch 2"
            - "Create a task \\"Write docs\\" in Launch due 2026-12-31"
            - "Mark task 12 as completed"
            - "Move all completed tasks to in progress"
            - "Analyze my activity from 2026-01-01 to 2026-01-31"
            - "Rank everyone at work"
            - "Delete task 12" or "Delete project Website"
            - "Add alice@example.com to project Launch"
            - "Comment \\"Looks good\\" on task 12"
            Every change is proposed first and only runs after you approve it.""";

    private static final String FALLBACK = """
            I'm not sure what you'd like me to do. Try "What's overdue?", "Show my tasks", \
            "Show all outstanding tasks", "List my projects", "Summarize project Launch", \
            "Create a project ...", "Delete task 12", "Move all completed tasks to in progress", \
            "Analyze my activity from 2026-01-01 to 2026-01-31", "Rank everyone at work", \
            "Add alice@example.com to project Launch", or "Mark task 12 as completed".""";

    private final ObjectMapper objectMapper;
    private final AtomicInteger callCounter = new AtomicInteger();

    public MockLlmClient(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public LlmResponse complete(List<LlmMessage> messages, List<LlmToolSpec> tools) {
        if (messages == null || messages.isEmpty()) {
            return text(HELP);
        }
        String userText = lastUserText(messages);
        if (userText.isBlank()) {
            return text(HELP);
        }

        LlmMessage last = messages.get(messages.size() - 1);
        if ("tool".equals(last.role())) {
            List<ToolExchange> turn = toolExchanges(messages);
            if (turn.isEmpty()) {
                return text(HELP);
            }
            return afterTool(userText, turn, turn.get(turn.size() - 1));
        }
        return fromUser(userText);
    }

    // ---------------------------------------------------------------------
    // First step: turn the user's message into a tool call or a text answer
    // ---------------------------------------------------------------------

    private LlmResponse fromUser(String userText) {
        String cmd = command(userText);
        if (cmd.isBlank()) {
            return text(HELP);
        }
        if (cmd.matches("^(hi|hello|hey|help|what can you do|how can you help|what do you do)\\b.*")) {
            return text(HELP);
        }
        if (isCreateProjectIntent(cmd)) {
            return createProjectCall(userText);
        }
        if (isActivityReportIntent(cmd)) {
            return activityReportCall(userText);
        }
        if (isTeamRankingIntent(cmd)) {
            Long projectId = explicitProjectId(userText);
            return toolCall("taskflow_team_ranking",
                    projectId == null ? Map.of() : args("projectId", projectId));
        }
        if (isBulkDeleteIntent(cmd)) {
            return listTasksForBulk(userText, cmd);
        }
        if (isBulkStatusIntent(cmd)) {
            if (bulkTargetStatus(cmd) == null) {
                return text("Which status should I move those tasks to? "
                        + "Use TODO, IN_PROGRESS or COMPLETED.");
            }
            return listTasksForBulk(userText, cmd);
        }
        if (isOutstandingIntent(cmd)) {
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("openOnly", true);
            args.put("limit", 200);
            if (cmd.matches(".*\\bmy\\b.*") || cmd.startsWith("my ")) {
                args.put("assignedToMe", true);
            }
            return toolCall("taskflow_list_tasks", args);
        }
        if (isCreateIntent(cmd)) {
            return toolCall("taskflow_list_projects", Map.of());
        }
        if (isDeleteTaskIntent(cmd)) {
            Long taskId = taskId(cmd);
            if (taskId != null) {
                return toolCall("taskflow_delete_task", args("taskId", taskId));
            }
            return text("Which task should I delete? Give me the task id, for example: "
                    + "`delete task 12`.");
        }
        if (isDeleteProjectIntent(cmd)) {
            Long projectId = explicitProjectId(userText);
            if (projectId != null) {
                return toolCall("taskflow_delete_project", args("projectId", projectId));
            }
            return toolCall("taskflow_list_projects", Map.of());
        }
        if (isUpdateProjectIntent(cmd)) {
            Long projectId = explicitProjectId(userText);
            if (projectId != null) {
                return projectUpdateCall(userText, projectId);
            }
            return toolCall("taskflow_list_projects", Map.of());
        }
        if (isAddMemberIntent(cmd)) {
            Long projectId = explicitProjectId(userText);
            String email = firstEmail(userText);
            if (projectId != null && email != null) {
                return toolCall("taskflow_add_project_member",
                        args("projectId", projectId, "email", email));
            }
            return toolCall("taskflow_list_projects", Map.of());
        }
        if (isRemoveMemberIntent(cmd)) {
            Long projectId = explicitProjectId(userText);
            Long memberUserId = memberUserId(userText);
            if (projectId != null && memberUserId != null) {
                return toolCall("taskflow_remove_project_member",
                        args("projectId", projectId, "memberUserId", memberUserId));
            }
            return toolCall("taskflow_list_projects", Map.of());
        }
        if (isLeaveProjectIntent(cmd)) {
            Long projectId = explicitProjectId(userText);
            if (projectId != null) {
                return toolCall("taskflow_leave_project", args("projectId", projectId));
            }
            return toolCall("taskflow_list_projects", Map.of());
        }
        if (isDeleteCommentIntent(cmd)) {
            Long commentId = commentId(cmd);
            if (commentId != null) {
                return toolCall("taskflow_delete_comment", args("commentId", commentId));
            }
            return text("Which comment should I delete? Give me the comment id, for example: "
                    + "`delete comment 3`.");
        }
        if (isAddCommentIntent(cmd)) {
            Long taskId = taskId(cmd);
            String content = firstQuoted(userText);
            if (taskId != null && content != null) {
                return toolCall("taskflow_add_comment",
                        args("taskId", taskId, "content", content));
            }
            return text("Which task should I comment on, and what should the comment say? "
                    + "For example: `comment \"Looks good\" on task 12`.");
        }
        if (isListCommentsIntent(cmd)) {
            Long taskId = taskId(cmd);
            if (taskId != null) {
                return toolCall("taskflow_list_comments", args("taskId", taskId));
            }
            return text("Which task's comments should I list? Give me the task id.");
        }
        if (isUpdateIntent(cmd)) {
            return startUpdate(userText, cmd);
        }
        if (isProjectSummaryIntent(cmd)) {
            Long projectId = explicitProjectId(userText);
            if (projectId != null) {
                return toolCall("taskflow_project_summary", args("projectId", projectId));
            }
            return toolCall("taskflow_list_projects", Map.of());
        }
        if (isMembersIntent(cmd)) {
            Long projectId = explicitProjectId(userText);
            if (projectId != null) {
                return toolCall("taskflow_list_members", args("projectId", projectId));
            }
            return toolCall("taskflow_list_projects", Map.of());
        }
        if (isDashboardIntent(cmd)) {
            return toolCall("taskflow_dashboard", Map.of());
        }
        if (isOverdueIntent(cmd)) {
            Long projectId = explicitProjectId(userText);
            return toolCall("taskflow_overdue_tasks",
                    projectId == null ? Map.of() : args("projectId", projectId));
        }
        if (isMyTasksIntent(cmd)) {
            String status = statusFilter(cmd);
            return toolCall("taskflow_my_tasks", status == null ? Map.of() : args("status", status));
        }
        if (isWhoamiIntent(cmd)) {
            return toolCall("taskflow_whoami", Map.of());
        }
        if (isListProjectsIntent(cmd)) {
            return toolCall("taskflow_list_projects", Map.of());
        }
        if (isTaskDetailsIntent(cmd)) {
            Long taskId = taskId(cmd);
            if (taskId != null) {
                return toolCall("taskflow_get_task", args("taskId", taskId));
            }
        }
        if (isListTasksIntent(cmd)) {
            Map<String, Object> args = new LinkedHashMap<>();
            Long projectId = explicitProjectId(userText);
            if (projectId != null) {
                args.put("projectId", projectId);
            }
            String status = statusFilter(cmd);
            if (status != null) {
                args.put("status", status);
            }
            String priority = extractPriority(userText);
            if (priority != null) {
                args.put("priority", priority);
            }
            return toolCall("taskflow_list_tasks", args);
        }
        return text(FALLBACK);
    }

    private LlmResponse activityReportCall(String userText) {
        List<String> dates = extractIsoDates(userText);
        LocalDate from;
        LocalDate to;
        if (dates.size() >= 2) {
            from = LocalDate.parse(dates.get(0));
            to = LocalDate.parse(dates.get(1));
        } else if (dates.size() == 1) {
            from = LocalDate.parse(dates.get(0));
            to = from;
        } else {
            to = LocalDate.now();
            from = to.minusDays(30);
        }
        return toolCall("taskflow_activity_report", args(
                "from", from.toString(),
                "to", to.toString()
        ));
    }

    private LlmResponse listTasksForBulk(String userText, String cmd) {
        boolean overdueOnly = false;
        String filterText = cmd;
        if (isBulkStatusIntent(cmd)) {
            Matcher split = BULK_SPLIT.matcher(cmd);
            if (split.find()) {
                filterText = cmd.substring(0, split.start());
            }
        }
        Long projectId = explicitProjectId(userText);
        Map<String, Object> args = new LinkedHashMap<>();
        if (projectId != null) {
            args.put("projectId", projectId);
        }
        String lower = filterText.toLowerCase(Locale.ROOT);
        if (lower.contains("overdue") || lower.contains("past due")) {
            overdueOnly = true;
        } else if (lower.matches(".*\\bin[\\s_]progress\\b.*")) {
            args.put("status", "IN_PROGRESS");
        } else if (lower.contains("completed") || lower.contains("done")
                || lower.contains("finished")) {
            args.put("status", "COMPLETED");
        } else if (lower.matches(".*\\bto[\\s_]?do\\b.*")) {
            args.put("status", "TODO");
        } else if (lower.contains("open") || lower.contains("outstanding")
                || lower.contains("unfinished") || lower.contains("pending")) {
            args.put("openOnly", true);
        }
        String priority = extractPriority(filterText);
        if (priority != null) {
            args.put("priority", priority);
        }
        args.put("limit", 100);
        String tool = overdueOnly ? "taskflow_overdue_tasks" : "taskflow_list_tasks";
        if (overdueOnly && projectId == null) {
            args.remove("projectId");
        }
        return toolCall(tool, args);
    }

    private LlmResponse afterBulkList(String cmd, JsonNode data) {
        JsonNode tasks = data.path("tasks");
        if (!tasks.isArray() || tasks.isEmpty()) {
            return text("No matching tasks were found, so nothing needs to be changed.");
        }
        int max = 50;
        if (tasks.size() > max) {
            return text("I found " + tasks.size() + " matching tasks, which is more than the bulk "
                    + "limit of " + max + ". Please narrow the request (for example by project) "
                    + "so every affected task can be shown before approval.");
        }
        List<Long> ids = new ArrayList<>();
        for (JsonNode task : tasks) {
            ids.add(task.path("id").asLong());
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("taskIds", ids);
        if (isBulkDeleteIntent(cmd)) {
            return toolCall("taskflow_bulk_delete_tasks", args);
        }
        String target = bulkTargetStatus(cmd);
        if (target == null) {
            return text("Which status should I move those tasks to? "
                    + "Use TODO, IN_PROGRESS or COMPLETED.");
        }
        args.put("status", target);
        return toolCall("taskflow_bulk_update_tasks", args);
    }

    private static List<String> extractIsoDates(String text) {
        List<String> dates = new ArrayList<>();
        Matcher matcher = ISO_DATE.matcher(text == null ? "" : text);
        while (matcher.find()) {
            dates.add(matcher.group(1));
        }
        return dates;
    }

    private static String bulkTargetStatus(String cmd) {
        Matcher split = BULK_SPLIT.matcher(cmd);
        if (!split.find()) {
            return null;
        }
        String target = cmd.substring(split.end());
        return targetStatus(target);
    }

    private LlmResponse startUpdate(String userText, String cmd) {
        Long taskId = taskId(cmd);
        if (taskId != null) {
            return toolCall("taskflow_get_task", args("taskId", taskId));
        }
        String search = firstQuoted(userText);
        if (search != null) {
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("search", search);
            args.put("limit", 10);
            return toolCall("taskflow_list_tasks", args);
        }
        return text("Which task should I update? Give me the task id "
                + "(for example: `mark task 12 as completed`) or put the task title in quotes.");
    }

    // ---------------------------------------------------------------------
    // Second step: react to a tool result
    // ---------------------------------------------------------------------

    private LlmResponse afterTool(String userText, List<ToolExchange> turn, ToolExchange last) {
        String cmd = command(userText);
        JsonNode data = parseJson(last.result());
        if (data == null) {
            String error = last.result() == null || last.result().isBlank()
                    ? "the tool failed"
                    : last.result().trim();
            return text("I couldn't do that: " + error);
        }

        return switch (last.name()) {
            case "taskflow_list_projects" -> afterProjects(userText, cmd, data);
            case "taskflow_project_summary" -> text(formatProjectSummary(data));
            case "taskflow_list_members" -> text(formatMembers(data));
            case "taskflow_get_task" -> isUpdateIntent(cmd)
                    ? afterTaskLoaded(cmd, data)
                    : text(formatTask(data));
            case "taskflow_list_tasks" -> {
                if (isBulkStatusIntent(cmd) || isBulkDeleteIntent(cmd)) {
                    yield afterBulkList(cmd, data);
                }
                if (isOutstandingIntent(cmd)) {
                    yield text(formatOutstanding(data));
                }
                yield isUpdateIntent(cmd) && !alreadyFetchedTask(turn)
                        ? afterTaskSearch(userText, cmd, data)
                        : text(formatTaskList(data));
            }
            case "taskflow_overdue_tasks" -> (isBulkStatusIntent(cmd) || isBulkDeleteIntent(cmd))
                    ? afterBulkList(cmd, data)
                    : text(formatOverdue(data));
            case "taskflow_my_tasks" -> text(formatMyTasks(data));
            case "taskflow_dashboard" -> text(formatDashboard(data));
            case "taskflow_activity_report" -> text(formatActivityReport(data));
            case "taskflow_team_ranking" -> text(formatTeamRanking(data));
            case "taskflow_whoami" -> text(formatWhoami(data));
            case "taskflow_list_comments" -> text(formatComments(data));
            default -> text("Done.");
        };
    }

    private LlmResponse afterProjects(String userText, String cmd, JsonNode data) {
        JsonNode projects = data.path("projects");
        if (!projects.isArray()) {
            projects = objectMapper.createArrayNode();
        }
        if (isCreateIntent(cmd)) {
            return createTaskCall(userText, cmd, projects);
        }
        if (isDeleteProjectIntent(cmd)) {
            JsonNode project = selectProject(userText, projects);
            if (project == null) {
                return text(projectChoiceMessage(projects, "delete"));
            }
            return toolCall("taskflow_delete_project",
                    args("projectId", project.path("id").asLong()));
        }
        if (isUpdateProjectIntent(cmd)) {
            JsonNode project = selectProject(userText, projects);
            if (project == null) {
                return text(projectChoiceMessage(projects, "update"));
            }
            return projectUpdateCall(userText, project.path("id").asLong());
        }
        if (isAddMemberIntent(cmd)) {
            JsonNode project = selectProject(userText, projects);
            if (project == null) {
                return text(projectChoiceMessage(projects, "add the member to"));
            }
            String email = firstEmail(userText);
            if (email == null) {
                return text("Which email address should I add? For example: "
                        + "`add alice@example.com to project " + project.path("name").asString("Launch")
                        + "`.");
            }
            return toolCall("taskflow_add_project_member", args(
                    "projectId", project.path("id").asLong(),
                    "email", email
            ));
        }
        if (isRemoveMemberIntent(cmd)) {
            JsonNode project = selectProject(userText, projects);
            if (project == null) {
                return text(projectChoiceMessage(projects, "remove the member from"));
            }
            Long memberUserId = memberUserId(userText);
            if (memberUserId == null) {
                return text("Which user should I remove? Use their user id from the project's "
                        + "member list, for example: `remove user 7 from project "
                        + project.path("name").asString("Launch") + "`.");
            }
            return toolCall("taskflow_remove_project_member", args(
                    "projectId", project.path("id").asLong(),
                    "memberUserId", memberUserId
            ));
        }
        if (isLeaveProjectIntent(cmd)) {
            JsonNode project = selectProject(userText, projects);
            if (project == null) {
                return text(projectChoiceMessage(projects, "leave"));
            }
            return toolCall("taskflow_leave_project",
                    args("projectId", project.path("id").asLong()));
        }
        if (isProjectSummaryIntent(cmd)) {
            JsonNode project = selectProject(userText, projects);
            if (project == null) {
                return text(projectChoiceMessage(projects, "summarize"));
            }
            return toolCall("taskflow_project_summary", args("projectId", project.path("id").asLong()));
        }
        if (isMembersIntent(cmd)) {
            JsonNode project = selectProject(userText, projects);
            if (project == null) {
                return text(projectChoiceMessage(projects, "list the members of"));
            }
            return toolCall("taskflow_list_members", args("projectId", project.path("id").asLong()));
        }
        return text(formatProjects(data));
    }

    private LlmResponse createTaskCall(String userText, String cmd, JsonNode projects) {
        if (projects.isEmpty()) {
            return text("You don't belong to any projects yet, so I can't add a task. "
                    + "Create a project in TaskFlow first.");
        }
        JsonNode project = selectProject(userText, projects);
        if (project == null) {
            return text(projectChoiceMessage(projects, "add a task to"));
        }
        String projectName = project.path("name").asString("");
        String title = extractTitle(userText, projectName);
        if (title == null || title.length() < 2) {
            return text("Sure \u2014 what should the task be called? For example: "
                    + "Create a task \"Draft launch notes\" in " + projectName + ".");
        }
        return toolCall("taskflow_create_task", args(
                "projectId", project.path("id").asLong(),
                "title", title,
                "priority", extractPriority(userText),
                "dueDate", extractDueDate(userText)
        ));
    }

    private LlmResponse createProjectCall(String userText) {
        String name = extractProjectName(userText);
        if (name == null || name.length() < 2) {
            return text("Sure \u2014 what should the project be called? For example: "
                    + "Create a project called \"Website refresh\".");
        }
        return toolCall("taskflow_create_project", args(
                "name", name,
                "status", extractProjectStatus(userText),
                "startDate", extractStartDate(userText),
                "dueDate", extractDueDate(userText)
        ));
    }

    private LlmResponse projectUpdateCall(String userText, long projectId) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("projectId", projectId);

        Matcher renamed = RENAMED_PROJECT.matcher(userText);
        Matcher nameChange = PROJECT_NAME_CHANGE.matcher(userText);
        if (renamed.find()) {
            args.put("name", cleanTitle(renamed.group(1)));
        } else if (nameChange.find()) {
            args.put("name", cleanTitle(nameChange.group(1)));
        }
        String status = extractProjectStatus(userText);
        if (status != null) {
            args.put("status", status);
        }
        String startDate = extractStartDate(userText);
        if (startDate != null) {
            args.put("startDate", startDate);
        }
        String dueDate = extractDueDate(userText);
        if (dueDate != null) {
            args.put("dueDate", dueDate);
        }
        if (args.size() == 1) {
            return text("What should I change on project #" + projectId
                    + "? I can update its name, status, start date or due date.");
        }
        return toolCall("taskflow_update_project", args);
    }

    private static String extractProjectName(String userText) {
        Matcher named = NAMED_TITLE.matcher(userText);
        if (named.find()) {
            String name = cleanTitle(named.group(1));
            if (name.length() >= 2) {
                return capitalize(name);
            }
        }
        Matcher project = PROJECT_NAME.matcher(userText);
        if (project.find()) {
            String name = cleanTitle(project.group(1));
            if (name.length() >= 2 && !name.matches("(?i)\\d+")) {
                return capitalize(name);
            }
        }
        String quoted = firstQuoted(userText);
        return quoted == null ? null : cleanTitle(quoted);
    }

    private static String extractProjectStatus(String text) {
        String cmd = text.toLowerCase(Locale.ROOT);
        if (cmd.contains("on hold") || cmd.contains("on_hold") || cmd.contains("paused")) {
            return "ON_HOLD";
        }
        if (cmd.contains("planning") || cmd.contains("planned")) {
            return "PLANNING";
        }
        if (cmd.contains("active")) {
            return "ACTIVE";
        }
        if (cmd.contains("complete") || cmd.contains("done") || cmd.contains("finish")) {
            return "COMPLETED";
        }
        return null;
    }

    private static String extractStartDate(String text) {
        Matcher matcher = START_DATE.matcher(text);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static String firstEmail(String text) {
        Matcher matcher = EMAIL.matcher(text);
        return matcher.find() ? matcher.group() : null;
    }

    private static Long commentId(String cmd) {
        Matcher matcher = COMMENT_ID.matcher(cmd);
        return matcher.find() ? parseLong(matcher.group(1)) : null;
    }

    private static Long memberUserId(String text) {
        Matcher matcher = MEMBER_USER_ID.matcher(text);
        return matcher.find() ? parseLong(matcher.group(1)) : null;
    }

    private static Long parseLong(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static boolean alreadyFetchedTask(List<ToolExchange> turn) {
        return turn.stream().anyMatch(exchange -> "taskflow_get_task".equals(exchange.name()));
    }

    private LlmResponse afterTaskLoaded(String cmd, JsonNode task) {
        if (!task.isObject()) {
            return text("I couldn't find that task.");
        }
        return updateCallFor(cmd, task);
    }

    private LlmResponse afterTaskSearch(String userText, String cmd, JsonNode data) {
        JsonNode tasks = data.path("tasks");
        if (!tasks.isArray() || tasks.isEmpty()) {
            String search = firstQuoted(userText);
            return text("I couldn't find a task matching \""
                    + (search == null ? "that" : search) + "\".");
        }
        JsonNode chosen = tasks.get(0);
        String search = firstQuoted(userText);
        if (search != null) {
            for (JsonNode task : tasks) {
                if (task.path("title").asString("").equalsIgnoreCase(search)) {
                    chosen = task;
                    break;
                }
            }
        }
        return updateCallFor(cmd, chosen);
    }

    private LlmResponse updateCallFor(String cmd, JsonNode task) {
        long taskId = task.path("id").asLong();
        String title = task.path("title").asString("");
        String currentStatus = task.path("status").asString("");
        String targetStatus = targetStatus(cmd);
        String priority = extractPriority(cmd);
        String dueDate = extractDueDate(cmd);

        String newStatus = targetStatus == null ? null : nextStatus(currentStatus, targetStatus);
        boolean statusAlreadyMatches = targetStatus != null && newStatus == null;
        boolean hasOtherChange = priority != null || dueDate != null;

        if (statusAlreadyMatches && !hasOtherChange) {
            return text("Task #" + taskId + " \"" + title + "\" is already " + currentStatus + ".");
        }
        if (targetStatus == null && !hasOtherChange) {
            return text("What should I change on task #" + taskId + " \"" + title
                    + "\"? I can update its status, priority or due date.");
        }

        Map<String, Object> args = new LinkedHashMap<>();
        args.put("taskId", taskId);
        if (newStatus != null) {
            args.put("status", newStatus);
        }
        if (priority != null) {
            args.put("priority", priority);
        }
        if (dueDate != null) {
            args.put("dueDate", dueDate);
        }
        return toolCall("taskflow_update_task", args);
    }

    /**
     * TaskFlow only allows one-step transitions. If the requested status is
     * two steps away (initial status to completed, or completed back to the
     * initial status), propose the intermediate IN_PROGRESS step instead.
     */
    private static String nextStatus(String current, String target) {
        if (current == null || current.isBlank()) {
            return target;
        }
        if (current.equals(target)) {
            return null;
        }
        boolean allowed = switch (current) {
            case "TODO" -> target.equals("IN_PROGRESS");
            case "IN_PROGRESS" -> target.equals("TODO") || target.equals("COMPLETED");
            case "COMPLETED" -> target.equals("IN_PROGRESS");
            default -> true;
        };
        return allowed ? target : "IN_PROGRESS";
    }

    // ---------------------------------------------------------------------
    // Intent and argument parsing
    // ---------------------------------------------------------------------

    /** Lowercases the message and strips leading politeness phrases. */
    private static String command(String userText) {
        String text = userText == null ? "" : userText.trim().toLowerCase(Locale.ROOT);
        for (int i = 0; i < 3; i++) {
            String stripped = text.replaceFirst(
                    "^(please|can you|could you|would you|will you|i want to|i'd like to"
                            + "|i would like to|i need to|help me(?: to)?|let's)\\b[\\s,]*",
                    "");
            if (stripped.equals(text)) {
                break;
            }
            text = stripped;
        }
        return text;
    }

    private static boolean isCreateProjectIntent(String cmd) {
        return cmd.matches("^(?:create|make|new)\\s+(?:a\\s+|an\\s+)?(?:new\\s+)?projects?\\b.*")
                || cmd.matches("^(?:create|make)\\s+project\\s+.*");
    }

    private static boolean isDeleteProjectIntent(String cmd) {
        return cmd.matches("^(?:delete|remove|destroy|archive)\\b.*\\bprojects?\\b.*")
                && !cmd.contains(" from project")
                && !cmd.matches(".*\\b(?:member|user)\\b.*");
    }

    private static boolean isUpdateProjectIntent(String cmd) {
        return cmd.contains("project")
                && (cmd.startsWith("rename ") || cmd.startsWith("retitle ")
                || cmd.startsWith("update project") || cmd.startsWith("change project")
                || cmd.matches("^(?:rename|retitle)\\s+.*\\bproject\\b.*"));
    }

    private static boolean isAddMemberIntent(String cmd) {
        if (!cmd.startsWith("add ") && !cmd.startsWith("invite ")) {
            return false;
        }
        return (cmd.contains("project") || cmd.contains("member") || cmd.contains("to "))
                && firstEmail(cmd) != null;
    }

    private static boolean isRemoveMemberIntent(String cmd) {
        return cmd.matches("^(?:remove|delete)\\b.*\\b(?:member|user)\\b.*")
                && (cmd.contains("from project") || cmd.contains("project"));
    }

    private static boolean isLeaveProjectIntent(String cmd) {
        return cmd.matches("^(?:leave|quit)\\b.*\\bprojects?\\b.*");
    }

    private static boolean isDeleteTaskIntent(String cmd) {
        return cmd.matches("^(?:delete|remove|destroy)\\b.*\\btasks?\\b.*");
    }

    private static boolean isBulkDeleteIntent(String cmd) {
        return cmd.matches("^(?:delete|remove|destroy)\\b.*\\ball\\b.*\\btasks?\\b.*");
    }

    private static boolean isBulkStatusIntent(String cmd) {
        if (!cmd.contains("all") || !cmd.matches(".*\\btasks?\\b.*")) {
            return false;
        }
        if (cmd.matches("^(?:delete|remove|destroy)\\b.*")) {
            return false;
        }
        return BULK_STATUS_LEAD.matcher(cmd).matches()
                || cmd.matches("^all\\b.*\\btasks?\\b.*(?:->|=>|\\u2192|\\bto\\b|\\binto\\b).*");
    }

    private static boolean isOutstandingIntent(String cmd) {
        boolean mentionsOutstanding = cmd.contains("outstanding")
                || cmd.contains("unfinished")
                || cmd.matches(".*\\bopen\\s+tasks?\\b.*");
        if (!mentionsOutstanding) {
            return false;
        }
        if (isBulkStatusIntent(cmd) || isBulkDeleteIntent(cmd) || isOverdueIntent(cmd)) {
            return false;
        }
        return !cmd.matches("^(?:delete|remove|move|change|set|mark|update|put|turn|reopen)\\b.*");
    }

    private static boolean isActivityReportIntent(String cmd) {
        return cmd.contains("activity")
                || cmd.contains("what did i do")
                || cmd.contains("analyze my work")
                || cmd.contains("analyse my work")
                || cmd.contains("my report");
    }

    private static boolean isTeamRankingIntent(String cmd) {
        return cmd.matches(".*\\brank(?:ing|ings|ed)?\\b.*")
                || cmd.contains("leaderboard")
                || cmd.contains("who is doing the most")
                || cmd.contains("who's doing the most")
                || cmd.contains("compare the team")
                || cmd.contains("team performance");
    }

    private static boolean isDeleteCommentIntent(String cmd) {
        return cmd.matches("^(?:delete|remove)\\b.*\\bcomments?\\b.*");
    }

    private static boolean isAddCommentIntent(String cmd) {
        return (cmd.matches("^(?:comment|add\\s+(?:a\\s+)?comment)\\b.*"))
                && (cmd.contains("task") || taskId(cmd) != null);
    }

    private static boolean isListCommentsIntent(String cmd) {
        return cmd.contains("comment") && !cmd.matches("^.*\\b(?:delete|remove)\\b.*");
    }

    private static boolean isCreateIntent(String cmd) {
        return cmd.matches("^(?:create|add|make|new)\\b.*\\btasks?\\b.*")
                && taskId(cmd) == null
                && !cmd.contains("comment")
                && !cmd.contains("member");
    }

    private static boolean isUpdateIntent(String cmd) {
        return cmd.matches("^(?:mark|set|move|update|change|complete|finish|reopen|start|close)\\b.*")
                && (cmd.contains("task") || taskId(cmd) != null);
    }

    private static boolean isProjectSummaryIntent(String cmd) {
        return cmd.startsWith("summarize ")
                || (cmd.contains("project") && (cmd.contains("summar")
                        || cmd.contains("status")
                        || cmd.contains("overview")
                        || cmd.contains("progress")
                        || cmd.contains("how is")
                        || cmd.contains("how's")
                        || cmd.contains("health")));
    }

    private static boolean isMembersIntent(String cmd) {
        return cmd.contains("member") || cmd.contains("who is on") || cmd.contains("who's on")
                || cmd.contains("team of");
    }

    private static boolean isDashboardIntent(String cmd) {
        return cmd.contains("dashboard")
                || cmd.contains("overview")
                || cmd.contains("my stats")
                || (cmd.contains("summary") && !cmd.contains("project"));
    }

    private static boolean isOverdueIntent(String cmd) {
        return cmd.contains("overdue")
                || cmd.contains("past due")
                || (cmd.contains("late") && cmd.contains("task"));
    }

    private static boolean isMyTasksIntent(String cmd) {
        return cmd.matches(".*\\bmy\\b.*\\btasks?\\b.*")
                || cmd.contains("assigned to me")
                || cmd.contains("what should i work on")
                || cmd.contains("my work");
    }

    private static boolean isWhoamiIntent(String cmd) {
        return cmd.contains("who am i")
                || cmd.contains("whoami")
                || cmd.contains("who i am")
                || cmd.contains("my profile")
                || cmd.contains("my account")
                || cmd.contains("my email")
                || cmd.contains("my name");
    }

    private static boolean isListProjectsIntent(String cmd) {
        return cmd.contains("project");
    }

    private static boolean isTaskDetailsIntent(String cmd) {
        if (taskId(cmd) == null) {
            return false;
        }
        return cmd.matches("^(?:task|show|get|open|view)\\b.*")
                && (cmd.contains("task") || cmd.matches("^#\\d+$"));
    }

    private static boolean isListTasksIntent(String cmd) {
        return cmd.contains("task");
    }

    private static String statusFilter(String cmd) {
        if (cmd.contains("in progress") || cmd.contains("in_progress") || cmd.contains("doing")) {
            return "IN_PROGRESS";
        }
        if (cmd.contains("completed") || cmd.contains("done") || cmd.contains("finished")) {
            return "COMPLETED";
        }
        if (cmd.contains("todo") || cmd.contains("to do") || cmd.contains("open")) {
            return "TODO";
        }
        return null;
    }

    private static String targetStatus(String cmd) {
        if (cmd.contains("in progress") || cmd.contains("in_progress")
                || cmd.matches(".*\\bstart(?:ed|ing)?\\b.*")
                || cmd.contains("working on")) {
            return "IN_PROGRESS";
        }
        if (cmd.contains("reopen") || cmd.contains("re-open") || cmd.contains("reset")
                || cmd.contains("todo") || cmd.contains("to do") || cmd.contains("back to")) {
            return "TODO";
        }
        if (cmd.contains("complete") || cmd.contains("done") || cmd.contains("finish")
                || cmd.contains("close")) {
            return "COMPLETED";
        }
        return null;
    }

    private static String extractPriority(String text) {
        Matcher matcher = PRIORITY.matcher(text);
        if (matcher.find()) {
            String value = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
            if (value != null) {
                return value.toUpperCase(Locale.ROOT);
            }
        }
        return null;
    }

    private static String extractDueDate(String text) {
        Matcher matcher = DUE_DATE.matcher(text);
        if (matcher.find()) {
            String value = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private static Long taskId(String cmd) {
        Matcher matcher = TASK_ID.matcher(cmd);
        if (matcher.find()) {
            try {
                return Long.parseLong(matcher.group(1));
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static Long explicitProjectId(String userText) {
        Matcher matcher = PROJECT_ID.matcher(userText);
        if (matcher.find()) {
            try {
                return Long.parseLong(matcher.group(1));
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static String firstQuoted(String text) {
        Matcher matcher = QUOTED.matcher(text);
        if (matcher.find()) {
            String value = matcher.group(1).trim();
            return value.length() >= 2 ? value : null;
        }
        return null;
    }

    private static String extractTitle(String userText, String projectName) {
        String text = userText.trim();

        Matcher named = NAMED_TITLE.matcher(text);
        if (named.find()) {
            String title = cleanTitle(named.group(1));
            if (title.length() >= 2) {
                return capitalize(title);
            }
        }

        String quoted = firstQuoted(text);
        if (quoted != null) {
            return cleanTitle(quoted);
        }

        String title = text.replaceFirst(
                "(?i)^\\s*(?:please\\s+|can you\\s+|could you\\s+|would you\\s+|will you\\s+"
                        + "|i want to\\s+|i'd like to\\s+|i need to\\s+|help me(?: to)?\\s+)*"
                        + "(?:create|add|make|new)\\s+(?:a\\s+|an\\s+)?(?:new\\s+)?task"
                        + "(?:\\s+(?:called|titled|named|to))?\\s*",
                "");
        if (projectName != null && !projectName.isBlank()) {
            String quotedName = Pattern.quote(projectName);
            title = title.replaceFirst(
                    "(?i)(?:^|\\s+)(?:in|for|under)\\s+(?:the\\s+)?(?:project\\s+)?[\"']?"
                            + quotedName + "[\"']?(?:\\s+project)?\\b.*$",
                    "");
        }
        title = title.replaceFirst("(?i)\\s+in\\s+(?:the\\s+)?(?:project\\s*)?#?\\d+\\b.*$", "");
        title = title.replaceFirst("(?i)\\s+in\\s+(?:the\\s+)?project\\b.*$", "");
        title = title.replaceFirst("(?i)\\s+(?:with\\s+)?priority\\s+(?:high|medium|low)\\b.*$", "");
        title = title.replaceFirst("(?i)\\s+(?:high|medium|low)\\s+priority\\b.*$", "");
        title = title.replaceFirst("(?i)\\s+due(?:\\s+date)?\\b.*$", "");
        title = title.replaceFirst("(?i)\\s+by\\s+\\d{4}-\\d{2}-\\d{2}\\b.*$", "");
        title = title.replaceFirst("(?i)\\s+assigned\\s+to\\b.*$", "");

        title = cleanTitle(title);
        if (title.length() < 2) {
            return null;
        }
        return capitalize(title);
    }

    private static String cleanTitle(String value) {
        return value == null ? "" : value
                .replaceAll("^[\\s,;:\"'\u201c\u2018]+", "")
                .replaceAll("[\\s.,;:!?\"'\u201d\u2019]+$", "")
                .trim();
    }

    private static String capitalize(String value) {
        if (value.isEmpty()) {
            return value;
        }
        return Character.toUpperCase(value.charAt(0)) + value.substring(1);
    }

    private static JsonNode selectProject(String userText, JsonNode projects) {
        Long explicitId = explicitProjectId(userText);
        if (explicitId != null) {
            for (JsonNode project : projects) {
                if (project.path("id").asLong() == explicitId) {
                    return project;
                }
            }
            return null;
        }

        String lowerText = userText.toLowerCase(Locale.ROOT);
        JsonNode best = null;
        int bestLength = 0;
        for (JsonNode project : projects) {
            String name = project.path("name").asString("").trim();
            if (name.length() >= 2 && lowerText.contains(name.toLowerCase(Locale.ROOT))
                    && name.length() > bestLength) {
                best = project;
                bestLength = name.length();
            }
        }
        if (best != null) {
            return best;
        }
        if (projects.size() == 1) {
            return projects.get(0);
        }
        return null;
    }

    private static String projectChoiceMessage(JsonNode projects, String verb) {
        if (projects.isEmpty()) {
            return "You don't belong to any projects yet.";
        }
        List<String> names = new ArrayList<>();
        for (JsonNode project : projects) {
            names.add("**" + project.path("name").asString("Untitled") + "** (#"
                    + project.path("id").asLong() + ")");
        }
        return "Which project should I " + verb + "? You have: " + String.join(", ", names)
                + ". Mention the project name or id.";
    }

    // ---------------------------------------------------------------------
    // Reply formatting
    // ---------------------------------------------------------------------

    private static String formatProjects(JsonNode data) {
        JsonNode projects = data.path("projects");
        if (!projects.isArray() || projects.isEmpty()) {
            return "You don't belong to any projects yet.";
        }
        int total = data.path("total").asInt(projects.size());
        StringBuilder sb = new StringBuilder("You belong to ").append(total)
                .append(total == 1 ? " project:" : " projects:");
        int shown = 0;
        for (JsonNode project : projects) {
            if (shown >= MAX_LISTED) {
                break;
            }
            sb.append("\n- **").append(project.path("name").asString("Untitled"))
                    .append("** (#").append(project.path("id").asLong()).append(") \u2014 ")
                    .append(project.path("status").asString("UNKNOWN"));
            long taskCount = project.path("taskCount").asLong(0);
            long completed = project.path("completedTaskCount").asLong(0);
            sb.append(", ").append(taskCount).append(taskCount == 1 ? " task" : " tasks")
                    .append(" (").append(completed).append(" completed)");
            long members = project.path("memberCount").asLong(0);
            if (members > 0) {
                sb.append(", ").append(members).append(members == 1 ? " member" : " members");
            }
            shown++;
        }
        if (total > shown) {
            sb.append("\n- ...and ").append(total - shown).append(" more.");
        }
        return sb.toString();
    }

    private static String formatProjectSummary(JsonNode data) {
        JsonNode project = data.path("project");
        JsonNode counts = data.path("taskCounts");
        StringBuilder sb = new StringBuilder();
        sb.append("**").append(project.path("name").asString("Project"))
                .append("** (#").append(project.path("id").asLong()).append(") is ")
                .append(project.path("status").asString("UNKNOWN")).append(".\n");
        sb.append("- **Tasks:** ").append(counts.path("total").asLong(0)).append(" total \u2014 ")
                .append(counts.path("todo").asLong(0)).append(" TODO, ")
                .append(counts.path("inProgress").asLong(0)).append(" in progress, ")
                .append(counts.path("completed").asLong(0)).append(" completed\n");
        sb.append("- **Overdue:** ").append(counts.path("overdue").asLong(0)).append("\n");
        sb.append("- **Due in the next 7 days:** ").append(counts.path("dueSoon").asLong(0));
        JsonNode members = data.path("members");
        if (members.isArray()) {
            sb.append("\n- **Members:** ").append(members.size());
        }
        appendTaskList(sb, data.path("overdueTasks"), "\n\n**Overdue tasks:**");
        appendTaskList(sb, data.path("dueSoonTasks"), "\n\n**Due soon:**");
        return sb.toString();
    }

    private static String formatMembers(JsonNode data) {
        if (!data.isArray() || data.isEmpty()) {
            return "That project has no members yet.";
        }
        StringBuilder sb = new StringBuilder("Project members:");
        int shown = 0;
        for (JsonNode member : data) {
            if (shown++ >= 20) {
                break;
            }
            JsonNode user = member.path("user");
            sb.append("\n- **").append(user.path("fullName").asString("Unknown")).append("**");
            if (user.path("email").isString()) {
                sb.append(" (").append(user.path("email").asString()).append(")");
            }
            String role = member.path("projectRole").asString("");
            if (!role.isBlank()) {
                sb.append(" \u2014 ").append(role);
            }
            if (user.path("id").isNumber()) {
                sb.append(", user #").append(user.path("id").asLong());
            }
        }
        return sb.toString();
    }

    private static String formatComments(JsonNode data) {
        if (!data.isArray() || data.isEmpty()) {
            return "That task has no comments yet.";
        }
        StringBuilder sb = new StringBuilder("Comments:");
        int shown = 0;
        for (JsonNode comment : data) {
            if (shown++ >= MAX_LISTED) {
                break;
            }
            JsonNode author = comment.path("author");
            sb.append("\n- #").append(comment.path("id").asLong()).append(" by **")
                    .append(author.path("fullName").asString("Unknown")).append("**: ")
                    .append(comment.path("content").asString(""));
        }
        return sb.toString();
    }

    private static String formatTaskList(JsonNode data) {
        JsonNode tasks = data.path("tasks");
        if (!tasks.isArray() || tasks.isEmpty()) {
            return "No tasks matched.";
        }
        StringBuilder sb = new StringBuilder("Found ").append(tasks.size())
                .append(tasks.size() == 1 ? " task:" : " tasks:");
        appendTaskList(sb, tasks, "");
        return sb.toString();
    }

    private static String formatOverdue(JsonNode data) {
        JsonNode tasks = data.path("tasks");
        if (!tasks.isArray() || tasks.isEmpty()) {
            return "You have no overdue tasks. Nice work!";
        }
        StringBuilder sb = new StringBuilder("You have ").append(tasks.size())
                .append(tasks.size() == 1 ? " overdue task:" : " overdue tasks:");
        appendTaskList(sb, tasks, "");
        return sb.toString();
    }

    private static String formatMyTasks(JsonNode data) {
        JsonNode tasks = data.path("tasks");
        if (!tasks.isArray() || tasks.isEmpty()) {
            return "You have no tasks assigned to you.";
        }
        StringBuilder sb = new StringBuilder("You have ").append(tasks.size())
                .append(tasks.size() == 1 ? " task assigned to you:" : " tasks assigned to you:");
        appendTaskList(sb, tasks, "");
        return sb.toString();
    }

    private static String formatOutstanding(JsonNode data) {
        JsonNode tasks = data.path("tasks");
        if (!tasks.isArray() || tasks.isEmpty()) {
            return "You have no outstanding tasks. Nice work!";
        }
        StringBuilder sb = new StringBuilder("There ").append(tasks.size() == 1 ? "is " : "are ")
                .append(tasks.size()).append(tasks.size() == 1
                        ? " outstanding task:"
                        : " outstanding tasks:");
        appendTaskList(sb, tasks, "");
        return sb.toString();
    }

    private static String formatActivityReport(JsonNode data) {
        JsonNode project = data.path("projectActivity");
        JsonNode mine = data.path("myActivity");
        StringBuilder sb = new StringBuilder("Activity from **").append(data.path("from").asString("?"))
                .append("** to **").append(data.path("to").asString("?")).append("** across ")
                .append(data.path("scopeProjectCount").asLong(0))
                .append(data.path("scopeProjectCount").asLong(0) == 1
                        ? " accessible project:"
                        : " accessible projects:");
        JsonNode projects = data.path("scopeProjects");
        if (projects.isArray() && !projects.isEmpty()) {
            List<String> names = new ArrayList<>();
            for (JsonNode name : projects) {
                names.add(name.asString(""));
            }
            sb.append(" ").append(String.join(", ", names));
        }
        sb.append("\n\n**Your activity**\n");
        sb.append("- Tasks created by you: ").append(mine.path("tasksCreated").asLong(0)).append("\n");
        sb.append("- Assigned tasks updated: ").append(mine.path("tasksUpdated").asLong(0)).append("\n");
        sb.append("- Assigned tasks completed (estimated): ")
                .append(mine.path("tasksCompletedEstimate").asLong(0)).append("\n");
        sb.append("- Comments added: ").append(mine.path("commentsAdded").asLong(0)).append("\n");
        sb.append("- Current open assigned tasks: ")
                .append(mine.path("openAssignedTasks").asLong(0))
                .append(" (").append(mine.path("overdueAssignedTasks").asLong(0))
                .append(" overdue, ").append(mine.path("highPriorityOpenAssignedTasks").asLong(0))
                .append(" high priority)\n");
        sb.append("\n**Across accessible projects**\n");
        sb.append("- Tasks created: ").append(project.path("tasksCreated").asLong(0)).append("\n");
        sb.append("- Tasks updated: ").append(project.path("tasksUpdated").asLong(0)).append("\n");
        sb.append("- Tasks completed (estimated): ")
                .append(project.path("tasksCompletedEstimate").asLong(0)).append("\n");
        sb.append("- Comments added: ").append(project.path("commentsAdded").asLong(0)).append("\n");
        JsonNode notes = data.path("notes");
        if (notes.isArray() && !notes.isEmpty()) {
            sb.append("\n**Notes:**");
            for (JsonNode note : notes) {
                sb.append("\n- ").append(note.asString(""));
            }
        }
        return sb.toString();
    }

    private static String formatTeamRanking(JsonNode data) {
        JsonNode members = data.path("members");
        if (!members.isArray() || members.isEmpty()) {
            return "There are no team members in the accessible projects yet.";
        }
        StringBuilder sb = new StringBuilder("Team work ranking across ")
                .append(data.path("scopeProjectCount").asLong(0))
                .append(data.path("scopeProjectCount").asLong(0) == 1
                        ? " accessible project:"
                        : " accessible projects:");
        int shown = 0;
        for (JsonNode member : members) {
            if (shown++ >= 25) {
                sb.append("\n- ...and ").append(members.size() - 25).append(" more.");
                break;
            }
            sb.append("\n").append(member.path("rank").asInt(0)).append(". **")
                    .append(member.path("fullName").asString("Unknown")).append("** \u2014 ")
                    .append(member.path("completed").asLong(0)).append(" completed, ")
                    .append(member.path("open").asLong(0)).append(" open (")
                    .append(member.path("overdue").asLong(0)).append(" overdue, ")
                    .append(member.path("highPriorityOpen").asLong(0)).append(" high priority), ")
                    .append(member.path("assignedTotal").asLong(0)).append(" assigned");
            JsonNode roles = member.path("roles");
            if (roles.isArray() && !roles.isEmpty()) {
                List<String> roleNames = new ArrayList<>();
                for (JsonNode role : roles) {
                    roleNames.add(role.asString(""));
                }
                sb.append(" \u2014 ").append(String.join(", ", roleNames));
            }
        }
        String ordering = data.path("ordering").asString("");
        if (!ordering.isBlank()) {
            sb.append("\n\n").append(ordering);
        }
        return sb.toString();
    }

    private static void appendTaskList(StringBuilder sb, JsonNode tasks, String heading) {
        if (!tasks.isArray() || tasks.isEmpty()) {
            return;
        }
        sb.append(heading);
        int shown = 0;
        for (JsonNode task : tasks) {
            if (shown >= MAX_LISTED) {
                sb.append("\n- ...and ").append(tasks.size() - MAX_LISTED).append(" more.");
                break;
            }
            sb.append("\n- ").append(taskLine(task));
            shown++;
        }
    }

    private static String taskLine(JsonNode task) {
        StringBuilder sb = new StringBuilder();
        sb.append("**").append(task.path("title").asString("Untitled")).append("** (#")
                .append(task.path("id").asLong()).append(")");
        String projectName = task.path("projectName").asString("");
        if (!projectName.isBlank()) {
            sb.append(" in ").append(projectName);
        }
        List<String> meta = new ArrayList<>();
        String status = task.path("status").asString("");
        if (!status.isBlank()) {
            meta.add(status);
        }
        String priority = task.path("priority").asString("");
        if (!priority.isBlank()) {
            meta.add(priority + " priority");
        }
        if (task.path("dueDate").isString() && !task.path("dueDate").asString().isBlank()) {
            meta.add("due " + task.path("dueDate").asString());
        }
        JsonNode assignee = task.path("assignedTo");
        if (assignee.isObject() && assignee.path("fullName").isString()) {
            meta.add("assigned to " + assignee.path("fullName").asString());
        }
        if (!meta.isEmpty()) {
            sb.append(" \u2014 ").append(String.join(", ", meta));
        }
        return sb.toString();
    }

    private static String formatDashboard(JsonNode data) {
        StringBuilder sb = new StringBuilder("Here's your dashboard:\n");
        sb.append("- **Projects:** ").append(data.path("projectCount").asLong(0)).append("\n");
        sb.append("- **Assigned tasks:** ").append(data.path("assignedTaskCount").asLong(0))
                .append(" (").append(data.path("completedTaskCount").asLong(0))
                .append(" completed)\n");
        sb.append("- **Overdue:** ").append(data.path("overdueTaskCount").asLong(0)).append("\n");
        sb.append("- **Due in the next 7 days:** ")
                .append(data.path("dueSoonTaskCount").asLong(0)).append("\n");
        JsonNode byStatus = data.path("tasksByStatus");
        if (byStatus.isObject()) {
            sb.append("- **By status:** TODO ").append(byStatus.path("TODO").asLong(0))
                    .append(", IN_PROGRESS ").append(byStatus.path("IN_PROGRESS").asLong(0))
                    .append(", COMPLETED ").append(byStatus.path("COMPLETED").asLong(0));
        }
        JsonNode upcoming = data.path("upcomingTasks");
        if (upcoming.isArray() && !upcoming.isEmpty()) {
            sb.append("\n\n**Upcoming tasks:**");
            int shown = 0;
            for (JsonNode task : upcoming) {
                if (shown++ >= 5) {
                    break;
                }
                sb.append("\n- ").append(taskLine(task));
            }
        }
        return sb.toString();
    }

    private static String formatTask(JsonNode task) {
        if (!task.isObject()) {
            return "I couldn't find that task.";
        }
        StringBuilder sb = new StringBuilder("**").append(task.path("title").asString("Untitled"))
                .append("** (task #").append(task.path("id").asLong()).append(")\n");
        List<String> lines = new ArrayList<>();
        String project = task.path("projectName").asString("");
        if (!project.isBlank()) {
            lines.add("- Project: " + project + " (#" + task.path("projectId").asLong() + ")");
        }
        lines.add("- Status: " + task.path("status").asString("UNKNOWN"));
        lines.add("- Priority: " + task.path("priority").asString("UNKNOWN"));
        if (task.path("startDate").isString()) {
            lines.add("- Start: " + task.path("startDate").asString());
        }
        if (task.path("dueDate").isString()) {
            lines.add("- Due: " + task.path("dueDate").asString());
        }
        JsonNode assignee = task.path("assignedTo");
        lines.add("- Assigned to: " + (assignee.isObject()
                ? assignee.path("fullName").asString("Someone")
                : "Unassigned"));
        String description = task.path("description").asString("");
        if (!description.isBlank()) {
            if (description.length() > 300) {
                description = description.substring(0, 300) + "...";
            }
            lines.add("- Description: " + description);
        }
        sb.append(String.join("\n", lines));
        return sb.toString();
    }

    private static String formatWhoami(JsonNode data) {
        StringBuilder sb = new StringBuilder("You are signed in as **")
                .append(data.path("fullName").asString("Unknown")).append("**");
        if (data.path("email").isString()) {
            sb.append(" (").append(data.path("email").asString()).append(")");
        }
        if (data.path("role").isString()) {
            sb.append(", role ").append(data.path("role").asString());
        }
        sb.append(".");
        return sb.toString();
    }

    // ---------------------------------------------------------------------
    // Conversation and tool-call helpers
    // ---------------------------------------------------------------------

    private List<ToolExchange> toolExchanges(List<LlmMessage> messages) {
        int userIndex = lastUserIndex(messages);
        Map<String, String> names = new HashMap<>();
        List<ToolExchange> exchanges = new ArrayList<>();
        for (int i = userIndex + 1; i < messages.size(); i++) {
            LlmMessage message = messages.get(i);
            if ("assistant".equals(message.role())
                    && message.toolCalls() != null
                    && !message.toolCalls().isEmpty()) {
                names.clear();
                for (LlmToolCall call : message.toolCalls()) {
                    names.put(call.id(), call.name());
                }
            } else if ("tool".equals(message.role())) {
                String name = names.getOrDefault(message.toolCallId(), "");
                exchanges.add(new ToolExchange(name, message.toolCallId(),
                        message.content() == null ? "" : message.content()));
            }
        }
        return exchanges;
    }

    private static int lastUserIndex(List<LlmMessage> messages) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            if ("user".equals(messages.get(i).role())) {
                return i;
            }
        }
        return -1;
    }

    private static String lastUserText(List<LlmMessage> messages) {
        int index = lastUserIndex(messages);
        return index < 0 || messages.get(index).content() == null
                ? ""
                : messages.get(index).content();
    }

    private JsonNode parseJson(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(text);
            return node != null && (node.isObject() || node.isArray()) ? node : null;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private LlmResponse text(String content) {
        return new LlmResponse(content, List.of());
    }

    private LlmResponse toolCall(String name, Map<String, Object> args) {
        String id = "mock-call-" + callCounter.incrementAndGet();
        String json;
        try {
            json = objectMapper.writeValueAsString(args);
        } catch (RuntimeException ex) {
            json = "{}";
        }
        return new LlmResponse(null, List.of(new LlmToolCall(id, name, json)));
    }

    private static Map<String, Object> args(Object... pairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            if (pairs[i + 1] != null) {
                map.put((String) pairs[i], pairs[i + 1]);
            }
        }
        return map;
    }

    private record ToolExchange(String name, String callId, String result) {
    }
}
