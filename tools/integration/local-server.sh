#!/usr/bin/env bash
# Starts the Worker on http://127.0.0.1:$PORT with an empty local D1 and throwaway secrets,
# for the live scenario test (LiveServerScenarioTest). Local and CI use only, never production.
#
#   tools/integration/local-server.sh start   # prints ZUMROS_IT_* lines for $GITHUB_ENV or eval
#   tools/integration/local-server.sh stop
#
# Needs Node.js 22+, `npm ci` in server/, and the admin panel built into admin/dist.
set -euo pipefail

repo=$(cd "$(dirname "$0")/../.." && pwd)
state=${ZUMROS_IT_STATE:-$repo/server/.wrangler/it}
port=${ZUMROS_IT_PORT:-8787}

start() {
  cd "$repo/server"
  if [ -e .dev.vars ]; then
    echo "server/.dev.vars exists and would override the throwaway secrets; move it aside first" >&2
    exit 1
  fi
  [ -d ../admin/dist ] || { echo "Build the admin panel into admin/dist first" >&2; exit 1; }
  rm -rf "$state"
  mkdir -p "$state"
  umask 077
  local bootstrap
  bootstrap=$(node -e "console.log(require('crypto').randomBytes(24).toString('base64url'))")
  {
    echo "PEPPER=$(node -e "console.log(require('crypto').randomBytes(32).toString('base64'))")"
    echo "SOURCE_KEY=$(node -e "console.log(require('crypto').randomBytes(32).toString('base64'))")"
    echo "BOOTSTRAP_TOKEN=$bootstrap"
  } > "$state/secrets.env"

  export WRANGLER_SEND_METRICS=false
  npx wrangler d1 migrations apply zumros-tv --local --persist-to "$state" > "$state/migrate.log" 2>&1 \
    || { cat "$state/migrate.log" >&2; exit 1; }
  # Its own process group, so stop ends wrangler and workerd together.
  setsid nohup npx wrangler dev --local --ip 127.0.0.1 --port "$port" --persist-to "$state" \
    --env-file "$state/secrets.env" --show-interactive-dev-session=false \
    > "$state/wrangler.log" 2>&1 &
  echo $! > "$state/wrangler.pid"

  # Ready once the API answers; prelogin answers any username, known or not.
  for _ in $(seq 1 90); do
    if curl -fsS -o /dev/null -X POST "http://127.0.0.1:$port/api/v1/auth/prelogin" \
      -H 'Content-Type: application/json' -d '{"username":"probe"}' 2>/dev/null; then
      echo "ZUMROS_IT_BASE_URL=http://127.0.0.1:$port"
      echo "ZUMROS_IT_BOOTSTRAP_TOKEN=$bootstrap"
      return 0
    fi
    if ! kill -0 "$(cat "$state/wrangler.pid")" 2>/dev/null; then break; fi
    sleep 1
  done
  echo "The local Worker did not start:" >&2
  cat "$state/wrangler.log" >&2
  exit 1
}

stop() {
  if [ -f "$state/wrangler.pid" ]; then
    kill -- "-$(cat "$state/wrangler.pid")" 2>/dev/null || true
    rm -f "$state/wrangler.pid"
  fi
}

case "${1:-}" in
  start) start ;;
  stop) stop ;;
  *) echo "usage: $0 start|stop" >&2; exit 2 ;;
esac
