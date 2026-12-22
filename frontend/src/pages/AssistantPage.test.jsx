import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";

import AssistantPage from "./AssistantPage";
import { sendAssistantMessage } from "../services/assistant";

vi.mock("../services/assistant", () => ({
  sendAssistantMessage: vi.fn()
}));

function renderPage() {
  return render(<AssistantPage />);
}

describe("AssistantPage", () => {
  beforeEach(() => {
    sendAssistantMessage.mockReset();
  });

  it("shows suggestions and renders a read-only answer with the MCP tool used", async () => {
    sendAssistantMessage.mockResolvedValue({
      reply: "One task is overdue: Fix login.",
      tools: [
        {
          tool: "taskflow_overdue_tasks",
          args: {},
          ok: true,
          resultPreview: '{"count":1}'
        }
      ]
    });

    renderPage();

    expect(screen.getByRole("heading", { name: /how can i help/i })).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "What's overdue?" }));

    expect(await screen.findByText("One task is overdue: Fix login.")).toBeInTheDocument();
    expect(screen.getByText("overdue_tasks")).toBeInTheDocument();
    expect(screen.getByText("What's overdue?")).toBeInTheDocument();

    expect(sendAssistantMessage).toHaveBeenCalledWith({
      messages: [{ role: "user", content: "What's overdue?" }]
    });
  });

  it("waits for approval before running a proposed change", async () => {
    sendAssistantMessage
      .mockResolvedValueOnce({
        reply: "I'll create that task.",
        tools: [],
        pendingAction: {
          id: "action-1",
          tool: "taskflow_create_task",
          args: { projectId: 4, title: "Write docs" },
          title: "Create task",
          summary: 'Create task "Write docs" in project #4'
        }
      })
      .mockResolvedValueOnce({
        reply: "Created task #49.",
        tools: [
          {
            tool: "taskflow_create_task",
            args: { projectId: 4, title: "Write docs" },
            ok: true,
            resultPreview: '{"created":true}'
          }
        ]
      });

    renderPage();

    fireEvent.change(screen.getByLabelText(/message copilot/i), {
      target: { value: "Create a task to write docs in Launch" }
    });
    fireEvent.click(screen.getByRole("button", { name: /send message/i }));

    const card = await screen.findByRole("group", { name: /proposed change/i });
    expect(card).toHaveTextContent("Create task");
    expect(card).toHaveTextContent('Create task "Write docs" in project #4');
    expect(sendAssistantMessage).toHaveBeenCalledTimes(1);
    expect(sendAssistantMessage.mock.calls[0][0].confirm).toBeUndefined();

    fireEvent.click(screen.getByRole("button", { name: /approve/i }));

    expect(await screen.findByText("Created task #49.")).toBeInTheDocument();
    await waitFor(() => {
      expect(screen.queryByRole("group", { name: /proposed change/i })).not.toBeInTheDocument();
    });

    expect(sendAssistantMessage).toHaveBeenCalledTimes(2);
    expect(sendAssistantMessage.mock.calls[1][0]).toMatchObject({
      confirm: {
        tool: "taskflow_create_task",
        args: { projectId: 4, title: "Write docs" }
      }
    });
  });

  it("cancels a proposed change without calling the service", async () => {
    sendAssistantMessage.mockResolvedValueOnce({
      reply: "I'll mark it completed.",
      tools: [],
      pendingAction: {
        id: "action-2",
        tool: "taskflow_update_task",
        args: { taskId: 7, status: "COMPLETED" },
        title: "Update task",
        summary: "Update task #7 — status: COMPLETED"
      }
    });

    renderPage();

    fireEvent.click(screen.getByRole("button", { name: "Show my tasks" }));

    expect(await screen.findByRole("group", { name: /proposed change/i })).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: /cancel/i }));

    expect(
      await screen.findByText("Cancelled — nothing was changed in TaskFlow.")
    ).toBeInTheDocument();
    expect(screen.queryByRole("group", { name: /proposed change/i })).not.toBeInTheDocument();
    expect(sendAssistantMessage).toHaveBeenCalledTimes(1);
  });

  it("shows an error and keeps the proposed change when approval fails", async () => {
    sendAssistantMessage
      .mockResolvedValueOnce({
        reply: "I'll complete it.",
        tools: [],
        pendingAction: {
          id: "action-3",
          tool: "taskflow_update_task",
          args: { taskId: 7, status: "COMPLETED" },
          title: "Update task",
          summary: "Update task #7 — status: COMPLETED"
        }
      })
      .mockRejectedValueOnce(new Error("You do not have permission to do that in TaskFlow."));

    renderPage();

    fireEvent.click(screen.getByRole("button", { name: "Show my tasks" }));
    await screen.findByRole("group", { name: /proposed change/i });

    fireEvent.click(screen.getByRole("button", { name: /approve/i }));

    expect(await screen.findByRole("alert")).toHaveTextContent(
      "You do not have permission to do that in TaskFlow."
    );
    expect(screen.getByRole("group", { name: /proposed change/i })).toBeInTheDocument();
  });
});
