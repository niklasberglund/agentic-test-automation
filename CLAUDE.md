# agentic-testing-framework

Kotlin/Gradle multi-module backend + a Vite/React web frontend. The backend keeps an
element repository of app screens ("views") captured from a device via Appium; the web
UI is where views and elements get named.

## Modules

| Module | What it is |
| --- | --- |
| `core-model` | Plan DSL, DTOs, enums shared by everything else |
| `backend` | Ktor HTTP API + SQLite (Exposed/Flyway) + Claude-backed planner |
| `crawler-core` | Appium page-source → element manifest + fingerprint |
| `crawler-cli` | `crawl` CLI that snapshots a running app into the backend |
| `test-library` | Runtime the sample e2e tests use |
| `samples/e2e-tests` | Sample suite exercising the test library |
| `web` | React 19 + Vite frontend (not part of the Gradle build) |

## Toolchain

- JDK: Gradle uses a **JVM 21 toolchain** (`build.gradle.kts`), resolved automatically —
  a newer local JDK (e.g. 25) is fine.
- Node 20+ / npm for `web/`.

## Build

```bash
./gradlew build            # all Kotlin modules (add -x test to skip tests)
cd web && npm install && npm run build
```

## Run (two processes)

```bash
# 1. Backend — http://localhost:8080
./gradlew :backend:run

# 2. Frontend — http://localhost:5173
cd web && npm run dev
```

Open **http://localhost:5173** — `/` redirects to `/views`.

Vite proxies `/api` → `http://localhost:8080` (override with `BACKEND_URL`), so the
frontend needs no base-URL config.

### Backend environment

- `PORT` — default `8080`
- `DATA_DIR` — default `./data`; holds `agentic.db` (SQLite) and `blobs/`
- `ANTHROPIC_API_KEY` — required only for the planner routes (`/api/plans/*`); the
  client is built from env at startup via `AnthropicOkHttpClient.fromEnv()`

## API surface

`/api/apps`, `/api/apps/{id}/versions`, `/api/app-versions/{id}/views`,
`/api/app-versions/{id}/snapshots`, `/api/views/{id}`, `/api/views/{id}/elements`,
`/api/elements/{id}`, `/api/elements/{id}/locators`, `/api/blobs/{hash}`,
`/api/plans`, `/api/plans/resolve`, `/api/plans/{id}/heal`, `/api/execution-runs`.

There is no `/api/views` collection route — a 404 there is expected.

## Seeding data

A fresh DB is empty, so the web UI shows no views until a snapshot is uploaded. That
requires a running Appium server (`:4723`) and an app on an emulator/device:

```bash
./gradlew :crawler-cli:installDist
./crawler-cli/build/install/crawl/bin/crawl snapshot \
  --app MyApp --app-version 1.0 --view-name "login screen"
```

## Commit messages

Keep them to a single short subject line. No body/extended description, no
`Co-Authored-By` trailer, no generated-with footer.

## Tests

```bash
./gradlew test                      # all modules
./gradlew :backend:test             # backend only
```
