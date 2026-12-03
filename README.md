# TaskFlow

TaskFlow is a collaborative project and task management application for small teams. It pairs a Spring Boot REST API with a React single-page app and PostgreSQL.

## Features

- **Accounts** — registration, sign-in, short-lived access tokens, rotating refresh sessions, profile and password updates.
- **Projects** — create projects, invite members by email, assign roles, track progress, leave or delete projects.
- **Tasks** — Kanban board and list views, priorities, assignees, due dates, drag-and-drop status changes, search and filters.
- **Collaboration** — task comments, personal dashboard, and an admin console for account management.
- **Interface** — responsive layout, light and dark themes, command palette (`Ctrl/Cmd + K`), loading skeletons, and accessible dialogs.

## Tech stack

| Layer | Technology |
| --- | --- |
| Backend | Java 21, Spring Boot 4, Spring Web MVC, Spring Data JPA, Spring Security |
| Database | PostgreSQL 15+, Flyway migrations |
| Auth | BCrypt passwords, HS512 JWT access tokens, rotating refresh tokens |
| Frontend | React 19, Vite, React Router, Tailwind CSS, Axios, Recharts, Lucide |
| Tests | JUnit 5, Spring Boot Test, MockMvc, Vitest, React Testing Library |

## Repository layout

```text
taskflow/
├── backend/          Spring Boot API
│   ├── src/main/java/com/taskflow/
│   ├── src/main/resources/db/migration/
│   └── pom.xml
├── frontend/         React SPA
│   └── src/
├── scripts/          PowerShell helpers to run and stop the stack
├── .vscode/tasks.json
├── package.json      Root scripts (backend, frontend, fullstack, stop)
└── README.md
```

## Prerequisites

- **Java 21**
- **Node.js 22 LTS** or newer (Vite requires Node 20.19+ / 22.12+)
- **PostgreSQL 15+** running locally
- **Git**

Maven does not need to be installed globally — the Maven Wrapper is included.

## Local setup

### 1. Create the databases

Using `psql` or pgAdmin, create the development and test databases:

```sql
CREATE DATABASE taskflow;
CREATE DATABASE taskflow_test;
```

The run scripts connect to `localhost:5432` as the `postgres` user by default. If your PostgreSQL user, password, or port is different, see [Configuration](#configuration).

### 2. Install frontend dependencies

```powershell
npm --prefix frontend install
```

The run scripts also do this automatically when `node_modules` is missing.

### 3. Start the app

From the repository root:

```powershell
npm run backend      # API only  -> http://localhost:8080
npm run frontend     # SPA only  -> http://localhost:5173
npm run fullstack    # both, in separate windows
```

You will be prompted for the PostgreSQL password. It is kept in memory for the lifetime of the process and is never written to disk.

**From VS Code:** open the Command Palette (`Ctrl+Shift+P`) → **Tasks: Run Task** → choose `TaskFlow: Run Full Stack`, `TaskFlow: Run Backend`, or `TaskFlow: Run Frontend`.

On first run the backend generates a JWT signing secret and stores it DPAPI-encrypted in `.dev/jwt.secret` (Windows, current user only). Flyway applies the database migrations automatically when the API starts.

Once the API is healthy:

| Service | URL |
| --- | --- |
| Web app | http://localhost:5173 |
| API | http://localhost:8080 |
| Health check | http://localhost:8080/api/health |

### 4. Stop the app

```powershell
npm run stop
```

This stops whatever is listening on ports `8080` and `5173`. PostgreSQL is left running. Process output is appended to `.dev/backend.out.log` and `.dev/frontend.out.log` for troubleshooting.

## Configuration

The run scripts supply these values automatically, so a `.env` file is not required for normal local development.

| Variable | Default | Purpose |
| --- | --- | --- |
| `DB_URL` | `jdbc:postgresql://localhost:5432/taskflow` | JDBC connection URL |
| `DB_USERNAME` | `postgres` | Database user |
| `DB_PASSWORD` | prompted | Database password |
| `SERVER_PORT` | `8080` | API port |
| `FRONTEND_URL` | `http://localhost:5173` | Allowed CORS origin |
| `JWT_SECRET` | generated | Base64 secret for HS512 (at least 64 bytes) |
| `JWT_ACCESS_TTL` | `PT15M` | Access-token lifetime |
| `JWT_REFRESH_TTL` | `P7D` | Refresh-session lifetime |
| `COOKIE_SECURE` | `false` | Set to `true` when serving over HTTPS |

Frontend:

| Variable | Default | Purpose |
| --- | --- | --- |
| `VITE_API_URL` | `/api` (Vite proxy) | API base URL; never put secrets in `VITE_*` variables |

If you run the backend directly instead of through the scripts:

```powershell
cd backend
$env:DB_PASSWORD = "your-postgres-password"
.\mvnw.cmd spring-boot:run
```

You can copy `backend/.env.example` to `backend/.env` for persistent local overrides. Never commit `.env` files.

## Tests

Backend integration tests use a separate `taskflow_test` database so development data is never touched:

```powershell
cd backend
$env:TEST_DB_PASSWORD = "your-postgres-password"
.\mvnw.cmd test
```

Optional overrides: `TEST_DB_URL` (default `jdbc:postgresql://localhost:5432/taskflow_test`) and `TEST_DB_USERNAME` (default `postgres`).

Frontend:

```powershell
cd frontend
npm test
npm run build
```

## Troubleshooting

- **Port already in use** — run `npm run stop`, then start again.
- **`Connection refused` to PostgreSQL** — make sure the PostgreSQL service is running and that `taskflow` and `taskflow_test` exist.
- **Password authentication failed** — the scripts default to the `postgres` user. Set `DB_USERNAME` (and `DB_URL`) before running if you use a different account.
- **Backend tests cannot connect** — create `taskflow_test` and set `TEST_DB_PASSWORD` before running `mvnw.cmd test`.
- **Reset local sessions** — delete `.dev/jwt.secret` and restart the backend. Everyone will need to sign in again.
