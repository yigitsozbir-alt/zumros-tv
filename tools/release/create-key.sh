#!/usr/bin/env bash
# create-key.sh <output dir>: creates the release signing key, for an owner who has no
# computer to run keytool on (docs/release.md §2). Run by .github/workflows/release-key.yml.
#
# Environment: STORE_PASSWORD, the password that protects the key (20 or more characters:
# the key is handed over as an artifact, which anyone can download from a public repository,
# so only the password protects it);
# EXISTING_KEY, the ZUMROS_RELEASE_KEYSTORE_BASE64 secret, which must still be empty: a new
# key cannot update an app signed with the old one.
#
# Writes zumros-release.jks (PKCS12, alias zumros, the key password is the store password)
# and zumros-release.jks.base64.txt, the value for ZUMROS_RELEASE_KEYSTORE_BASE64. The
# certificate's SHA-256 fingerprint is public and goes to the run summary.
set -euo pipefail

out=${1:?usage: create-key.sh <output dir>}

fail() {
    echo "::error title=Release key::$1" >&2
    exit 1
}

[ -z "${EXISTING_KEY:-}" ] ||
    fail "The ZUMROS_RELEASE_KEYSTORE_BASE64 secret already holds a key. A new key could not update the installed app, so none was made."
[ -n "${STORE_PASSWORD:-}" ] || fail "Add the ZUMROS_RELEASE_STORE_PASSWORD secret first."
[ "${#STORE_PASSWORD}" -ge 20 ] || fail "ZUMROS_RELEASE_STORE_PASSWORD needs at least 20 characters: the key file can be downloaded by anyone while the repository is public, so only a long random password protects it."

umask 077
mkdir -p "$out"
jks="$out/zumros-release.jks"
[ ! -e "$jks" ] || fail "$jks already exists."

# The password reaches keytool through the environment, never on a command line.
keytool -genkeypair -noprompt -storetype PKCS12 -keystore "$jks" -alias zumros \
    -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=ZUMROS TV" \
    -storepass:env STORE_PASSWORD >/dev/null 2>&1 || fail "keytool could not create the key."
base64 -w0 "$jks" >"$jks.base64.txt"

fingerprint=$(keytool -list -v -keystore "$jks" -storepass:env STORE_PASSWORD 2>/dev/null |
    sed -n 's/^[[:space:]]*SHA256: //p' | head -1)
[ -n "$fingerprint" ] || fail "keytool could not read the new key."

echo "Release key created. Certificate SHA-256: $fingerprint"
if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
    {
        echo "### Release key created"
        echo "- Download the **zumros-release-key** artifact now: it is kept for one day."
        echo "- Certificate SHA-256 (public): \`$fingerprint\`"
    } >>"$GITHUB_STEP_SUMMARY"
fi
