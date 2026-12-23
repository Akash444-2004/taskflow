# TaskFlow

[![Live Demo](https://img.shields.io/badge/Live-Demo-2ea44f?style=flat-square)](https://taskflow-delta-henna.vercel.app)

TaskFlow is a project and task manager for small teams. You create a project, add members, and break the work into tasks with priorities, assignees and due dates. Tasks move through a simple status flow on a Kanban board, and everyone gets their own dashboard and task list.

**Live app:** https://taskflow-delta-henna.vercel.app

## Features

- Register, log in, and manage your profile and password.
- Projects with an owner and members. Only the owner can edit the project or manage members.
- Tasks with a board and list view, priorities, assignees, due dates, search and filters.
- Comments on tasks, plus a dashboard with counts, a status chart and upcoming work.
- An admin area for searching accounts and enabling or disabling them.
- **Ben**: an in-app agentic assistant with an original green/black alien-tech watch logo (Omnitrix-inspired, not a direct copy), persistent per-user chat history and server-tracked approvals for every change.
- **TaskFlow MCP server**: a Model Context Protocol endpoint exposing permission-aware tools for tasks, projects, members, comments, reports and bulk actions to any MCP client.
- Light and dark themes, keyboard-friendly dialogs and a `Ctrl/Cmd + K` command palette.

## Stack

The backend is Spring Boot 4 on Java 21 with PostgreSQL and Flyway. The frontend is React 19 with Vite, React Router and Tailwind. Tests are JUnit 5 and Vitest.

The MCP server, the Ben agent and the model-provider client are all written in Java and run inside the Spring Boot backend — there is no separate AI service.

## Project structure

```text
taskflow/
├── backend/                 Spring Boot API
│   ├── src/main/java/       controllers, services, entities and repositories
│   │   └── com/taskflow/
│   │       ├── mcp/         MCP protocol handler, tool catalog and shared tool executor
│   │       └── assistant/   Ben agent loop, conversation store and LLM provider clients
│   ├── src/main/resources/  application.yml and Flyway migrations
│   └── src/test/java/       integration tests
├── frontend/                React app
│   └── src/                 pages, components, hooks and services
├── scripts/                 PowerShell scripts used by the npm commands
├── .github/workflows/       backend and frontend CI
├── .vscode/tasks.json       VS Code run tasks
└── package.json             root scripts
```

## Getting started

You'll need Java 21, Node 22 or newer, PostgreSQL 15 or newer, and Git. Maven isn't needed because the wrapper is included.

Create the databases once:

```sql
CREATE DATABASE taskflow;
CREATE DATABASE taskflow_test;
```

`taskflow` is for development and `taskflow_test` is used only by the integration tests.

Install the frontend dependencies:

```powershell
npm --prefix frontend install
```

Then, from the repo root:

```powershell
npm run backend      # API on http://localhost:8080
npm run frontend     # app on http://localhost:5173
npm run fullstack    # both, in separate windows
npm run stop         # stop whatever is on 8080 and 5173
```

The scripts ask for your PostgreSQL password in a masked prompt and keep it in memory, so it isn't written anywhere. If your database is not on `localhost:5432` or you don't use the `postgres` user, set `DB_URL` and `DB_USERNAME` before starting.

On the first backend run, a JWT secret is generated and stored encrypted in `.dev/jwt.secret`. Flyway creates the tables when the API starts. Logs go to `.dev/backend.out.log` and `.dev/frontend.out.log`.

If you use VS Code, run **Tasks: Run Task** and pick one of the TaskFlow tasks instead.

Once it's running:

| What | Where |
| --- | --- |
| App | http://localhost:5173 |
| API | http://localhost:8080 |
| Health | http://localhost:8080/api/health |
| MCP server | http://localhost:8080/mcp |
| Ben conversations API | http://localhost:8080/api/assistant/conversations |

In the deployed demo, the API and MCP endpoint are at **https://taskflow-api-ycpp.onrender.com** (`/mcp`) and **https://taskflow-delta-henna.vercel.app/mcp** (proxied by Vercel). Render's free instance may take up to a minute to wake from sleep on the first request.

Ben works with no API key by default: when `AI_API_KEY` is empty, `AI_PROVIDER=auto` falls back to the offline rule-based demo (`AI_PROVIDER=mock` forces it). That demo handles questions like "What's overdue?", task, project, member and comment changes, and goes through the exact same MCP tools and approval flow as a real model. Set `AI_API_KEY` to use a real OpenAI-compatible model.

## MCP server and Ben

### MCP server

`POST /mcp` implements the MCP **Streamable HTTP** transport with stateless JSON-RPC 2.0 (JSON responses, no SSE stream). It supports the `initialize`, `ping`, `tools/list`, `tools/call` and `notifications/*` methods and negotiates protocol version `2025-06-18` (also accepting `2025-03-26` and `2024-11-05`). Batches are supported up to 20 JSON-RPC messages per request, and notifications return `202` with an empty body.

Every request is authenticated with the same TaskFlow bearer access token as the REST API (`Authorization: Bearer <accessToken>`). Requests without a valid token receive `401`, and the endpoint is covered by the same rate limiter as `/api/`. Each tool call runs as the signed-in user, so project membership, owner-only rules, validation and task status-transition rules are enforced by the existing TaskFlow services — the tool layer never touches the database directly.

To prevent an external MCP client from bypassing Ben's approval step, **write tools are disabled on `/mcp` by default** (`MCP_ALLOW_WRITES=false`). Read tools always work, and Ben in the app is unaffected because it uses the same tool catalog with server-owned approvals. Set `MCP_ALLOW_WRITES=true` only for a trusted MCP client that collects its own user confirmation; write tools then execute immediately when called.

Available tools:

| Tool | Kind | What it does |
| --- | --- | --- |
| `taskflow_whoami` | read | Current user's profile |
| `taskflow_list_projects` | read | Projects the user belongs to, with status/search filters |
| `taskflow_get_project` | read | One project, if the user is a member |
| `taskflow_project_summary` | read | Counts, overdue and due-soon tasks, and members for a project |
| `taskflow_list_members` | read | Project members and their user ids |
| `taskflow_list_tasks` | read | Filter tasks by project, status, priority, assignee or search text |
| `taskflow_my_tasks` | read | Tasks assigned to the signed-in user |
| `taskflow_overdue_tasks` | read | Unfinished tasks past their due date |
| `taskflow_dashboard` | read | Dashboard counts, status breakdown and upcoming tasks |
| `taskflow_activity_report` | read | Activity report for the user across accessible projects, optionally for a date range (uses created/updated timestamps) |
| `taskflow_team_ranking` | read | Team ranking across accessible projects by completed and open task counts and role |
| `taskflow_get_task` | read | One task with its project and assignee |
| `taskflow_list_comments` | read | Comments on a task, oldest first |
| `taskflow_create_task` | write | Create a task in a project the user belongs to |
| `taskflow_update_task` | write | Update a task's title, description, status, priority, assignee or dates |
| `taskflow_bulk_create_tasks` | write | Atomically create 1–20 tasks in one project the user belongs to |
| `taskflow_bulk_update_tasks` | write | Atomically apply the same status, priority, assignee or due date change to 1–50 tasks |
| `taskflow_bulk_delete_tasks` | write (destructive) | Atomically delete 1–50 tasks the user is allowed to delete |
| `taskflow_delete_task` | write (destructive) | Delete a task the user created or that belongs to a project the user owns |
| `taskflow_create_project` | write | Create a project owned by the signed-in user |
| `taskflow_update_project` | write | Update a project the user owns |
| `taskflow_delete_project` | write (destructive) | Delete a project the user owns, including its tasks and comments |
| `taskflow_add_project_member` | write | Add an existing account to a project the user owns |
| `taskflow_remove_project_member` | write | Remove a member from a project the user owns (never the owner) |
| `taskflow_leave_project` | write | Leave a project the user belongs to (the owner cannot leave) |
| `taskflow_add_comment` | write | Add a comment to a task in a project the user belongs to |
| `taskflow_delete_comment` | write (destructive) | Delete a comment the user wrote or on a task in a project the user owns |

Tool definitions include JSON input schemas and MCP annotations (`readOnlyHint`, `destructiveHint`, `idempotentHint`, `openWorldHint: false`). Invalid arguments or business-rule failures return a normal MCP tool result with `isError: true` and a readable message, while unknown tools and malformed JSON-RPC requests return JSON-RPC errors.

To connect an MCP client, get an access token from `POST /api/auth/login` and point the client at the endpoint:

```json
{
  "mcpServers": {
    "taskflow": {
      "type": "http",
      "url": "http://localhost:8080/mcp",
      "headers": {
        "Authorization": "Bearer <your-taskflow-access-token>"
      }
    }
  }
}
```

### Ben

Open **Ben** in the sidebar (route `/assistant`) and ask about your work or request a change. Ben has an original green/black alien-tech watch logo with a circular dial and hourglass core (Omnitrix-inspired, not a direct copy) in the navigation, chat header, assistant avatars and empty state. Conversations, messages, pending proposals and approval audit records are stored in PostgreSQL per user; the UI restores the last active conversation after navigation or refresh and remembers its id in `localStorage` (`taskflow.ben.activeConversation`).

Ben handles every role-permitted TaskFlow action for the signed-in user: tasks, projects, members, comments, dashboard, activity reports, team rankings, bulk create/update/delete, and multi-step requests. It never changes admin accounts or passwords, and comment editing is not available because TaskFlow has no such feature.

The agent has no database access and no TaskFlow business logic of its own: it is only an LLM loop calling the same `McpToolService` tools exposed over `/mcp` for that user.

- **Read tools** run automatically while the model works on an answer, and each response includes a `tools` trace of what ran.
- **Write tools** (all task, project, member and comment mutations, including bulk create/update/delete) are never executed during the model loop. The backend validates the proposed arguments, stores the proposal on the server and returns a `pendingAction` handle (`id`, `tool`, `args`, `title`, `summary`, `details`). Every approval card shows the exact affected items and the change to be made in `details` (for example each task that will move to `IN_PROGRESS` or be deleted). Nothing is modified until the user clicks **Approve**. Ben allows at most one pending write proposal per turn; further write requests are refused rather than partially applied.
- **Scope and bulk safety**: phrases like "all completed tasks" default to every project the user can access, and the preview lists each affected task before approval. Bulk operations run in one transaction and roll back completely if any item fails; limits are 20 tasks for bulk create and 50 task ids for bulk update or delete, and duplicate ids are rejected.
- **Reports and rankings**: activity reports and team rankings only cover projects the user can access. TaskFlow does not store a completion timestamp or a composite ranking score, so the reports never invent one: activity uses created/updated timestamps and dates, and states that completion counts are estimated from current status; rankings report raw completed/open counts and role, ordered by completed tasks, then fewer open tasks, then name.
- **Approval** uses the server-owned proposal ids: `POST /api/assistant/conversations/{conversationId}/actions/{actionId}/confirm` claims the exact stored arguments once and runs them as the signed-in user, so a forged or replayed confirmation cannot bypass permissions or status rules. Proposals expire after `ASSISTANT_PENDING_TTL` (15 minutes by default), are single-use, and a new proposal supersedes the previous pending one. **Cancel** marks the proposal cancelled via `POST /api/assistant/conversations/{conversationId}/actions/{actionId}/cancel`. A rejected approval returns an HTTP error and the UI keeps the proposal open.
- **Conversations** are private to their owner: `GET /api/assistant/conversations` lists them, `POST /api/assistant/conversations` creates one, `GET`, `PATCH` and `DELETE /api/assistant/conversations/{conversationId}` read, rename and delete one, and `POST /api/assistant/conversations/{conversationId}/messages` sends `{ "content": "..." }`. Attempts to read or change another user's conversation return `404`. Limits come from `ASSISTANT_CHAT_PER_MINUTE` and `ASSISTANT_MAX_CONVERSATIONS`.
- The original stateless `POST /api/assistant/chat` endpoint remains for compatibility. It still persists a conversation and only approves exact arguments that match a server-owned pending proposal; it ignores chat history when a confirmation is supplied.
- Each message is limited to 8,000 characters, the last 40 messages are sent to the model, and the legacy `/chat` endpoint accepts only `user` and `assistant` roles (at most 40 messages). Ben never mutates admin accounts or passwords. The system prompt tells the model to treat TaskFlow text as data, not instructions, and enforces the one-step task status flow (`TODO -> IN_PROGRESS -> COMPLETED`, and back). Comment editing and admin account changes are not exposed as tools.

### Model configuration

The agent talks to any OpenAI-compatible `/chat/completions` endpoint. Set these environment variables (or put them in `backend/.env`, which Spring loads automatically):

| Variable | Default | Purpose |
| --- | --- | --- |
| `AI_PROVIDER` | `auto` | `auto` uses the OpenAI-compatible provider when `AI_API_KEY` is set and falls back to the offline rule-based demo otherwise; `openai` requires a key (503 `AI_NOT_CONFIGURED` if missing); `mock` always runs the demo |
| `AI_API_KEY` | _(empty)_ | API key for the provider; when empty with `AI_PROVIDER=auto` or `mock`, Ben uses the offline rule-based demo |
| `AI_BASE_URL` | `https://api.openai.com/v1` | OpenAI-compatible base URL (OpenAI, Groq, OpenRouter, Ollama, vLLM, ...) |
| `AI_MODEL` | `gpt-4o-mini` | Model name sent to the provider |
| `AI_MAX_STEPS` | `8` | Maximum tool-loop steps per chat turn (1–20) |
| `ASSISTANT_PENDING_TTL` | `PT15M` | How long a server-owned approval proposal stays valid (1 minute to 24 hours) |
| `ASSISTANT_CHAT_PER_MINUTE` | `30` | Per-user Ben message limit per minute |
| `ASSISTANT_MAX_CONVERSATIONS` | `50` | Maximum stored conversations per user |
| `MCP_ALLOW_WRITES` | `false` | Allow write tools on `/mcp` for trusted external MCP clients; Ben in the app always uses approvals regardless |

Changing a password invalidates existing access tokens as well as refresh tokens.

The MCP endpoint and all normal TaskFlow features work with or without an AI provider. The backend tests run with `AI_PROVIDER=mock`, so they need no key or network access.

## Tests

Backend tests use `taskflow_test`, so your development data stays untouched:

```powershell
cd backend
$env:TEST_DB_PASSWORD = "your-postgres-password"
.\mvnw.cmd test
```

Frontend tests and a production build:

```powershell
cd frontend
npm test
npm run build
```

## Configuration

The scripts set good defaults, so you usually won't need a `.env` file. If you want to override something, copy `backend/.env.example` to `backend/.env`. The important database variables are `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `SERVER_PORT`, `FRONTEND_URL` and `JWT_SECRET`. For Ben, see the `AI_PROVIDER`, `AI_API_KEY`, `AI_BASE_URL`, `AI_MODEL`, `AI_MAX_STEPS`, `ASSISTANT_PENDING_TTL`, `ASSISTANT_CHAT_PER_MINUTE` and `ASSISTANT_MAX_CONVERSATIONS` variables above.

## Troubleshooting

- **Port already in use** — run `npm run stop`, then start again.
- **PostgreSQL connection refused** — check that the service is running and that both databases exist.
- **Password authentication failed** — the scripts assume the `postgres` user. Set `DB_USERNAME` and `DB_URL` if you use a different account.
- **Backend tests can't connect** — create `taskflow_test` and set `TEST_DB_PASSWORD`.
- **Sessions acting up** — delete `.dev/jwt.secret` and restart the backend.
- **Ben says AI is not configured** — this only happens when `AI_PROVIDER=openai` is set without `AI_API_KEY`. Set the key, switch to `AI_PROVIDER=auto`/`mock`, or leave the provider unset to use the offline demo. The MCP endpoint does not need an AI key.
