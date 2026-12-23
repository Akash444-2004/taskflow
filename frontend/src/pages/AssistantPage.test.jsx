import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";

import AssistantPage from "./AssistantPage";
import {
  cancelConversationAction,
  confirmConversationAction,
  createConversation,
  deleteConversation,
  getConversation,
  listConversations,
  sendConversationMessage
} from "../services/assistant";

vi.mock("../services/assistant", () => ({
  listConversations: vi.fn(),
  getConversation: vi.fn(),
  createConversation: vi.fn(),
  sendConversationMessage: vi.fn(),
  confirmConversationAction: vi.fn(),
  cancelConversationAction: vi.fn(),
  deleteConversation: vi.fn()
}));

function renderPage() {
  return render(<AssistantPage />);
}

function summary(id, title) {
  return {
    id,
    title,
    createdAt: "2026-12-20T10:00:00Z",
    updatedAt: "2026-12-20T10:00:00Z"
  };
}

function detail(id, title, messages = [], pendingAction = null) {
  return {
    id,
    title,
    createdAt: "2026-12-20T10:00:00Z",
    updatedAt: "2026-12-20T10:05:00Z",
    messages,
    pendingAction
  };
}

function userMessage(id, content) {
  return { id, role: "user", content, tools: [] };
}

function assistantMessage(id, content, tools = []) {
  return { id, role: "assistant", content, tools };
}

const pendingTaskAction = {
  id: "action-1",
  tool: "taskflow_create_task",
  args: { projectId: 4, title: "Write docs" },
  title: "Create task",
  summary: 'Create task "Write docs" in project #4',
  destructive: false,
  expiresAt: "2026-12-20T10:20:00Z"
};

describe("AssistantPage (Ben)", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    window.localStorage.clear();
    listConversations.mockResolvedValue([]);
  });

  it("shows Ben branding and loads persisted conversation history after refresh", async () => {
    window.localStorage.setItem("taskflow.ben.activeConversation", "c1");
    listConversations.mockResolvedValue([summary("c1", "Overdue check")]);
    getConversation.mockResolvedValue(
      detail("c1", "Overdue check", [
        userMessage("m1", "What's overdue?"),
        assistantMessage("m2", "One task is overdue: Fix login.", [
          {
            tool: "taskflow_overdue_tasks",
            args: {},
            ok: true,
            resultPreview: '{"count":1}'
          }
        ])
      ])
    );

    renderPage();

    expect(screen.getByRole("heading", { name: "Ben" })).toBeInTheDocument();
    expect(await screen.findByText("One task is overdue: Fix login.")).toBeInTheDocument();
    expect(screen.getByText("What's overdue?")).toBeInTheDocument();
    expect(screen.getByText("overdue_tasks")).toBeInTheDocument();
    expect(getConversation).toHaveBeenCalledWith("c1");
    expect(
      within(screen.getByRole("complementary", { name: /conversation history/i })).getByText(
        "Overdue check"
      )
    ).toBeInTheDocument();
  });

  it("starts a conversation from a suggestion and renders the answer with MCP tools", async () => {
    createConversation.mockResolvedValue(detail("c2", "New chat"));
    sendConversationMessage.mockResolvedValue(
      detail("c2", "What's overdue?", [
        userMessage("m1", "What's overdue?"),
        assistantMessage("m2", "One task is overdue: Fix login.", [
          {
            tool: "taskflow_overdue_tasks",
            args: {},
            ok: true,
            resultPreview: '{"count":1}'
          }
        ])
      ])
    );

    renderPage();

    expect(await screen.findByRole("heading", { name: /how can i help/i })).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "What's overdue?" }));

    expect(await screen.findByText("One task is overdue: Fix login.")).toBeInTheDocument();
    expect(screen.getByText("overdue_tasks")).toBeInTheDocument();
    expect(createConversation).toHaveBeenCalledTimes(1);
    expect(sendConversationMessage).toHaveBeenCalledWith("c2", "What's overdue?");
  });

  it("restores a pending approval from the server and approves by stored id only", async () => {
    listConversations.mockResolvedValue([summary("c3", "Create docs")]);
    getConversation.mockResolvedValue(
      detail(
        "c3",
        "Create docs",
        [
          userMessage("m1", "Create a task to write docs in Launch"),
          assistantMessage(
            "m2",
            "I can make that change. Please review and approve it below before I touch TaskFlow."
          )
        ],
        pendingTaskAction
      )
    );
    confirmConversationAction.mockResolvedValue(
      detail("c3", "Create docs", [
        userMessage("m1", "Create a task to write docs in Launch"),
        assistantMessage(
          "m2",
          "I can make that change. Please review and approve it below before I touch TaskFlow."
        ),
        assistantMessage("m3", "Created task #49 \"Write docs\" in Launch.", [
          {
            tool: "taskflow_create_task",
            args: { projectId: 4, title: "Write docs" },
            ok: true,
            resultPreview: '{"created":true}'
          }
        ])
      ])
    );

    renderPage();

    const card = await screen.findByRole("group", { name: /proposed change/i });
    expect(card).toHaveTextContent("Create task");
    expect(card).toHaveTextContent('Create task "Write docs" in project #4');
    expect(screen.getByLabelText(/message ben/i)).toBeDisabled();

    fireEvent.click(within(card).getByRole("button", { name: /approve/i }));

    expect(
      await screen.findByText('Created task #49 "Write docs" in Launch.')
    ).toBeInTheDocument();
    await waitFor(() => {
      expect(screen.queryByRole("group", { name: /proposed change/i })).not.toBeInTheDocument();
    });
    expect(confirmConversationAction).toHaveBeenCalledWith("c3", "action-1");
    expect(confirmConversationAction.mock.calls[0]).toHaveLength(2);
  });

  it("cancels a proposed change through the server", async () => {
    listConversations.mockResolvedValue([summary("c4", "Complete task")]);
    getConversation.mockResolvedValue(
      detail(
        "c4",
        "Complete task",
        [userMessage("m1", "Mark task 7 as completed")],
        {
          id: "action-2",
          tool: "taskflow_update_task",
          args: { taskId: 7, status: "COMPLETED" },
          title: "Update task",
          summary: "Update task #7 — status: COMPLETED",
          destructive: false,
          expiresAt: "2026-12-20T10:20:00Z"
        }
      )
    );
    cancelConversationAction.mockResolvedValue(
      detail("c4", "Complete task", [
        userMessage("m1", "Mark task 7 as completed"),
        assistantMessage("m2", "Cancelled — nothing was changed in TaskFlow.")
      ])
    );

    renderPage();

    const card = await screen.findByRole("group", { name: /proposed change/i });
    fireEvent.click(within(card).getByRole("button", { name: /cancel/i }));

    expect(
      await screen.findByText("Cancelled — nothing was changed in TaskFlow.")
    ).toBeInTheDocument();
    expect(screen.queryByRole("group", { name: /proposed change/i })).not.toBeInTheDocument();
    expect(cancelConversationAction).toHaveBeenCalledWith("c4", "action-2");
  });

  it("shows an error and keeps the proposed change when approval fails", async () => {
    listConversations.mockResolvedValue([summary("c5", "Complete task")]);
    getConversation.mockResolvedValue(
      detail(
        "c5",
        "Complete task",
        [userMessage("m1", "Mark task 7 as completed")],
        {
          id: "action-3",
          tool: "taskflow_update_task",
          args: { taskId: 7, status: "COMPLETED" },
          title: "Update task",
          summary: "Update task #7 — status: COMPLETED",
          destructive: false,
          expiresAt: "2026-12-20T10:20:00Z"
        }
      )
    );
    confirmConversationAction.mockRejectedValue(
      new Error("You do not have permission to do that in TaskFlow.")
    );

    renderPage();

    const card = await screen.findByRole("group", { name: /proposed change/i });
    fireEvent.click(within(card).getByRole("button", { name: /approve/i }));

    expect(await screen.findByRole("alert")).toHaveTextContent(
      "You do not have permission to do that in TaskFlow."
    );
    expect(screen.getByRole("group", { name: /proposed change/i })).toBeInTheDocument();
  });

  it("switches between saved conversations and deletes only the selected one", async () => {
    window.localStorage.setItem("taskflow.ben.activeConversation", "c1");
    listConversations.mockResolvedValue([
      summary("c1", "First chat"),
      summary("c2", "Second chat")
    ]);
    getConversation.mockImplementation(async (id) => {
      if (id === "c1") {
        return detail("c1", "First chat", [
          userMessage("m1", "First question"),
          assistantMessage("m2", "First chat answer")
        ]);
      }
      if (id === "c2") {
        return detail("c2", "Second chat", [
          userMessage("m3", "Second question"),
          assistantMessage("m4", "Second chat answer")
        ]);
      }
      return detail(id, "Newest chat", [assistantMessage("m5", "Newest answer")]);
    });
    deleteConversation.mockResolvedValue(undefined);

    renderPage();

    expect(await screen.findByText("First chat answer")).toBeInTheDocument();
    const history = screen.getByRole("complementary", { name: /conversation history/i });

    fireEvent.click(within(history).getByRole("button", { name: "Second chat" }));
    expect(await screen.findByText("Second chat answer")).toBeInTheDocument();

    fireEvent.click(
      within(history).getByRole("button", { name: /delete conversation second chat/i })
    );

    await waitFor(() => {
      expect(deleteConversation).toHaveBeenCalledWith("c2");
    });
    expect(await screen.findByText("First chat answer")).toBeInTheDocument();
    expect(within(history).queryByText("Second chat")).not.toBeInTheDocument();
  });

  it("renders the server-provided affected items on an approval card", async () => {
    listConversations.mockResolvedValue([summary("c7", "Complete many tasks")]);
    getConversation.mockResolvedValue(
      detail("c7", "Complete many tasks", [userMessage("m1", "Move all completed tasks to in progress")], {
        id: "action-5",
        tool: "taskflow_bulk_update_tasks",
        args: { taskIds: [11, 12], status: "IN_PROGRESS" },
        title: "Bulk update tasks",
        summary: "Update 2 tasks — status: IN_PROGRESS.",
        details: ["Task #11; Status: IN_PROGRESS", "Task #12; Status: IN_PROGRESS"],
        destructive: false,
        expiresAt: "2026-12-20T10:20:00Z"
      })
    );

    renderPage();

    const card = await screen.findByRole("group", { name: /proposed change/i });
    expect(card).toHaveTextContent("Update 2 tasks");
    const details = within(card).getByRole("list", {
      name: /affected items and changes/i
    });
    expect(details).toHaveTextContent("Task #11; Status: IN_PROGRESS");
    expect(details).toHaveTextContent("Task #12; Status: IN_PROGRESS");
  });

  it("marks destructive proposals clearly before approval", async () => {
    listConversations.mockResolvedValue([summary("c6", "Delete task")]);
    getConversation.mockResolvedValue(
      detail("c6", "Delete task", [userMessage("m1", "Delete task 12")], {
        id: "action-4",
        tool: "taskflow_delete_task",
        args: { taskId: 12 },
        title: "Delete task",
        summary: "Delete task #12 — this permanently removes the task and its comments.",
        destructive: true,
        expiresAt: "2026-12-20T10:20:00Z"
      })
    );

    renderPage();

    const card = await screen.findByRole("group", { name: /proposed change/i });
    expect(card).toHaveTextContent(/destructive/i);
    expect(card).toHaveTextContent(/permanently removes data/i);
  });
});
