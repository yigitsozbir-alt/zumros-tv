#!/usr/bin/env bash
# publish-draft.sh <tag> <commit> <apk> <manifest> <signature>
#
# Publishes this run's draft release of <tag> as the latest release, once it is shown to be the
# draft this run made from <commit> (its notes hold the line RUN_MARKER, the commit and the APK's
# SHA-256, and its target is the commit) and to hold exactly the APK, the manifest and the
# manifest's signature checked on the runner, byte for byte. Just before it asks GitHub to
# publish, it reads the versions published meanwhile again (published-versions.sh,
# check-newer.sh) and then the tag (tag-commit.sh), and writes "publishing <id>" to
# PUBLISH_STATE, so that the cleanup of a failed or cancelled run leaves a release that may have
# been public to the owner (discard-draft.sh). Then it reads the release back as the app does,
# from GitHub's public addresses; when another release stays the latest, or the files served are
# not those, it turns the release back into a draft, which the app takes for no release, and
# fails. GH_REPO names the repository; gh must be signed in (GH_TOKEN); it runs in a checkout
# that holds every tag. PUBLISH_RETRY_DELAY: seconds between the reads of the published
# release (5).
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
fail() {
    echo "publish-draft: $*" >&2
    exit 1
}

[ $# -eq 5 ] || fail "usage: publish-draft.sh <tag> <commit> <apk> <manifest> <signature>"
tag=$1 commit=$2 apk=$3 manifest=$4 signature=$5
repo=${GH_REPO:-}
[ -n "$repo" ] || fail "GH_REPO is not set"
marker=${RUN_MARKER:-}
[ -n "$marker" ] || fail "RUN_MARKER is not set: it names the run whose draft this is"
state_file=${PUBLISH_STATE:-}
[ -n "$state_file" ] || fail "PUBLISH_STATE is not set: it says which release this run began to publish"
[[ "$commit" =~ ^[0-9a-f]{40}$ ]] || fail "the commit must be named by its full SHA-1, not $commit"
[ -s "$apk" ] && [ -s "$manifest" ] && [ -s "$signature" ] || fail "the APK, the manifest and its signature must all be there"
delay=${PUBLISH_RETRY_DELAY:-5}
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
apk_sha=$(sha256sum <"$apk" | cut -d' ' -f1)

"$here/list-releases.sh" >"$work/releases" 2>"$work/err" || fail "$(cat "$work/err")"
awk -v tag="$tag" '$2 == tag' "$work/releases" >"$work/mine"
[ "$(wc -l <"$work/mine")" -eq 1 ] || fail "there must be exactly one release for $tag; there are $(wc -l <"$work/mine")"
read -r id _ state _ <"$work/mine"
[ "$state" = draft ] || fail "the release for $tag is published already"

gh api "repos/$repo/releases/$id" </dev/null >"$work/release.json" 2>"$work/err" ||
    fail "the draft of $tag could not be read: $(head -c 300 "$work/err")"
python3 -I - "$work/release.json" "$tag" "$commit" "$apk_sha" "$marker" >"$work/assets" 2>"$work/why" <<'PY' || fail "$(cat "$work/why")"
import json, sys

path, tag, commit, apk_sha, marker = sys.argv[1:]
with open(path, encoding="utf-8") as source:
    release = json.load(source)


def refuse(why):
    sys.stderr.write(why + "\n")
    raise SystemExit(1)


if release.get("draft") is not True or release.get("tag_name") != tag:
    refuse(f"release {release.get('id')} is not a draft of {tag}")
lines = (release.get("body") or "").splitlines()
if marker not in lines:
    refuse(f'the draft of {tag} was not made by this run: its notes do not hold "{marker}"')
if f"Commit: {commit}" not in lines or f"APK SHA-256: {apk_sha}" not in lines:
    refuse(f"the draft of {tag} does not name this commit and this APK in its notes")
if release.get("target_commitish") != commit:
    refuse(f"the draft of {tag} has the target {release.get('target_commitish')}, not the commit built, {commit}")
assets = release.get("assets") or []
if (sorted(asset.get("name") for asset in assets) != ["app-release.apk", "update.json", "update.json.sig"]
        or any(asset.get("state") != "uploaded" for asset in assets)):
    refuse(f"the draft of {tag} must hold app-release.apk, update.json and update.json.sig, all uploaded, and nothing else")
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

# Once more, as late as can be: every version published since the run began, then the tag.
code=$(python3 -I - "$manifest" <<'PY'
import json, sys

with open(sys.argv[1], encoding="utf-8") as source:
    code = json.load(source).get("versionCode")
if type(code) is not int or not 0 < code <= 2100000000:
    raise SystemExit(1)
print(code)
PY
) || fail "the manifest gives no versionCode"
"$here/published-versions.sh" "$tag" "$id" >"$work/published" 2>"$work/err" || fail "$(cat "$work/err")"
newer=$("$here/check-newer.sh" "$code" "$work/published" 2>"$work/err") || fail "$(cat "$work/err")"
"$here/tag-commit.sh" "$tag" "$commit" >/dev/null 2>"$work/err" || fail "$(cat "$work/err")"
echo "publishing $id" >"$state_file" || fail "could not write $state_file"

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
echo "publish-draft: versionCode $code is $newer; $tag still points at $commit"
echo "publish-draft: $tag is the latest release, and github.com serves the checked files"
