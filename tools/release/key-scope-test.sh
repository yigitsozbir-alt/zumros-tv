#!/usr/bin/env bash
# shellcheck disable=SC2016  # each check is a string run by eval
# Tests key-scope.sh: synthetic workflows, each changed in one way the release key could reach
# a job other than the signing step, and then the repository's own workflows. Reads no secret.
set -uo pipefail

here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
failures=0

check() {
    if eval "$2"; then echo "ok   $1"; else echo "FAIL $1"; failures=$((failures + 1)); fi
}

refused_for() { # the last run failed and named the reason
    [ "$1" -ne 0 ] && grep -qF -- "$2" "$work/err"
}

mkdir -p "$work/base/.github/workflows" "$work/base/tools/release"
cat >"$work/base/.github/workflows/publish-release.yml" <<'YML'
name: Publish
on:
  workflow_dispatch:
    inputs:
      tag:
        description: Existing version tag
        required: true
        type: string

permissions: {}

concurrency:
  group: publish-release
  cancel-in-progress: false

jobs:
  prepare:
    runs-on: ubuntu-latest
    permissions:
      contents: read
    steps:
      - uses: actions/checkout@v5
      - name: Check the tag
        run: |
          echo "checked"

  build:
    needs: prepare
    runs-on: ubuntu-latest
    permissions:
      contents: read
    steps:
      - uses: actions/checkout@v5
      - uses: actions/setup-java@v5
        with:
          java-version: 21
      - name: Build
        run: ./gradlew assembleRelease

  sign:
    needs: build
    runs-on: ubuntu-latest
    environment: release
    permissions:
      contents: read
    steps:
      - uses: actions/checkout@v5
        with:
          sparse-checkout: tools/release
      - uses: actions/download-artifact@v5
        with:
          name: release-unsigned
      - name: Sign the release
        shell: bash
        env:
          KEYSTORE_BASE64: ${{ secrets.RELEASE_KEYSTORE_BASE64 }}
          STORE_PASSWORD: ${{ secrets.RELEASE_STORE_PASSWORD }}
        run: |
          set -euo pipefail
          tools/release/sign-release.sh in.apk "$TAG" out
      - uses: actions/upload-artifact@v5
        with:
          name: release-signed
          path: out

  publish:
    needs: sign
    runs-on: ubuntu-latest
    permissions:
      contents: write
    steps:
      - uses: actions/checkout@v5
      - name: Publish
        if: success()
        env:
          GH_TOKEN: ${{ github.token }}
        run: gh release create "$TAG"
YML
cat >"$work/base/.github/workflows/android.yml" <<'YML'
name: Android
on:
  push:
  pull_request:

permissions:
  contents: read

jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v5
      # Only publish-release.yml signs, with ${{ secrets.RELEASE_STORE_PASSWORD }}: a comment, never read.
      - name: Build
        env:
          GRADLE_OPTS: "-Xmx2g" # a comment after a value
        run: ./gradlew assembleRelease
YML
printf '#!/usr/bin/env bash\nset -euo pipefail\necho signed\n' >"$work/base/tools/release/sign-release.sh"

fresh() { rm -rf "$work/v" && cp -r "$work/base" "$work/v"; }
edit() { # edit <file> <old> <new>: the one place <old> stands in <file> becomes <new>
    python3 -I - "$work/v/$1" "$2" "$3" <<'PY'
import sys

path, old, new = sys.argv[1:4]
with open(path, encoding="utf-8") as source:
    text = source.read()
if text.count(old) != 1:
    raise SystemExit(f"test edit: {old!r} stands {text.count(old)} times in {path}")
with open(path, "w", encoding="utf-8") as target:
    target.write(text.replace(old, new))
PY
}
scope() { "$here/key-scope.sh" "$work/v" >"$work/out" 2>"$work/err"; }
P=.github/workflows/publish-release.yml A=.github/workflows/android.yml

fresh
scope
check "key-scope: passes the key named only in the signing step of the release environment's job" \
    '[ $? -eq 0 ] && grep -qF "publish-release.yml, job sign, step \"Sign the release\"" "$work/out"'
check "key-scope: says how many workflows it read" 'grep -qF "2 workflows" "$work/out"'

fresh
edit "$A" '          GRADLE_OPTS: "-Xmx2g" # a comment after a value' '          STORE_PASSWORD: ${{ secrets.ZUMROS_RELEASE_STORE_PASSWORD }}'
scope
check "key-scope: refuses an old release secret, wherever it is named" 'refused_for $? "android.yml:17: names the old release secret ZUMROS_RELEASE_STORE_PASSWORD"'

fresh
edit "$A" '          GRADLE_OPTS: "-Xmx2g" # a comment after a value' '          STORE_PASSWORD: ${{ secrets.RELEASE_STORE_PASSWORD }}'
scope
check "key-scope: refuses the key's secret in a test job" 'refused_for $? "android.yml:17: names the release key'"'"'s secret RELEASE_STORE_PASSWORD outside the signing step"'

fresh
edit "$P" '      - name: Check the tag
        run: |' '      - name: Check the tag
        env:
          K: ${{ secrets.RELEASE_KEYSTORE_BASE64 }}
        run: |'
scope
check "key-scope: refuses the key's secret in another job of the release workflow" 'refused_for $? "outside the signing step"'

fresh
edit "$P" '      - uses: actions/download-artifact@v5
        with:
          name: release-unsigned' '      - uses: actions/download-artifact@v5
        with:
          name: ${{ secrets.RELEASE_STORE_PASSWORD }}'
scope
check "key-scope: refuses it in another step of the signing job" 'refused_for $? "outside the signing step"'

fresh
edit "$P" '          tools/release/sign-release.sh in.apk "$TAG" out' '          echo "${{ secrets.RELEASE_STORE_PASSWORD }}"'
scope
check "key-scope: refuses it in the signing step's script, where it would be written into the script itself" 'refused_for $? "outside the signing step"'

fresh
edit "$P" '          tools/release/sign-release.sh in.apk "$TAG" out' '          # ${{ secrets.RELEASE_STORE_PASSWORD }}
          tools/release/sign-release.sh in.apk "$TAG" out'
scope
check "key-scope: refuses it in a shell comment, which GitHub fills in too" 'refused_for $? "outside the signing step"'

fresh
edit "$P" '    environment: release
    permissions:' '    environment: release
    env:
      STORE_PASSWORD: ${{ secrets.RELEASE_STORE_PASSWORD }}
    permissions:'
scope
check "key-scope: refuses it in the signing job's own env, which every step gets" 'refused_for $? "outside the signing step"'

fresh
edit "$P" 'permissions: {}' 'permissions: {}
env:
  STORE_PASSWORD: ${{ secrets.RELEASE_STORE_PASSWORD }}'
scope
check "key-scope: refuses it in the workflow's env" 'refused_for $? "outside the signing step"'

fresh
edit "$P" '      - name: Build
        run: ./gradlew assembleRelease' '      - name: Sign the release
        env:
          STORE_PASSWORD: ${{ secrets.RELEASE_STORE_PASSWORD }}
        run: ./gradlew assembleRelease'
scope
check "key-scope: refuses a step of that name in a job without the release environment" 'refused_for $? "outside the signing step"'

fresh
edit "$P" '        if: success()' '        if: secrets.RELEASE_STORE_PASSWORD != '"''"
scope
check "key-scope: refuses it in a condition" 'refused_for $? "outside the signing step"'

fresh
edit "$A" '          GRADLE_OPTS: "-Xmx2g" # a comment after a value' '          ALL: ${{ toJSON(secrets) }}'
scope
check "key-scope: refuses every secret handed on at once" 'refused_for $? "hands on every secret"'

fresh
edit "$A" '          GRADLE_OPTS: "-Xmx2g" # a comment after a value' '          ONE: ${{ secrets[format('"'"'RELEASE_{0}'"'"', '"'"'STORE_PASSWORD'"'"')] }}'
scope
check "key-scope: refuses a secret read by a computed name" 'refused_for $? "reads a secret by a computed name"'

fresh
edit "$A" '  build:
    runs-on: ubuntu-latest' '  reuse:
    uses: ./.github/workflows/other.yml
    secrets: inherit
  build:
    runs-on: ubuntu-latest'
scope
check "key-scope: refuses secrets handed to a reusable workflow" 'refused_for $? "hands secrets to another workflow"'

fresh
edit "$P" '  build:
    needs: prepare
    runs-on: ubuntu-latest' '  build:
    needs: prepare
    environment: release
    runs-on: ubuntu-latest'
scope
check "key-scope: refuses a second job bound to the release environment" 'refused_for $? "a second job bound to the release environment"'

fresh
edit "$A" '  build:
    runs-on: ubuntu-latest' '  build:
    environment:
      name: release
    runs-on: ubuntu-latest'
scope
check "key-scope: refuses the release environment in another workflow, in its long form too" 'refused_for $? "binds a job to the release environment outside publish-release.yml"'

fresh
edit "$A" '  build:
    runs-on: ubuntu-latest' '  build:
    environment: ${{ inputs.where }}
    runs-on: ubuntu-latest'
scope
check "key-scope: refuses an environment chosen when the workflow runs" 'refused_for $? "chooses its environment when it runs"'

fresh
edit "$P" '    environment: release
' ''
scope
check "key-scope: refuses a release workflow with no job bound to the release environment" 'refused_for $? "no job is bound to the release environment"'

fresh
edit "$P" '          set -euo pipefail
          tools/release/sign-release.sh' '          set -euo pipefail
          ./gradlew help
          tools/release/sign-release.sh'
scope
check "key-scope: refuses Gradle in the job that holds the key" 'refused_for $? "runs Gradle in the job that holds the release key"'

for action in gradle/actions/setup-gradle@v5 ./.github/actions/sign docker://alpine:3 actions/setup-java@v5; do
    fresh
    edit "$P" '      - uses: actions/download-artifact@v5' "      - uses: $action"
    scope
    check "key-scope: refuses the action $action in the job that holds the key" 'refused_for $? "uses an action the signing job does not allow"'
done

fresh
edit "$P" '    environment: release
    permissions:' '    environment: release
    container: node:22
    permissions:'
scope
check "key-scope: refuses a container in the job that holds the key" 'refused_for $? "runs in a container or beside services"'

fresh
edit "$P" '          set -euo pipefail
          tools/release/sign-release.sh' '          set -euxo pipefail
          tools/release/sign-release.sh'
scope
check "key-scope: refuses shell tracing in the signing job" 'refused_for $? "turns on shell tracing"'

fresh
edit "$P" '        shell: bash
        env:
          KEYSTORE_BASE64' '        shell: bash -x {0}
        env:
          KEYSTORE_BASE64'
scope
check "key-scope: refuses a shell of its own in the signing job" 'refused_for $? "turns on shell tracing"'

fresh
printf '#!/usr/bin/env bash\nset -o xtrace\necho signed\n' >"$work/v/tools/release/sign-release.sh"
scope
check "key-scope: refuses shell tracing in a release script" 'refused_for $? "sign-release.sh:2: turns on shell tracing"'

fresh
printf '#!/usr/bin/env bash\n# set -x would print the key; it is never used here\necho signed\n' >"$work/v/tools/release/sign-release.sh"
scope
check "key-scope: passes a release script that only mentions tracing in a comment" '[ $? -eq 0 ]'

fresh
edit "$A" 'permissions:
  contents: read
' ''
scope
check "key-scope: refuses a workflow that sets no permissions for its token" 'refused_for $? "android.yml: sets no permissions for its token"'

fresh
edit "$A" 'permissions:
  contents: read' 'permissions: write-all'
scope
check "key-scope: refuses every permission granted at once" 'refused_for $? "grants every permission"'

fresh
edit "$A" '  build:
    runs-on: ubuntu-latest' '  build:
    permissions:
      contents: write
    runs-on: ubuntu-latest'
scope
check "key-scope: refuses write access in a test job" 'refused_for $? "grants contents: write;"'

fresh
edit "$P" 'permissions: {}' 'permissions:
  contents: write'
scope
check "key-scope: refuses write access for the whole release workflow" 'refused_for $? "grants contents: write;"'

fresh
edit "$P" '    environment: release
    permissions:
      contents: read' '    environment: release
    permissions:
      contents: write'
scope
check "key-scope: refuses write access in the job that holds the key" 'refused_for $? "grants contents: write;"'

fresh
edit "$P" '    permissions:
      contents: write' '    permissions: { contents: write, pull-requests: write }'
scope
check "key-scope: refuses any other write access, in a flow mapping too" 'refused_for $? "grants pull-requests: write;"'

for trigger in pull_request_target workflow_run; do
    fresh
    edit "$A" '  pull_request:' "  pull_request:
  $trigger:"
    scope
    check "key-scope: refuses a workflow started by $trigger" 'refused_for $? "is started by $trigger"'
done

fresh
edit "$P" 'on:
  workflow_dispatch:' 'on:
  push:
  workflow_dispatch:'
scope
check "key-scope: refuses a release workflow started otherwise than by hand" 'refused_for $? "must start only by hand"'

fresh
edit "$A" '          GRADLE_OPTS: "-Xmx2g" # a comment after a value' '          GRADLE_OPTS: &opts "-Xmx2g"'
scope
check "key-scope: refuses an anchor, which could carry a value elsewhere" 'refused_for $? "cannot be read here"'

fresh
edit "$A" '          GRADLE_OPTS: "-Xmx2g" # a comment after a value' '          GRADLE_OPTS: "-Xmx2g
            -Dx=${{ secrets.RELEASE_STORE_PASSWORD }}"'
scope
check "key-scope: refuses a quoted value that goes on past its line" 'refused_for $? "cannot be read here"'

fresh
edit "$A" '      - name: Build' '	- name: Build'
scope
check "key-scope: refuses a tab in the indentation" 'refused_for $? "cannot be read here"'

fresh
"$here/key-scope.sh" "$work/absent" >"$work/out" 2>"$work/err"
check "key-scope: refuses a directory without workflows" 'refused_for $? "no workflows"'

# The repository's own workflows, as CI and the release workflow check them.
"$here/key-scope.sh" >"$work/out" 2>"$work/err"
check "key-scope: the repository's own workflows name the key only in the signing step" \
    '[ $? -eq 0 ] && grep -qF "publish-release.yml, job sign, step \"Sign the release\"" "$work/out" || { cat "$work/err"; false; }'

if [ "$failures" -ne 0 ]; then
    echo "$failures failed"
    exit 1
fi
echo "all passed"
