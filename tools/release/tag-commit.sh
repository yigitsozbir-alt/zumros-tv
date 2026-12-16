#!/usr/bin/env bash
# tag-commit.sh <tag> <commit>
#
# Whether the tag <tag> on GitHub points at <commit> now, as GitHub itself reads it: an
# annotated tag through its tag objects to the commit. The publishing workflow runs it as the
# build starts and again just before the release is published, so a tag moved or deleted in
# between stops the run. Refuses, saying where the tag points, when it is not <commit>.
# GH_REPO names the repository; gh must be signed in (GH_TOKEN).
set -euo pipefail

fail() {
    echo "tag-commit: $*" >&2
    exit 1
}

[ $# -eq 2 ] || fail "usage: tag-commit.sh <tag> <commit>"
tag=$1 commit=$2
repo=${GH_REPO:-}
[ -n "$repo" ] || fail "GH_REPO is not set"
[[ "$tag" =~ ^v[0-9]+\.[0-9]+\.[0-9]+([.-][A-Za-z0-9.-]+)?$ ]] || fail "not a version tag: $tag"
[[ "$commit" =~ ^[0-9a-f]{40}$ ]] || fail "the commit must be named by its full SHA-1, not $commit"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

object() { # object <answer> <ref or empty>: "<type> <sha>" of the object a ref or a tag object names
    python3 -I - "$1" "$2" <<'PY'
import json, re, sys

with open(sys.argv[1], encoding="utf-8") as source:
    answer = json.load(source)
if sys.argv[2] and answer.get("ref") != sys.argv[2]:
    raise SystemExit(1)
named = answer.get("object") or {}
kind, sha = named.get("type"), named.get("sha")
if kind not in ("commit", "tag") or not isinstance(sha, str) or not re.fullmatch(r"[0-9a-f]{40}", sha):
    raise SystemExit(1)
print(kind, sha)
PY
}

gh api "repos/$repo/git/ref/tags/$tag" </dev/null >"$work/answer.json" 2>"$work/err" ||
    fail "GitHub does not show the tag $tag: $(head -c 300 "$work/err")"
named=$(object "$work/answer.json" "refs/tags/$tag") || fail "GitHub's answer for the tag $tag names no commit or tag object"
depth=0
while [ "${named%% *}" = tag ]; do
    depth=$((depth + 1))
    [ "$depth" -le 5 ] || fail "the tag $tag does not reach a commit through 5 tag objects"
    gh api "repos/$repo/git/tags/${named#* }" </dev/null >"$work/answer.json" 2>"$work/err" ||
        fail "GitHub does not show the tag object ${named#* } of $tag: $(head -c 300 "$work/err")"
    named=$(object "$work/answer.json" "") || fail "the tag object ${named#* } of $tag names no commit or tag object"
done
[ "${named#* }" = "$commit" ] || fail "the tag $tag points at ${named#* } now, not at $commit: it was moved"
echo "tag-commit: $tag points at $commit"
