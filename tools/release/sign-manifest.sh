#!/usr/bin/env bash
# sign-manifest.sh <keystore> <manifest> <signature>
#
# Signs the update manifest with the release key, as the app checks it (ManifestSignature):
# SHA-256 with the key's own algorithm (RSA or ECDSA) over the line "ZUMROS TV update manifest v1"
# followed by the manifest's bytes, written to <signature> as one line of base64.
#   <keystore>  the release keystore (PKCS12), read with the password in STORE_PASSWORD
# The password never appears on a command line, and the private key goes from one openssl to the
# other through a pipe: it is never written to a file. Refuses, writing nothing, on any failure.
set -euo pipefail

fail() {
    echo "sign-manifest: $*" >&2
    exit 1
}

[ $# -eq 3 ] || fail "usage: sign-manifest.sh <keystore> <manifest> <signature>"
keystore=$1 manifest=$2 signature=$3
[ -n "${STORE_PASSWORD:-}" ] || fail "STORE_PASSWORD is not set"
[ -s "$keystore" ] || fail "no keystore at $keystore"
[ -s "$manifest" ] || fail "no manifest at $manifest"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

{
    printf 'ZUMROS TV update manifest v1\n'
    cat "$manifest"
} >"$work/signed"
# openssl's messages name a file or a reason, never the key or the password.
openssl pkcs12 -in "$keystore" -nocerts -noenc -passin env:STORE_PASSWORD 2>"$work/err" |
    openssl dgst -sha256 -sign /dev/stdin -out "$work/raw" "$work/signed" 2>>"$work/err" ||
    fail "openssl could not read the key from the keystore, or sign with it: $(head -c 300 "$work/err")"
[ -s "$work/raw" ] || fail "openssl wrote no signature"
{
    base64 -w0 "$work/raw"
    echo
} >"$work/signature"
mv "$work/signature" "$signature"
