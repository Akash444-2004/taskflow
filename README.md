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
- Light and dark themes, keyboard-friendly dialogs and a `Ctrl/Cmd + K` command palette.

## Stack

The backend is Spring Boot 4 on Java 21 with PostgreSQL and Flyway. The frontend is React 19 with Vite, React Router and Tailwind. Tests are JUnit 5 and Vitest.

## Project structure

```text
taskflow/
├── backend/                 Spring Boot API
│   ├── src/main/java/       controllers, services, entities and repositories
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

The scripts set good defaults, so you usually won't need a `.env` file. If you want to override something, copy `backend/.env.example` to `backend/.env`. The important variables are `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `SERVER_PORT`, `FRONTEND_URL` and `JWT_SECRET`.

For production, generate one random `PROXY_SHARED_SECRET` (for example, `openssl rand -hex 32`) and set the same value in the Render API environment and the Vercel project environment (including Preview if previews should use the production API). The Vercel API route adds it to proxied requests; the API rejects direct requests to protected endpoints. `/api/health` remains available for Render health checks. Configure this in both platforms before deploying a production build.

## Troubleshooting

- **Port already in use** — run `npm run stop`, then start again.
- **PostgreSQL connection refused** — check that the service is running and that both databases exist.
- **Password authentication failed** — the scripts assume the `postgres` user. Set `DB_USERNAME` and `DB_URL` if you use a different account.
- **Backend tests can't connect** — create `taskflow_test` and set `TEST_DB_PASSWORD`.
- **Sessions acting up** — delete `.dev/jwt.secret` and restart the backend.
