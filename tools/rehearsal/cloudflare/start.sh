#!/usr/bin/env bash
# The deploy command of the project zumros-tv-prova: bash start.sh
set -euo pipefail
cd "$(dirname "$0")/../../../server"
npm ci
exec node ../tools/rehearsal/rehearse.mjs --cloudflare
