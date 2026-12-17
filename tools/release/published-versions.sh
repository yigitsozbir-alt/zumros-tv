#!/usr/bin/env bash
# published-versions.sh <tag> [<own draft>]
#
# Every version published before the release <tag>, one line each:
#   <versionCode> release <tag>   every release that is not a draft, from its update.json
#   <versionCode> tag <tag>       every other v* tag in the checkout, from its app/build.gradle.kts:
#                                 a release withdrawn while its tag stayed may still be installed
# Refuses, printing nothing, when a release for <tag> exists already (a draft too: delete it
# first), or when an earlier version cannot be read. <own draft> is the id of the draft the run
# itself made, when it reads the versions again just before publishing it: that one draft, and
# no other release of <tag>, is passed over. GH_REPO names the repository; gh must be
# signed in (GH_TOKEN); run in a checkout that holds every tag.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
fail() {
    echo "published-versions: $*" >&2
    exit 1
}

[ $# -eq 1 ] || [ $# -eq 2 ] || fail "usage: published-versions.sh <tag> [<own draft>]"
tag=$1 own=${2:-}
repo=${GH_REPO:-}
[ -n "$repo" ] || fail "GH_REPO is not set"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

"$here/list-releases.sh" >"$work/releases" 2>"$work/err" || fail "$(cat "$work/err")"
: >"$work/out"
while read -r id name state manifest; do
    if [ "$name" = "$tag" ]; then
        if [ "$id" = "$own" ] && [ "$state" = draft ]; then continue; fi
        fail "a release for $tag exists already ($state, id $id): delete it before publishing $tag again"
    fi
    [ "$state" = published ] || continue
    [ "$manifest" != - ] || fail "release $name has no update.json, so its versionCode cannot be told"
    gh api -H "Accept: application/octet-stream" "repos/$repo/releases/assets/$manifest" </dev/null \
        >"$work/manifest.json" 2>"$work/err" ||
        fail "the update.json of release $name could not be read: $(head -c 300 "$work/err")"
    code=$(python3 -I - "$work/manifest.json" <<'PY'
import json, sys

with open(sys.argv[1], encoding="utf-8") as source:
    code = json.load(source).get("versionCode")
if type(code) is not int or not 0 < code <= 2100000000:
    raise SystemExit(1)
print(code)
PY
) || fail "the update.json of release $name gives no versionCode"
    echo "$code release $name" >>"$work/out"
done <"$work/releases"

git tag -l 'v*' >"$work/tags" || fail "git could not list the tags"
while read -r name; do
    [ -n "$name" ] && [ "$name" != "$tag" ] || continue
    git show "refs/tags/$name:app/build.gradle.kts" </dev/null >"$work/build.gradle.kts" 2>/dev/null ||
        fail "tag $name has no app/build.gradle.kts, so its versionCode cannot be told"
    version=$("$here/source-version.sh" "$work/build.gradle.kts" </dev/null 2>"$work/err") ||
        fail "tag $name: $(cat "$work/err")"
    echo "${version%% *} tag $name" >>"$work/out"
done <"$work/tags"
cat "$work/out"
