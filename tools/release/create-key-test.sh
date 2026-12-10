#!/usr/bin/env bash
# shellcheck disable=SC2016,SC2034  # each check is a string run by eval, which reads these variables
# Tests tools/release/create-key.sh with throwaway passwords. Needs keytool (any JDK).
set -uo pipefail

script="$(cd "$(dirname "$0")" && pwd)/create-key.sh"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
failures=0
pass='correct-horse-battery-1'

check() {
    if eval "$2"; then echo "ok   $1"; else echo "FAIL $1"; failures=$((failures + 1)); fi
}

run() {  # run <dir> [VAR=value ...]: the script's exit status; its output goes to $work/out
    local dir=$1
    shift
    env -u STORE_PASSWORD -u EXISTING_KEY -u GITHUB_STEP_SUMMARY "$@" "$script" "$dir" >"$work/out" 2>&1
}

run "$work/none"
check "refuses without a password" '[ $? -ne 0 ] && [ ! -e "$work/none/zumros-release.jks" ] && grep -q ZUMROS_RELEASE_STORE_PASSWORD "$work/out"'

run "$work/short" STORE_PASSWORD=nineteen-chars-pass
check "refuses a password under 20 characters" '[ $? -ne 0 ] && [ ! -e "$work/short/zumros-release.jks" ]'

run "$work/existing" STORE_PASSWORD="$pass" EXISTING_KEY=AAAA
check "refuses once a key secret exists" '[ $? -ne 0 ] && [ ! -e "$work/existing/zumros-release.jks" ] && grep -q ZUMROS_RELEASE_KEYSTORE_BASE64 "$work/out"'

key="$work/key"
run "$key" STORE_PASSWORD="$pass" GITHUB_STEP_SUMMARY="$work/summary"
check "creates the key" '[ $? -eq 0 ] && [ -s "$key/zumros-release.jks" ]'
check "the output never shows the password" '! grep -qF "$pass" "$work/out" "$work/summary"'
check "the summary gives the certificate fingerprint" 'grep -qE "([0-9A-F]{2}:){31}[0-9A-F]{2}" "$work/summary"'
check "files are readable only by their owner" '[ "$(stat -c %a "$key/zumros-release.jks")" = 600 ] && [ "$(stat -c %a "$key/zumros-release.jks.base64.txt")" = 600 ]'
check "the base64 file decodes to the key file" 'base64 -d "$key/zumros-release.jks.base64.txt" | cmp -s - "$key/zumros-release.jks"'
check "the base64 file is one line" '[ "$(wc -l <"$key/zumros-release.jks.base64.txt")" -eq 0 ]'

list=$(STORE_PASSWORD="$pass" keytool -list -v -keystore "$key/zumros-release.jks" -storepass:env STORE_PASSWORD 2>&1)
check "the store is PKCS12" 'grep -q "Keystore type: PKCS12" <<<"$list"'
check "it holds one key, alias zumros" 'grep -q "Alias name: zumros" <<<"$list" && grep -q "Your keystore contains 1 entry" <<<"$list"'
check "the key is 4096-bit RSA" 'grep -q "4096-bit RSA" <<<"$list"'
check "the certificate names no person" 'grep -q "Owner: CN=ZUMROS TV$" <<<"$list"'
check "a wrong password cannot open it" '! STORE_PASSWORD=wrong-password-12 keytool -list -keystore "$key/zumros-release.jks" -storepass:env STORE_PASSWORD >/dev/null 2>&1'

before=$(sha256sum "$key/zumros-release.jks")
run "$key" STORE_PASSWORD="$pass"
check "never overwrites a key it made" '[ $? -ne 0 ] && [ "$(sha256sum "$key/zumros-release.jks")" = "$before" ]'

[ "$failures" -eq 0 ] && echo "All create-key checks passed." || echo "$failures create-key check(s) failed."
exit $((failures > 0))
