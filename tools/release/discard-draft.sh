#!/usr/bin/env bash
# discard-draft.sh <tag> <marker> <state>
#
# After a failed or cancelled run of the publishing workflow: deletes the draft of <tag> this run
# made, the one whose notes hold the line <marker>, unless <state> (publish-draft.sh's
# PUBLISH_STATE) says the run began to publish it. A release that may have been public, even for
# a moment, a published release, and a draft this run did not make are all left as they are,
# and it fails, naming them, so that the run shows the owner what to look at; it fails too when
# this run's draft cannot be deleted, as that draft would stop the next run of <tag>. No tag is
# deleted or moved. GH_REPO names the repository; gh must be signed in (GH_TOKEN).
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
fail() {
    echo "discard-draft: $*" >&2
    exit 1
}

[ $# -eq 3 ] || fail "usage: discard-draft.sh <tag> <marker> <state>"
tag=$1 marker=$2 state_file=$3
[ -n "$marker" ] || fail "the marker is empty"
repo=${GH_REPO:-}
[ -n "$repo" ] || fail "GH_REPO is not set"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

# Which release this run began to publish: none, its id, or, when the file says something else,
# any of them.
began=""
if [ -s "$state_file" ]; then
    began=$(sed -n 's/^publishing \([0-9][0-9]*\)$/\1/p' "$state_file")
    [ -n "$began" ] || began=unknown
fi

"$here/list-releases.sh" >"$work/releases" 2>"$work/err" || fail "$(cat "$work/err")"
found=0 left=0
while read -r id name state _; do
    [ "$name" = "$tag" ] || continue
    found=1
    if [ "$state" != draft ]; then
        echo "discard-draft: the release $id of $tag is published; it is left as it is: look at it" >&2
        left=1
        continue
    fi
    if ! gh api "repos/$repo/releases/$id" </dev/null >"$work/release.json" 2>"$work/err"; then
        echo "discard-draft: the draft $id of $tag could not be read, so it is left: $(head -c 300 "$work/err")" >&2
        left=1
        continue
    fi
    if ! python3 -I - "$work/release.json" "$marker" <<'PY'; then
import json, sys

with open(sys.argv[1], encoding="utf-8") as source:
    release = json.load(source)
mine = release.get("draft") is True and sys.argv[2] in (release.get("body") or "").splitlines()
raise SystemExit(0 if mine else 1)
PY
        echo "discard-draft: the draft $id of $tag was not made by this run; it is left as it is: look at it" >&2
        left=1
        continue
    fi
    if [ "$began" = "$id" ] || [ "$began" = unknown ]; then
        echo "discard-draft: this run began to publish the release $id of $tag, so it may have been public; it is left as a draft: look at it, and delete it by hand if it is wrong" >&2
        left=1
        continue
    fi
    gh api -X DELETE "repos/$repo/releases/$id" </dev/null >/dev/null 2>"$work/err" ||
        fail "this run's draft $id of $tag could not be deleted, and stops the next run of $tag: delete it by hand. $(head -c 300 "$work/err")"
    echo "discard-draft: deleted this run's draft $id of $tag; the tag stays"
done <"$work/releases"
[ "$found" -eq 1 ] || echo "discard-draft: there is no release of $tag to delete"
[ "$left" -eq 0 ] || fail "a release of $tag is left for the owner to look at (above)"
