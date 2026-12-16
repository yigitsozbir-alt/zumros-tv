#!/usr/bin/env bash
# publish-draft.sh <tag> <apk> <manifest> <signature>
#
# Publishes the draft release of <tag> as the latest release, once it is shown to hold exactly
# the APK, the manifest and the manifest's signature checked on the runner, byte for byte. Then reads the release back as
# the app does, from GitHub's public addresses; when another release stays the latest, or the
# files served are not those, it turns the release back into a draft, which the app takes for
# no release, and fails. GH_REPO names the repository; gh must be signed in (GH_TOKEN).
# PUBLISH_RETRY_DELAY: seconds between the reads of the published release (5).
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
fail() {
    echo "publish-draft: $*" >&2
    exit 1
}

[ $# -eq 4 ] || fail "usage: publish-draft.sh <tag> <apk> <manifest> <signature>"
tag=$1 apk=$2 manifest=$3 signature=$4
repo=${GH_REPO:-}
[ -n "$repo" ] || fail "GH_REPO is not set"
[ -s "$apk" ] && [ -s "$manifest" ] && [ -s "$signature" ] || fail "the APK, the manifest and its signature must all be there"
delay=${PUBLISH_RETRY_DELAY:-5}
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

"$here/list-releases.sh" >"$work/releases" 2>"$work/err" || fail "$(cat "$work/err")"
awk -v tag="$tag" '$2 == tag' "$work/releases" >"$work/mine"
[ "$(wc -l <"$work/mine")" -eq 1 ] || fail "there must be exactly one release for $tag; there are $(wc -l <"$work/mine")"
read -r id _ state _ <"$work/mine"
[ "$state" = draft ] || fail "the release for $tag is published already"

gh api "repos/$repo/releases/$id" </dev/null >"$work/release.json" 2>"$work/err" ||
    fail "the draft of $tag could not be read: $(head -c 300 "$work/err")"
python3 -I - "$work/release.json" "$tag" >"$work/assets" <<'PY' || fail "the draft of $tag must hold app-release.apk, update.json and update.json.sig, all uploaded, and nothing else"
import json, sys

with open(sys.argv[1], encoding="utf-8") as source:
    release = json.load(source)
assets = release.get("assets") or []
if (release.get("draft") is not True or release.get("tag_name") != sys.argv[2]
        or sorted(asset.get("name") for asset in assets) != ["app-release.apk", "update.json", "update.json.sig"]
        or any(asset.get("state") != "uploaded" for asset in assets)):
    raise SystemExit(1)
for asset in assets:
    print(asset["id"], asset["name"])
PY

while read -r asset name; do
    case $name in
    update.json) checked=$manifest ;;
    update.json.sig) checked=$signature ;;
    *) checked=$apk ;;
    esac
    gh api -H "Accept: application/octet-stream" "repos/$repo/releases/assets/$asset" </dev/null \
        >"$work/draft-$name" 2>"$work/err" || fail "the draft's $name could not be read back: $(head -c 300 "$work/err")"
    cmp -s "$work/draft-$name" "$checked" || fail "the draft's $name is not the file checked on the runner"
    echo "publish-draft: the draft's $name is the checked file, SHA-256 $(sha256sum <"$checked" | cut -d' ' -f1)" >>"$work/said"
done <"$work/assets"

withdraw() { # withdraw <what went wrong>
    if gh api -X PATCH "repos/$repo/releases/$id" -F draft=true </dev/null >/dev/null 2>&1; then
        fail "$1; the release is a draft again, which the app takes for no release"
    fi
    fail "$1, and it could not be made a draft again: make release $id of $tag a draft, or delete it, by hand"
}

latest_id() { gh api "repos/$repo/releases/latest" </dev/null 2>/dev/null | python3 -I -c 'import json, sys; print(json.load(sys.stdin)["id"])'; }

served() { # served <name> <checked file>: github.com serves that file for <tag>, as the app downloads it
    curl -fsSL --max-time 300 -o "$work/public-$1" "https://github.com/$repo/releases/download/$tag/$1" 2>"$work/err" &&
        cmp -s "$work/public-$1" "$2"
}

eventually() { # eventually <command...>: true within three tries
    local try
    for try in 1 2 3; do
        "$@" && return 0
        [ "$try" -eq 3 ] || sleep "$delay"
    done
    return 1
}

is_latest() { [ "$(latest_id || true)" = "$id" ]; }

gh api -X PATCH "repos/$repo/releases/$id" -F draft=false -f make_latest=true </dev/null >/dev/null 2>"$work/err" ||
    withdraw "GitHub did not publish the draft: $(head -c 300 "$work/err")"
eventually is_latest || withdraw "release $tag did not become the latest release"
eventually served update.json "$manifest" || withdraw "github.com does not serve the checked update.json for $tag"
eventually served update.json.sig "$signature" || withdraw "github.com does not serve the checked update.json.sig for $tag"
eventually served app-release.apk "$apk" || withdraw "github.com does not serve the checked APK for $tag"
cat "$work/said"
echo "publish-draft: $tag is the latest release, and github.com serves the checked files"
