#!/usr/bin/env bash
# discard-draft.sh <tag>
#
# After a failed or cancelled run of the publishing workflow: deletes the drafts of <tag>. Drafts
# of a version tag belong to that workflow, which refuses to start while any release of <tag>
# exists, a draft too. A published release is left as it is, and no tag is deleted or moved.
# GH_REPO names the repository; gh must be signed in (GH_TOKEN).
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
fail() {
    echo "discard-draft: $*" >&2
    exit 1
}

[ $# -eq 1 ] || fail "usage: discard-draft.sh <tag>"
tag=$1
repo=${GH_REPO:-}
[ -n "$repo" ] || fail "GH_REPO is not set"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

"$here/list-releases.sh" >"$work/releases" 2>"$work/err" || fail "$(cat "$work/err")"
found=0
while read -r id name state _; do
    [ "$name" = "$tag" ] || continue
    found=1
    if [ "$state" = draft ]; then
        gh api -X DELETE "repos/$repo/releases/$id" </dev/null >/dev/null 2>"$work/err" ||
            fail "the draft release $id of $tag could not be deleted: $(head -c 300 "$work/err")"
        echo "discard-draft: deleted the draft release $id of $tag; the tag stays"
    else
        echo "discard-draft: the release $id of $tag is published; it is left as it is"
    fi
done <"$work/releases"
[ "$found" -eq 1 ] || echo "discard-draft: there is no release of $tag to delete"
