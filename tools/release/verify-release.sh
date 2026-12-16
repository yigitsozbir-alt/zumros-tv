#!/usr/bin/env bash
# verify-release.sh <tag> <apk> <badging> <signature report> <manifest> <manifest signature> <certificate> <published>
#
# The last check before a release is made, on the files the runner built and wrote:
#   <badging>             aapt2 dump badging <apk>
#   <signature report>    apksigner verify --verbose --print-certs --print-certs-pem <apk>
#   <manifest>            the update.json to be published beside the APK
#   <manifest signature>  the update.json.sig to be published beside it (sign-manifest.sh)
#   <certificate>         the release key's certificate fingerprint (release-certificate.sha256)
#   <published>           what published-versions.sh printed
# Refuses unless the manifest is, byte for byte, the one update-manifest.sh writes for this
# APK, the package is tv.zumros.app, its one signing certificate is the release key's, the
# manifest is signed by that certificate's key as the app checks it, and its versionCode is
# higher than every version published before.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
fail() {
    echo "verify-release: $*" >&2
    exit 1
}

[ $# -eq 8 ] || fail "usage: verify-release.sh <tag> <apk> <badging> <signature report> <manifest> <manifest signature> <certificate> <published>"
tag=$1 apk=$2 badging=$3 report=$4 manifest=$5 signature=$6 certificate=$7 published=$8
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

# The manifest's signature, checked with the key of the certificate the APK holds, as the app
# checks it with the installed app's: the certificate itself must be the pinned one.
awk -v dir="$work" '
    /^-----BEGIN CERTIFICATE-----$/ { n++; inside = 1 }
    inside { print > (dir "/certificate-" n ".pem") }
    /^-----END CERTIFICATE-----$/ { inside = 0 }
' "$report"
held=$(find "$work" -maxdepth 1 -name 'certificate-*.pem' | sort)
[ -n "$held" ] || fail "the signature report does not hold the APK's certificate (apksigner verify --print-certs-pem)"
while read -r pem; do
    held_print=$(openssl x509 -in "$pem" -outform DER 2>/dev/null | sha256sum | cut -d' ' -f1)
    [ "$held_print" = "$pin" ] || fail "the certificate in the signature report is $held_print, not the release key's $pin"
done <<<"$held"
openssl x509 -in "$(head -n1 <<<"$held")" -pubkey -noout >"$work/key.pem" 2>/dev/null ||
    fail "the public key could not be read from the APK's certificate"
[ -f "$signature" ] && [ -r "$signature" ] || fail "no signature at $signature"
one_line_of_base64() {
    [ "$(wc -l <"$1")" -eq 1 ] && [ "$(tail -c1 "$1" | od -An -tx1 | tr -d ' ')" = 0a ] &&
        grep -qxE '[A-Za-z0-9+/]+={0,2}' "$1"
}
one_line_of_base64 "$signature" || fail "$signature is not one line of base64"
# ManifestSignature.MAX_LENGTH: the app refuses a longer one unread.
[ "$(($(wc -c <"$signature") - 1))" -le 1400 ] || fail "$signature is longer than the app reads (1400 characters)"
base64 -d "$signature" >"$work/signature.bin" 2>/dev/null || fail "$signature is not one line of base64"
{
    printf 'ZUMROS TV update manifest v1\n'
    cat "$manifest"
} >"$work/signed"
openssl dgst -sha256 -verify "$work/key.pem" -signature "$work/signature.bin" "$work/signed" >/dev/null 2>&1 ||
    fail "$manifest is not signed by the APK's key: its signature does not verify"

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
echo "verify-release: $tag is tv.zumros.app versionCode $code, signed only with the release key's certificate $pin; update.json is signed with the release key; $before"
