#!/usr/bin/env bash
# source-version.sh <build.gradle.kts> [tag]
#
# Prints "<versionCode> <versionName>" as the app's build file sets them, each exactly once.
# With a tag, refuses unless it looks like v1.2.3 and is exactly v<versionName>: the publishing
# workflow checks a release's tag against its own source before it builds anything.
set -euo pipefail

fail() {
    echo "source-version: $*" >&2
    exit 1
}

[ $# -eq 1 ] || [ $# -eq 2 ] || fail "usage: source-version.sh <build.gradle.kts> [tag]"
gradle=$1
[ -f "$gradle" ] && [ -r "$gradle" ] || fail "no build file at $gradle"

codes=$(sed -nE 's/^[[:space:]]*versionCode[[:space:]]*=[[:space:]]*([0-9]+)[[:space:]]*$/\1/p' "$gradle")
names=$(sed -nE 's/^[[:space:]]*versionName[[:space:]]*=[[:space:]]*"([^"]+)"[[:space:]]*$/\1/p' "$gradle")
[ "$(grep -c . <<<"$codes")" -eq 1 ] || fail "$gradle must set versionCode exactly once"
[ "$(grep -c . <<<"$names")" -eq 1 ] || fail "$gradle must set versionName exactly once"
# Android's own bounds for versionCode.
if ! [[ "$codes" =~ ^[0-9]{1,10}$ ]] || ((10#$codes < 1 || 10#$codes > 2100000000)); then
    fail "versionCode $codes is not between 1 and 2100000000"
fi

if [ $# -eq 2 ]; then
    tag=$2
    [[ "$tag" =~ ^v[0-9]+\.[0-9]+\.[0-9]+([.-][A-Za-z0-9.-]+)?$ ]] || fail "the tag must look like v1.2.3"
    [ "$tag" = "v$names" ] || fail "the tag $tag is not the source's version, v$names"
fi
echo "$((10#$codes)) $names"
