package com.taskflow.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import com.jayway.jsonpath.JsonPath;
import com.taskflow.repository.UserRepository;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class McpIntegrationTest {

    private static final String PASSWORD = "Password123";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Test
    void requiresAuthenticationAndListsToolsWithAnnotations() throws Exception {
        mockMvc.perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}"))
                .andExpect(status().isUnauthorized());

        String token = register("Mcp Tools", "mcp-tools@example.com");

        MvcResult initialize = rpc(token, Map.of(
                "jsonrpc", "2.0",
                "id", 1,
                "method", "initialize",
                "params", Map.of(
                        "protocolVersion", "2024-11-05",
                        "capabilities", Map.of(),
                        "clientInfo", Map.of("name", "taskflow-test", "version", "1.0")
                )
        ));
        assertThat(initialize.getResponse().getStatus()).isEqualTo(200);
        JsonNode init = body(initialize);
        assertThat(init.path("id").asInt()).isEqualTo(1);
        assertThat(init.path("result").path("protocolVersion").asString()).isEqualTo("2024-11-05");
        assertThat(init.path("result").path("serverInfo").path("name").asString())
                .isEqualTo("taskflow-mcp");
        assertThat(init.path("result").path("capabilities").path("tools").path("listChanged").asBoolean())
                .isFalse();

        // Unknown requested versions negotiate down to the latest supported one.
        JsonNode fallback = body(rpc(token, Map.of(
                "jsonrpc", "2.0",
                "id", 2,
                "method", "initialize",
                "params", Map.of("protocolVersion", "1999-01-01")
        )));
        assertThat(fallback.path("result").path("protocolVersion").asString()).isEqualTo("2025-06-18");

        JsonNode list = body(rpc(token, "list-1", "tools/list", null));
        assertThat(list.path("id").asString()).isEqualTo("list-1");
        JsonNode tools = list.path("result").path("tools");
        assertThat(tools.isArray()).isTrue();
        assertThat(tools.size()).isEqualTo(12);

        Map<String, JsonNode> byName = new LinkedHashMap<>();
        for (JsonNode tool : tools) {
            byName.put(tool.path("name").asString(), tool);
        }
        assertThat(byName.keySet()).containsExactly(
                "taskflow_whoami",
                "taskflow_list_projects",
                "taskflow_get_project",
                "taskflow_project_summary",
                "taskflow_list_members",
                "taskflow_list_tasks",
                "taskflow_my_tasks",
                "taskflow_overdue_tasks",
                "taskflow_dashboard",
                "taskflow_get_task",
                "taskflow_create_task",
                "taskflow_update_task"
        );

        JsonNode overdueTool = byName.get("taskflow_overdue_tasks");
        assertThat(overdueTool.path("annotations").path("readOnlyHint").asBoolean()).isTrue();
        assertThat(overdueTool.path("annotations").path("destructiveHint").asBoolean()).isFalse();

        JsonNode createTool = byName.get("taskflow_create_task");
        assertThat(createTool.path("annotations").path("readOnlyHint").asBoolean()).isFalse();
        assertThat(createTool.path("annotations").path("idempotentHint").asBoolean()).isFalse();
        assertThat(createTool.path("inputSchema").path("required").toString())
                .contains("projectId", "title");

        JsonNode updateTool = byName.get("taskflow_update_task");
        assertThat(updateTool.path("annotations").path("readOnlyHint").asBoolean()).isFalse();
        assertThat(updateTool.path("annotations").path("idempotentHint").asBoolean()).isTrue();
    }

    @Test
    void readToolsUseTheCallersPermissionsAndData() throws Exception {
        String owner = register("Mcp Owner", "mcp-owner@example.com");
        String outsider = register("Mcp Outsider", "mcp-outsider@example.com");
        long projectId = createProject(owner, "MCP Project");
        long ownerId = userRepository.findByEmailIgnoreCase("mcp-owner@example.com").orElseThrow().getId();

        LocalDate today = LocalDate.now();
        createTask(owner, projectId, Map.of(
                "title", "Fix login",
                "priority", "HIGH",
                "assignedToId", ownerId,
                "dueDate", today.minusDays(2).toString()
        ));
        createTask(owner, projectId, Map.of(
                "title", "Write docs",
                "assignedToId", ownerId,
                "dueDate", today.plusDays(1).toString()
        ));
        createTask(owner, projectId, Map.of(
                "title", "Ship it",
                "status", "COMPLETED",
                "dueDate", today.minusDays(5).toString()
        ));

        JsonNode projects = toolJson(callTool(owner, "taskflow_list_projects", Map.of()));
        assertThat(projects.path("total").asInt()).isEqualTo(1);
        assertThat(projects.path("projects").get(0).path("name").asString()).isEqualTo("MCP Project");

        JsonNode outsiderProjects = toolJson(callTool(outsider, "taskflow_list_projects", Map.of()));
        assertThat(outsiderProjects.path("total").asInt()).isZero();

        JsonNode denied = callTool(outsider, "taskflow_get_project", Map.of("projectId", projectId));
        assertThat(denied.path("isError").asBoolean()).isTrue();
        assertThat(denied.path("content").get(0).path("text").asString())
                .contains("You do not have access to this project.");

        JsonNode overdue = toolJson(callTool(owner, "taskflow_overdue_tasks", Map.of()));
        assertThat(overdue.path("count").asInt()).isEqualTo(1);
        assertThat(overdue.path("tasks").get(0).path("title").asString()).isEqualTo("Fix login");

        JsonNode summary = toolJson(callTool(owner, "taskflow_project_summary",
                Map.of("projectId", projectId)));
        assertThat(summary.path("project").path("name").asString()).isEqualTo("MCP Project");
        assertThat(summary.path("taskCounts").path("total").asLong()).isEqualTo(3);
        assertThat(summary.path("taskCounts").path("todo").asLong()).isEqualTo(2);
        assertThat(summary.path("taskCounts").path("completed").asLong()).isEqualTo(1);
        assertThat(summary.path("taskCounts").path("overdue").asLong()).isEqualTo(1);
        assertThat(summary.path("taskCounts").path("dueSoon").asLong()).isEqualTo(1);
        assertThat(summary.path("members").size()).isEqualTo(1);
        assertThat(summary.path("overdueTasks").get(0).path("title").asString()).isEqualTo("Fix login");
        assertThat(summary.path("dueSoonTasks").get(0).path("title").asString()).isEqualTo("Write docs");

        JsonNode todoTasks = toolJson(callTool(owner, "taskflow_list_tasks",
                Map.of("projectId", projectId, "status", "TODO")));
        assertThat(todoTasks.path("count").asInt()).isEqualTo(2);

        JsonNode members = toolJson(callTool(owner, "taskflow_list_members",
                Map.of("projectId", projectId)));
        assertThat(members.isArray()).isTrue();
        assertThat(members.get(0).path("user").path("fullName").asString()).isEqualTo("Mcp Owner");

        JsonNode whoami = toolJson(callTool(owner, "taskflow_whoami", Map.of()));
        assertThat(whoami.path("fullName").asString()).isEqualTo("Mcp Owner");
        assertThat(whoami.path("email").asString()).isEqualTo("mcp-owner@example.com");

        JsonNode dashboard = toolJson(callTool(owner, "taskflow_dashboard", Map.of()));
        assertThat(dashboard.path("projectCount").asLong()).isEqualTo(1);
        assertThat(dashboard.path("overdueTaskCount").asLong()).isEqualTo(1);
        assertThat(dashboard.path("dueSoonTaskCount").asLong()).isEqualTo(1);

        JsonNode mine = toolJson(callTool(owner, "taskflow_my_tasks", Map.of()));
        assertThat(mine.path("count").asInt()).isEqualTo(2);
    }

    @Test
    void writeToolsMutateThroughTaskFlowRulesAndProtocolHandlesErrors() throws Exception {
        String owner = register("Mcp Writer", "mcp-writer@example.com");
        String outsider = register("Mcp Intruder", "mcp-intruder@example.com");
        long projectId = createProject(owner, "MCP Write");

        JsonNode created = toolJson(callTool(owner, "taskflow_create_task", Map.of(
                "projectId", projectId,
                "title", "Created over MCP",
                "priority", "HIGH"
        )));
        assertThat(created.path("created").asBoolean()).isTrue();
        long taskId = created.path("task").path("id").asLong();
        assertThat(created.path("task").path("status").asString()).isEqualTo("TODO");

        JsonNode invalid = callTool(owner, "taskflow_create_task", Map.of("projectId", projectId));
        assertThat(invalid.path("isError").asBoolean()).isTrue();
        assertThat(invalid.path("content").get(0).path("text").asString())
                .contains("'title' is required");

        JsonNode deniedWrite = callTool(outsider, "taskflow_create_task", Map.of(
                "projectId", projectId,
                "title", "Not allowed"
        ));
        assertThat(deniedWrite.path("isError").asBoolean()).isTrue();
        assertThat(deniedWrite.path("content").get(0).path("text").asString())
                .contains("You do not have access to this project.");

        JsonNode badTransition = callTool(owner, "taskflow_update_task", Map.of(
                "taskId", taskId,
                "status", "COMPLETED"
        ));
        assertThat(badTransition.path("isError").asBoolean()).isTrue();
        assertThat(badTransition.path("content").get(0).path("text").asString())
                .contains("Tasks cannot move from TODO to COMPLETED.");

        JsonNode moved = toolJson(callTool(owner, "taskflow_update_task", Map.of(
                "taskId", taskId,
                "status", "IN_PROGRESS"
        )));
        assertThat(moved.path("task").path("status").asString()).isEqualTo("IN_PROGRESS");

        JsonNode completed = toolJson(callTool(owner, "taskflow_update_task", Map.of(
                "taskId", taskId,
                "status", "COMPLETED"
        )));
        assertThat(completed.path("task").path("status").asString()).isEqualTo("COMPLETED");

        JsonNode renamed = toolJson(callTool(owner, "taskflow_update_task", Map.of(
                "taskId", taskId,
                "title", "Renamed over MCP"
        )));
        assertThat(renamed.path("task").path("title").asString()).isEqualTo("Renamed over MCP");
        assertThat(renamed.path("task").path("status").asString()).isEqualTo("COMPLETED");
        assertThat(renamed.path("task").path("priority").asString()).isEqualTo("HIGH");

        mockMvc.perform(get("/api/tasks/{id}", taskId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Renamed over MCP"))
                .andExpect(jsonPath("$.status").value("COMPLETED"));

        // Notifications are acknowledged without a response body.
        MvcResult notification = mockMvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "jsonrpc", "2.0",
                                "method", "notifications/initialized"
                        ))))
                .andExpect(status().isAccepted())
                .andReturn();
        assertThat(notification.getResponse().getContentAsString()).isEmpty();

        JsonNode unknownTool = body(rpc(owner, 5, "tools/call", Map.of("name", "taskflow_nope")));
        assertThat(unknownTool.path("error").path("code").asInt()).isEqualTo(-32602);
        assertThat(unknownTool.path("error").path("message").asString())
                .contains("Unknown tool: taskflow_nope");

        JsonNode badArgsShape = body(rpc(owner, 6, "tools/call",
                Map.of("name", "taskflow_whoami", "arguments", java.util.List.of(1, 2))));
        assertThat(badArgsShape.path("error").path("code").asInt()).isEqualTo(-32602);

        JsonNode unknownMethod = body(rpc(owner, 7, "resources/list", null));
        assertThat(unknownMethod.path("error").path("code").asInt()).isEqualTo(-32601);

        mockMvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value(-32700))
                .andExpect(jsonPath("$.id").doesNotExist());

        // Batches return one response per request and drop notifications.
        MvcResult batch = mockMvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(java.util.List.of(
                                Map.of("jsonrpc", "2.0", "id", 10, "method", "ping"),
                                Map.of("jsonrpc", "2.0", "method", "notifications/initialized"),
                                Map.of("jsonrpc", "2.0", "id", 11, "method", "tools/call",
                                        "params", Map.of("name", "taskflow_whoami"))
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode responses = body(batch);
        assertThat(responses.isArray()).isTrue();
        assertThat(responses.size()).isEqualTo(2);
        assertThat(responses.get(0).path("id").asInt()).isEqualTo(10);
        assertThat(responses.get(1).path("id").asInt()).isEqualTo(11);
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private MvcResult rpc(String token, Object id, String method, Object params) throws Exception {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("jsonrpc", "2.0");
        payload.put("id", id);
        payload.put("method", method);
        if (params != null) {
            payload.put("params", params);
        }
        return rpc(token, payload);
    }

    private MvcResult rpc(String token, Object payload) throws Exception {
        return mockMvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andReturn();
    }

    private JsonNode callTool(String token, String name, Object args) throws Exception {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("name", name);
        if (args != null) {
            params.put("arguments", args);
        }
        MvcResult result = rpc(token, 1, "tools/call", params);
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JsonNode root = body(result);
        assertThat(root.has("result")).isTrue();
        return root.path("result");
    }

    private JsonNode toolJson(JsonNode toolResult) throws Exception {
        assertThat(toolResult.path("isError").asBoolean(false)).isFalse();
        return objectMapper.readTree(toolResult.path("content").get(0).path("text").asString());
    }

    private JsonNode body(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private String register(String fullName, String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "fullName", fullName,
                                "email", email,
                                "password", PASSWORD
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String token = JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");
        assertThat(token).isNotBlank();
        return token;
    }

    private long createProject(String token, String name) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/projects")
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", name))))
                .andExpect(status().isCreated())
                .andReturn();
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();
    }

    private long createTask(String token, long projectId, Map<String, Object> fields) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/projects/{id}/tasks", projectId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(fields)))
                .andExpect(status().isCreated())
                .andReturn();
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }
}
