#!/usr/bin/env bash
# check-newer.sh <versionCode> <published>
#
# Whether <versionCode> is higher than every version in <published>, as published-versions.sh
# prints them (<versionCode> release|tag <tag>, one a line). Says so, naming the highest, or
# refuses, naming a version that is not lower. Run when the release is checked and again just
# before it is published, so that a version published meanwhile stops the run.
set -euo pipefail

fail() {
    echo "check-newer: $*" >&2
    exit 1
}

[ $# -eq 2 ] || fail "usage: check-newer.sh <versionCode> <published>"
code=$1 published=$2
[[ "$code" =~ ^[1-9][0-9]{0,9}$ ]] || fail "the versionCode is not a number: $code"
[ -f "$published" ] && [ -r "$published" ] || fail "no list of published versions at $published"

count=0 highest=0
while read -r earlier kind name extra; do
    [ -n "$earlier$kind$name$extra" ] || continue
    if ! [[ "$earlier" =~ ^[0-9]{1,10}$ ]] || [ -z "$name" ] || [ -n "$extra" ]; then
        fail "unreadable line in $published: $earlier $kind $name $extra"
    fi
    case $kind in
    release | tag) ;;
    *) fail "unreadable line in $published: $earlier $kind $name" ;;
    esac
    if ((10#$earlier >= 10#$code)); then
        fail "versionCode $code is not higher than $((10#$earlier)), published before as $kind $name"
    fi
    if ((10#$earlier > highest)); then highest=$((10#$earlier)); fi
    count=$((count + 1))
done <"$published"

if [ "$count" -eq 0 ]; then
    echo "no version was published before"
else
    echo "higher than all $count versions published before (the highest is $highest)"
fi
