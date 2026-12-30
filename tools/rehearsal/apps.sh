#!/usr/bin/env bash
# The apps that are out there and the servers they may meet, each on an empty local Worker with
# made-up accounts: the released app's own client code against the new server, and the new app's
# against the older server brought back by way-back.sh.
#
#   tools/rehearsal/apps.sh released-app-new-server|new-app-older-server
#
# Needs what rehearse.mjs needs, plus JDK 21 and an Android SDK.
set -euo pipefail

repo=$(cd "$(dirname "$0")/../.." && pwd)
here=$repo/tools/rehearsal
live=$(cat "$here/live-version")
released=$(cat "$here/released-app")
test=app/src/test/java/tv/zumros/app/core/account/LiveServerScenarioTest.kt
work=$(mktemp -d)
export ZUMROS_CLOUD=$work/cloud ZUMROS_WRANGLER=$here/wrangler.mjs NODE_NO_WARNINGS=1

# The clone of a CI job holds one commit.
git -C "$repo" cat-file -e "$live^{commit}" 2>/dev/null || git -C "$repo" fetch --quiet --depth 1 origin "$live"
git -C "$repo" cat-file -e "$released^{commit}" 2>/dev/null || git -C "$repo" fetch --quiet --depth 1 origin tag "$released"

tree() { git -C "$repo" worktree add --quiet --detach "$work/$1" "$2"; }
finish() {
  cd "$repo"
  "$here/wrangler.mjs" stop || true
  for name in server app; do
    git -C "$repo" worktree remove --force "$work/$name" 2>/dev/null || true
  done
  rm -rf "${work:?}"
}
trap finish EXIT

tree server HEAD
case "${1:-}" in
  released-app-new-server)
    export ZUMROS_CLOUD_PORT=8797
    tree app "$released"
    # The scenario of that release, with the two things that are otherwise on the new server:
    # a source belongs to one account, and the administrator reaches it through that account.
    git -C "$work/app" apply "$here/released-app.patch"
    ;;
  new-app-older-server)
    export ZUMROS_CLOUD_PORT=8798
    (cd "$work/server" && tools/rehearsal/way-back.sh "$live")
    tree app HEAD
    # The older server's own scenario, unchanged.
    git show "$live:$test" > "$work/app/$test"
    ;;
  *)
    sed -n '2,8p' "$0" >&2
    exit 2
    ;;
esac

ln -s "$repo/server/node_modules" "$work/server/server/node_modules"
mkdir -p "$ZUMROS_CLOUD" "$work/server/admin/dist"
echo '<!doctype html><title>Rehearsal</title>' > "$work/server/admin/dist/index.html"
(cd "$work/server/server" && node scripts/deploy.mjs > "$work/deploy.log" 2>&1) || { tail -n 20 "$work/deploy.log" "$ZUMROS_CLOUD/worker.log" >&2; exit 1; }

ZUMROS_IT_BASE_URL=http://127.0.0.1:$ZUMROS_CLOUD_PORT
ZUMROS_IT_BOOTSTRAP_TOKEN=$(sed -n 's/^BOOTSTRAP_TOKEN=//p' "$ZUMROS_CLOUD/secrets.env")
export ZUMROS_IT_BASE_URL ZUMROS_IT_BOOTSTRAP_TOKEN
cd "$work/app"
# shellcheck disable=SC2086 # GRADLE_ARGS holds several options.
./gradlew ${GRADLE_ARGS:-} --no-configuration-cache testDebugUnitTest --tests '*LiveServerScenarioTest*'
python3 - <<'PY'
import glob, xml.etree.ElementTree as tree
runs = [tree.parse(path).getroot() for path in glob.glob("app/build/test-results/testDebugUnitTest/*.xml")]
ran, failed, skipped = (sum(int(run.get(key)) for run in runs) for key in ("tests", "failures", "skipped"))
print(f"{ran} test, {failed} failed, {skipped} skipped")
raise SystemExit(0 if ran == 1 and failed == skipped == 0 else 1)
PY
