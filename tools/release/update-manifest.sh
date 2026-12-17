#!/usr/bin/env bash
# update-manifest.sh <tag> <apk> <badging> <signature report>
#
# Prints the update manifest (update.json) the app reads for a signed release APK. The version
# and the signing certificate are taken from what the Android build tools report about that
# very file, so the manifest cannot describe another build:
#   <badging>           output of `aapt2 dump badging <apk>`
#   <signature report>  output of `apksigner verify --verbose --print-certs <apk>`
# Refuses, printing nothing, when the tag is not the APK's version or the signer is not one.
set -euo pipefail

fail() {
    echo "update-manifest: $*" >&2
    exit 1
}

[ $# -eq 4 ] || fail "usage: update-manifest.sh <tag> <apk> <badging> <signature report>"
tag=$1 apk=$2 badging=$3 report=$4

[[ "$tag" =~ ^v[0-9]+\.[0-9]+\.[0-9]+([.-][A-Za-z0-9.-]+)?$ ]] || fail "the tag must look like v1.2.3"
[ -s "$apk" ] || fail "no APK at $apk"
[ -r "$badging" ] || fail "no badging at $badging"
[ -r "$report" ] || fail "no signature report at $report"

package=$(grep -m1 '^package: ' "$badging" || true)
version_code=$(sed -n "s/.* versionCode='\([0-9][0-9]*\)'.*/\1/p" <<<"$package")
version_name=$(sed -n "s/.* versionName='\([^']*\)'.*/\1/p" <<<"$package")
[ -n "$version_code" ] && [ "$version_code" -gt 0 ] || fail "the badging gives no version code"
[ -n "$version_name" ] || fail "the badging gives no version name"
[ "$tag" = "v$version_name" ] || fail "the tag $tag is not the APK's version, v$version_name"

# One line per signature scheme, as "Signer #1 certificate SHA-256 digest:" or, from newer
# build tools, "V2 Signer: certificate SHA-256 digest:". Every scheme must name the same key.
certificates=$(sed -n 's/^.*[Ss]igner.*certificate SHA-256 digest: *//p' "$report" | tr -d ': \r' | tr 'A-F' 'a-f' | sort -u)
[ -n "$certificates" ] || fail "the signature report names no signing certificate"
[ "$(wc -l <<<"$certificates")" -eq 1 ] || fail "the APK has more than one signing certificate"
[[ "$certificates" =~ ^[a-f0-9]{64}$ ]] || fail "the signing certificate's fingerprint is not a SHA-256"

sha256=$(sha256sum "$apk" | cut -d' ' -f1)

printf '{\n  "tag": "%s",\n  "versionCode": %s,\n  "versionName": "%s",\n  "sha256": "%s",\n  "certificateSha256": "%s",\n  "apk": "app-release.apk"\n}\n' \
    "$tag" "$version_code" "$version_name" "$sha256" "$certificates"
