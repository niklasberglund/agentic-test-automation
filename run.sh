#!/usr/bin/env bash
# Start the backend and the web frontend on their fixed ports.
#
# The ports are not negotiable: the Vite proxy points at :8080 and the docs tell
# people to open :5173, so a run that quietly lands somewhere else is worse than
# no run at all. Anything already holding either port is killed first — this
# script restarts, it does not queue behind an older instance.
#
#   ./run.sh            start both
#   ./run.sh --build    build both first, then start
#   ./run.sh --build-only
set -euo pipefail

BACKEND_PORT="${PORT:-8080}"
WEB_PORT="${WEB_PORT:-5173}"

BUILD=0
START=1

usage() {
  sed -n '2,11p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
}

while [ $# -gt 0 ]; do
  case "$1" in
    -b|--build) BUILD=1 ;;
    --build-only) BUILD=1; START=0 ;;
    -h|--help) usage; exit 0 ;;
    *) echo "unknown option: $1" >&2; usage >&2; exit 2 ;;
  esac
  shift
done

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT"

# One repository, one dataset. `DATA_DIR` is resolved against the backend's working
# directory, so a git worktree would otherwise get its own empty agentic.db and the
# operator would open the UI to find their apps, views and runs gone — which is
# indistinguishable from a wipe. `--git-common-dir` points at the main checkout's .git
# from anywhere, including a worktree, so its parent is the one true data location.
# An explicit DATA_DIR always wins, and it must be absolute for the same reason.
if [ -z "${DATA_DIR:-}" ]; then
  common_dir="$(git rev-parse --path-format=absolute --git-common-dir 2>/dev/null || true)"
  if [ -n "$common_dir" ]; then
    DATA_DIR="$(dirname "$common_dir")/backend/data"
  else
    DATA_DIR="$ROOT/backend/data"
  fi
fi
case "$DATA_DIR" in
  /*) ;;
  *) DATA_DIR="$ROOT/$DATA_DIR" ;;
esac
export DATA_DIR

# Killing by port rather than by PID: `./gradlew :backend:run` and `npx vite`
# both serve from a child process, so the PID this script holds is a launcher,
# not the listener. The port is what has to end up free.
free_port() {
  local port="$1" label="$2" pids
  pids="$(lsof -ti "tcp:${port}" -sTCP:LISTEN 2>/dev/null || true)"
  [ -n "$pids" ] || return 0
  echo "==> port ${port} (${label}) in use by PID(s) $(echo $pids) — stopping"
  # shellcheck disable=SC2086
  kill $pids 2>/dev/null || true
  local i
  for i in $(seq 1 20); do
    sleep 0.5
    pids="$(lsof -ti "tcp:${port}" -sTCP:LISTEN 2>/dev/null || true)"
    [ -n "$pids" ] || return 0
  done
  echo "==> PID(s) $(echo $pids) ignored SIGTERM — sending SIGKILL"
  # shellcheck disable=SC2086
  kill -9 $pids 2>/dev/null || true
  sleep 1
}

if [ "$BUILD" = 1 ]; then
  echo "==> building the Kotlin modules"
  ./gradlew --console=plain build
  echo "==> building the web frontend"
  (cd web && { [ -d node_modules ] || npm install; } && npm run build)
fi

[ "$START" = 1 ] || exit 0

BACKEND_PID=""
WEB_PID=""

shutdown() {
  trap - INT TERM EXIT
  echo
  echo "==> shutting down"
  [ -n "$WEB_PID" ] && kill "$WEB_PID" 2>/dev/null || true
  [ -n "$BACKEND_PID" ] && kill "$BACKEND_PID" 2>/dev/null || true
  # The launchers are gone; the servers they spawned may not be.
  free_port "$WEB_PORT" web >/dev/null 2>&1 || true
  free_port "$BACKEND_PORT" backend >/dev/null 2>&1 || true
  wait 2>/dev/null || true
}
trap shutdown INT TERM EXIT

free_port "$BACKEND_PORT" backend
free_port "$WEB_PORT" web

if [ -z "${OPENROUTER_API_KEY:-}" ]; then
  echo "==> OPENROUTER_API_KEY is unset: planning routes and element naming are disabled"
fi

if [ -f "${DATA_DIR}/agentic.db" ]; then
  echo "==> data     ${DATA_DIR}"
else
  echo "==> data     ${DATA_DIR} (new — no agentic.db here yet)"
fi

echo "==> backend  http://localhost:${BACKEND_PORT}"
PORT="$BACKEND_PORT" ./gradlew --console=plain :backend:run &
BACKEND_PID=$!

# The frontend is useless until the API answers, and Vite's proxy logs a wall of
# ECONNREFUSED if it starts first. Wait for a real HTTP response — any status
# will do, including 404, since reaching Ktor at all is the signal.
printf '==> waiting for the backend'
for _ in $(seq 1 180); do
  if curl -sS -o /dev/null -m 2 "http://localhost:${BACKEND_PORT}/api/apps" 2>/dev/null; then
    echo " ok"
    break
  fi
  if ! kill -0 "$BACKEND_PID" 2>/dev/null; then
    echo
    echo "==> backend exited before it started serving" >&2
    exit 1
  fi
  printf '.'
  sleep 1
done

if [ ! -d web/node_modules ]; then
  echo "==> installing web dependencies"
  (cd web && npm install)
fi

echo "==> frontend http://localhost:${WEB_PORT}"
# --strictPort: Vite's default is to hop to the next free port, which would put
# the UI somewhere nobody is looking.
(cd web && exec npx vite --port "$WEB_PORT" --strictPort) &
WEB_PID=$!

# `wait -n` needs bash 4; macOS ships 3.2. Poll instead, so either process
# exiting takes the whole script down and the trap cleans up the other.
while kill -0 "$BACKEND_PID" 2>/dev/null && kill -0 "$WEB_PID" 2>/dev/null; do
  sleep 1
done
