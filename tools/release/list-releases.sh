#!/usr/bin/env bash
# list-releases.sh
#
# Every release of the repository GH_REPO, drafts included, one line each:
#   <id> <tag> <draft|published> <id of its update.json asset, or ->
# Reads GitHub's pages of 100 until one is short. gh must be signed in (GH_TOKEN) with push
# access, or drafts are not listed. Fails, printing nothing, when a page cannot be read.
set -euo pipefail

fail() {
    echo "list-releases: $*" >&2
    exit 1
}

repo=${GH_REPO:-}
[ -n "$repo" ] || fail "GH_REPO is not set"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

: >"$work/all"
page=1
while :; do
    gh api "repos/$repo/releases?per_page=100&page=$page" </dev/null >"$work/page.json" 2>"$work/err" ||
        fail "GitHub did not list the releases (page $page): $(head -c 300 "$work/err")"
    python3 -I - "$work/page.json" >"$work/lines" <<'PY' || fail "GitHub's list of releases (page $page) could not be read"
import json, sys

with open(sys.argv[1], encoding="utf-8") as source:
    releases = json.load(source)
if not isinstance(releases, list):
    raise SystemExit(1)
for release in releases:
    tag = release["tag_name"]
    if not tag or any(c.isspace() for c in tag):
        raise SystemExit(1)
    manifests = [asset["id"] for asset in release.get("assets") or [] if asset.get("name") == "update.json"]
    print(release["id"], tag, "draft" if release.get("draft") else "published",
          manifests[0] if len(manifests) == 1 else "-")
PY
    cat "$work/lines" >>"$work/all"
    [ "$(wc -l <"$work/lines")" -ge 100 ] || break
    page=$((page + 1))
    [ "$page" -le 100 ] || fail "more than 10000 releases"
done
cat "$work/all"
