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
- **TaskFlow Copilot**: an in-app AI assistant that answers questions and proposes task changes for approval.
- **TaskFlow MCP server**: a Model Context Protocol endpoint exposing the same permission-aware tools to any MCP client.
- Light and dark themes, keyboard-friendly dialogs and a `Ctrl/Cmd + K` command palette.

## Stack

The backend is Spring Boot 4 on Java 21 with PostgreSQL and Flyway. The frontend is React 19 with Vite, React Router and Tailwind. Tests are JUnit 5 and Vitest.

The MCP server, the Copilot agent and the model-provider client are all written in Java and run inside the Spring Boot backend — there is no separate AI service.

## Project structure

```text
taskflow/
├── backend/                 Spring Boot API
│   ├── src/main/java/       controllers, services, entities and repositories
│   │   └── com/taskflow/
│   │       ├── mcp/         MCP protocol handler, tool catalog and shared tool executor
│   │       └── assistant/   Copilot agent loop and LLM provider clients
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
| Copilot chat API | http://localhost:8080/api/assistant/chat |

In the deployed demo, the API and MCP endpoint are at **https://taskflow-api-ycpp.onrender.com** (`/mcp`) and **https://taskflow-delta-henna.vercel.app/mcp** (proxied by Vercel). Render's free instance may take up to a minute to wake from sleep on the first request.

The Copilot works with no API key by default: when `AI_API_KEY` is empty, `AI_PROVIDER=auto` falls back to the offline rule-based demo (`AI_PROVIDER=mock` forces it). That demo handles questions like "What's overdue?", task creation and status updates, and goes through the exact same MCP tools and approval flow as a real model. Set `AI_API_KEY` to use a real OpenAI-compatible model.

## MCP server and Copilot

### MCP server

`POST /mcp` implements the MCP **Streamable HTTP** transport with stateless JSON-RPC 2.0 (JSON responses, no SSE stream). It supports the `initialize`, `ping`, `tools/list`, `tools/call` and `notifications/*` methods and negotiates protocol version `2025-06-18` (also accepting `2025-03-26` and `2024-11-05`). Batches are supported, and notifications return `202` with an empty body.

Every request is authenticated with the same TaskFlow bearer access token as the REST API (`Authorization: Bearer <accessToken>`). Requests without a valid token receive `401`, and the endpoint is covered by the same rate limiter as `/api/`. Each tool call runs as the signed-in user, so project membership, owner-only rules, validation and task status-transition rules are enforced by the existing TaskFlow services — the tool layer never touches the database directly.

Available tools:

| Tool | Kind | What it does |
| --- | --- | --- |
| `taskflow_whoami` | read | Current user's profile |
| `taskflow_list_projects` | read | Projects the user belongs to |
| `taskflow_get_project` | read | One project, if the user is a member |
| `taskflow_project_summary` | read | Counts, overdue and due-soon tasks, and members for a project |
| `taskflow_list_members` | read | Project members and their assignee ids |
| `taskflow_list_tasks` | read | Filter tasks by project, status, priority, assignee or search text |
| `taskflow_my_tasks` | read | Tasks assigned to the signed-in user |
| `taskflow_overdue_tasks` | read | Unfinished tasks past their due date |
| `taskflow_dashboard` | read | Dashboard counts, status breakdown and upcoming tasks |
| `taskflow_get_task` | read | One task with its project and assignee |
| `taskflow_create_task` | write | Create a task in a project the user belongs to |
| `taskflow_update_task` | write | Update a task's title, description, status, priority, assignee or dates |

Tool definitions include JSON input schemas and MCP annotations (`readOnlyHint`, `destructiveHint: false`, `idempotentHint`, `openWorldHint: false`). Invalid arguments or business-rule failures return a normal MCP tool result with `isError: true` and a readable message, while unknown tools and malformed JSON-RPC requests return JSON-RPC errors.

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

### TaskFlow Copilot

Open **Copilot** in the sidebar (route `/assistant`) and ask about your work or request a change. The React page sends the conversation to `POST /api/assistant/chat` with the signed-in user's token:

```json
{ "messages": [{ "role": "user", "content": "What's overdue?" }] }
```

The agent has no database access and no TaskFlow business logic of its own: it is only an LLM loop calling the same `McpToolService` tools exposed over `/mcp` for that user.

- **Read tools** run automatically while the model works on an answer, and each response includes a `tools` trace of what ran.
- **Write tools** (`taskflow_create_task`, `taskflow_update_task`) are never executed during the model loop. The backend validates the proposed arguments, returns a `pendingAction` (`id`, `tool`, `args`, `title`, `summary`) and shows the proposed change in the UI. Nothing is modified until the user clicks **Approve**.
- **Approval** sends `{ "confirm": { "tool": "...", "args": { ... } } }`. The server re-validates the arguments and runs the tool as the signed-in user, so a forged approval cannot bypass permissions or status rules. A rejected approval returns an HTTP error and the UI keeps the proposal open; **Cancel** discards it locally without calling the backend.
- The server only accepts `user` and `assistant` messages from the client (at most 40 messages of 8,000 characters), requires the last message to be from the user, and ignores chat history when a confirmation is supplied. The system prompt tells the model to treat TaskFlow text as data, not instructions, and enforces the one-step task status flow (`TODO -> IN_PROGRESS -> COMPLETED`, and back).

### Model configuration

The agent talks to any OpenAI-compatible `/chat/completions` endpoint. Set these environment variables (or put them in `backend/.env`, which Spring loads automatically):

| Variable | Default | Purpose |
| --- | --- | --- |
| `AI_PROVIDER` | `auto` | `auto` uses the OpenAI-compatible provider when `AI_API_KEY` is set and falls back to the offline rule-based demo otherwise; `openai` requires a key (503 `AI_NOT_CONFIGURED` if missing); `mock` always runs the demo |
| `AI_API_KEY` | _(empty)_ | API key for the provider; when empty with `AI_PROVIDER=auto` or `mock`, Copilot uses the offline rule-based demo |
| `AI_BASE_URL` | `https://api.openai.com/v1` | OpenAI-compatible base URL (OpenAI, Groq, OpenRouter, Ollama, vLLM, ...) |
| `AI_MODEL` | `gpt-4o-mini` | Model name sent to the provider |
| `AI_MAX_STEPS` | `8` | Maximum tool-loop steps per chat turn (1–20) |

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

The scripts set good defaults, so you usually won't need a `.env` file. If you want to override something, copy `backend/.env.example` to `backend/.env`. The important database variables are `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `SERVER_PORT`, `FRONTEND_URL` and `JWT_SECRET`. For the Copilot, see the `AI_PROVIDER`, `AI_API_KEY`, `AI_BASE_URL`, `AI_MODEL` and `AI_MAX_STEPS` variables above.

## Troubleshooting

- **Port already in use** — run `npm run stop`, then start again.
- **PostgreSQL connection refused** — check that the service is running and that both databases exist.
- **Password authentication failed** — the scripts assume the `postgres` user. Set `DB_USERNAME` and `DB_URL` if you use a different account.
- **Backend tests can't connect** — create `taskflow_test` and set `TEST_DB_PASSWORD`.
- **Sessions acting up** — delete `.dev/jwt.secret` and restart the backend.
- **Copilot says AI is not configured** — this only happens when `AI_PROVIDER=openai` is set without `AI_API_KEY`. Set the key, switch to `AI_PROVIDER=auto`/`mock`, or leave the provider unset to use the offline demo. The MCP endpoint does not need an AI key.
