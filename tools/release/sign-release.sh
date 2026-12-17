#!/usr/bin/env bash
# sign-release.sh <unsigned apk> <tag> <out dir>
#
# The publishing workflow's signing step, the only step that holds the release key: signs the
# APK built without it (APK Signature Scheme v2 alone, as the app was signed before), reads the
# signed APK with the Android build tools, writes its update.json and signs that too
# (sign-manifest.sh), and checks that none of the files it wrote holds the key (check-no-key.sh).
# Only then does it move them into <out dir>, which must be empty: app-release.apk, update.json,
# update.json.sig, signature-report.txt (apksigner verify --print-certs --print-certs-pem) and
# badging.txt (aapt2 dump badging). On any failure it hands nothing on.
#
# The key comes from the environment: KEYSTORE_BASE64, a keystore holding the one release key,
# and STORE_PASSWORD, which opens the keystore and the key alike (as with every PKCS12 keystore
# keytool makes). It is written for this run alone into a directory only the runner's user can
# read, and removed whatever happens; the password reaches each tool through the environment,
# never on a command line. APKSIGNER and AAPT2 name the build tools.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
fail() {
    echo "sign-release: $*" >&2
    exit 1
}

[ $# -eq 3 ] || fail "usage: sign-release.sh <unsigned apk> <tag> <out dir>"
unsigned=$1 tag=$2 out=$3
[ -n "${KEYSTORE_BASE64:-}" ] || fail "KEYSTORE_BASE64 is not set"
[ -n "${STORE_PASSWORD:-}" ] || fail "STORE_PASSWORD is not set"
apksigner=${APKSIGNER:-} aapt2=${AAPT2:-}
[ -n "$apksigner" ] && [ -x "$apksigner" ] && [ -n "$aapt2" ] && [ -x "$aapt2" ] ||
    fail "APKSIGNER and AAPT2 must name the Android build tools"
[ -s "$unsigned" ] || fail "no APK at $unsigned"
[ ! -e "$out" ] || [ -z "$(ls -A "$out")" ] || fail "$out holds files already"

work=$(umask 077 && mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -m 700 "$work/key" "$work/release"
log=$work/tool.log

# A signature already on it would be someone else's.
if "$apksigner" verify "$unsigned" >"$log" 2>&1; then
    fail "$unsigned is signed already"
fi

(umask 077 && printf '%s' "$KEYSTORE_BASE64" | base64 -d >"$work/key/release.keystore" 2>/dev/null) ||
    fail "KEYSTORE_BASE64 is not base64"

# The keystore holds one key, so apksigner needs no alias.
"$apksigner" sign --ks "$work/key/release.keystore" --ks-pass env:STORE_PASSWORD --key-pass env:STORE_PASSWORD \
    --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled false --v4-signing-enabled false \
    --out "$work/release/app-release.apk" "$unsigned" >"$log" 2>&1 ||
    fail "apksigner could not sign with the release key: $(grep -v '^Picked up' "$log" | head -n 2 | head -c 300)"
"$apksigner" verify --verbose --print-certs --print-certs-pem "$work/release/app-release.apk" \
    >"$work/release/signature-report.txt" 2>"$log" ||
    fail "the signed APK does not verify: $(grep -v '^Picked up' "$log" | head -n 2 | head -c 300)"
"$aapt2" dump badging "$work/release/app-release.apk" >"$work/release/badging.txt" 2>"$log" ||
    fail "aapt2 could not read the signed APK"
"$here/update-manifest.sh" "$tag" "$work/release/app-release.apk" "$work/release/badging.txt" \
    "$work/release/signature-report.txt" >"$work/release/update.json"
"$here/sign-manifest.sh" "$work/key/release.keystore" "$work/release/update.json" "$work/release/update.json.sig"
rm -f "$work/key/release.keystore"

"$here/check-no-key.sh" "$work/release/app-release.apk" "$work/release/update.json" "$work/release/update.json.sig" \
    "$work/release/signature-report.txt" "$work/release/badging.txt"

mkdir -p "$out"
mv "$work/release/app-release.apk" "$work/release/update.json" "$work/release/update.json.sig" \
    "$work/release/signature-report.txt" "$work/release/badging.txt" "$out/"
echo "sign-release: $tag signed: APK SHA-256 $(sha256sum <"$out/app-release.apk" | cut -d' ' -f1), $(grep -m1 'certificate SHA-256 digest' "$out/signature-report.txt" | sed 's/.*: *//')"
