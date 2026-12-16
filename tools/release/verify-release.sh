#!/usr/bin/env bash
# verify-release.sh <tag> <apk> <badging> <signature report> <manifest> <certificate> <published>
#
# The last check before a release is made, on the files the runner built and wrote:
#   <badging>           aapt2 dump badging <apk>
#   <signature report>  apksigner verify --verbose --print-certs <apk>
#   <manifest>          the update.json to be published beside the APK
#   <certificate>       the release key's certificate fingerprint (release-certificate.sha256)
#   <published>         what published-versions.sh printed
# Refuses unless the manifest is, byte for byte, the one update-manifest.sh writes for this
# APK, the package is tv.zumros.app, its one signing certificate is the release key's, and its
# versionCode is higher than every version published before.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
fail() {
    echo "verify-release: $*" >&2
    exit 1
}

[ $# -eq 7 ] || fail "usage: verify-release.sh <tag> <apk> <badging> <signature report> <manifest> <certificate> <published>"
tag=$1 apk=$2 badging=$3 report=$4 manifest=$5 certificate=$6 published=$7
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

# The version, checksum, certificate and tag, read again from the APK's own reports.
"$here/update-manifest.sh" "$tag" "$apk" "$badging" "$report" >"$work/expected.json" 2>"$work/err" ||
    fail "$(cat "$work/err")"
[ -r "$manifest" ] || fail "no manifest at $manifest"
cmp -s "$work/expected.json" "$manifest" || fail "$manifest is not the manifest this APK gives"

package=$(sed -n "s/^package: name='\([^']*\)'.*/\1/p" "$badging" | head -n1)
[ "$package" = tv.zumros.app ] || fail "the APK is the package '$package', not tv.zumros.app"

[ -f "$certificate" ] && [ -r "$certificate" ] || fail "no certificate file at $certificate"
pins=$(grep -vE '^[[:space:]]*(#|$)' "$certificate" || true)
[ "$(grep -c . <<<"$pins")" -eq 1 ] || fail "$certificate must hold exactly one fingerprint"
pin=$(tr -d '[:space:]' <<<"$pins")
[[ "$pin" =~ ^[0-9a-f]{64}$ ]] || fail "$certificate does not hold a SHA-256 fingerprint"

code=$(sed -n 's/^  "versionCode": \([0-9][0-9]*\),$/\1/p' "$work/expected.json")
signer=$(sed -n 's/^  "certificateSha256": "\([0-9a-f]*\)",$/\1/p' "$work/expected.json")
[ -n "$code" ] && [ -n "$signer" ] || fail "the manifest's versionCode and certificate could not be read"
[ "$signer" = "$pin" ] || fail "the APK is signed with the certificate $signer, not the release key's $pin"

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
    if ((10#$earlier >= code)); then
        fail "versionCode $code is not higher than $((10#$earlier)), published before as $kind $name"
    fi
    if ((10#$earlier > highest)); then highest=$((10#$earlier)); fi
    count=$((count + 1))
done <"$published"

if [ "$count" -eq 0 ]; then
    before="no version was published before"
else
    before="higher than all $count versions published before (the highest is $highest)"
fi
echo "verify-release: $tag is tv.zumros.app versionCode $code, signed only with the release key's certificate $pin; $before"
