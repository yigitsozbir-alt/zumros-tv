#!/usr/bin/env bash
# shellcheck disable=SC2016,SC2034  # each check is a string run by eval, which reads these variables
# Tests tools/release/update-manifest.sh with stand-in files. What it prints for them is the
# fixture the app's own test reads (UpdateFeedTest), so the workflow that writes the manifest
# and the app that reads it cannot drift apart unnoticed.
set -uo pipefail

here=$(cd "$(dirname "$0")" && pwd)
script="$here/update-manifest.sh"
fixture="$here/../../app/src/test/resources/update/update.json"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
failures=0
# The certificate of the test key that signed the fixture (test-release.crt beside it), since thrown away.
fingerprint=4ffe158f0f2e6d23dc9c2325bb51f3885c35b0128991fbea9b31ac241f85957c
other=00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff

check() {
    if eval "$2"; then echo "ok   $1"; else echo "FAIL $1"; failures=$((failures + 1)); fi
}

run() {  # run <tag> <apk> <badging> <report>: the script's exit status; output in $work/out and $work/err
    "$script" "$@" >"$work/out" 2>"$work/err"
}

refused() {  # the last run failed, said why, and printed no manifest
    [ "$1" -ne 0 ] && [ ! -s "$work/out" ] && [ -s "$work/err" ]
}

printf 'zumros update fixture\n' >"$work/app.apk"
badging() {  # badging <code> <name>: a file as aapt2 writes it
    printf "package: name='tv.zumros.app' versionCode='%s' versionName='%s' platformBuildVersionName='17' compileSdkVersion='37'\nminSdkVersion:'28'\napplication-label:'ZUMROS TV'\n" "$1" "$2" >"$work/badging"
}
badging 2 0.2.0

# As build tools 37 print it for the release APK (V2 only), and as they print it for two schemes.
printf 'Verifies\nVerified using v2 scheme (APK Signature Scheme v2): true\nNumber of signers: 1\nV2 Signer: certificate DN: CN=ZUMROS TV\nV2 Signer: certificate SHA-256 digest: %s\nV2 Signer: certificate SHA-1 digest: ea0e\nV2 Signer: public key SHA-256 digest: %s\n' "$fingerprint" "$other" >"$work/new"
printf 'Verifies\nNumber of signers: 1\nV2 Signer: certificate SHA-256 digest: %s\nV3 Signer: certificate SHA-256 digest: %s\n' "$fingerprint" "$fingerprint" >"$work/two-schemes"
# As older build tools print it.
printf 'Verifies\nNumber of signers: 1\nSigner #1 certificate DN: CN=ZUMROS TV\nSigner #1 certificate SHA-256 digest: %s\nSigner #1 public key SHA-256 digest: %s\n' "$fingerprint" "$other" >"$work/old"
printf 'Signer #1 certificate SHA-256 digest: 4F:FE:15:8F:0F:2E:6D:23:DC:9C:23:25:BB:51:F3:88:5C:35:B0:12:89:91:FB:EA:9B:31:AC:24:1F:85:95:7C\r\n' >"$work/colons"
printf 'Verifies\nV2 Signer: certificate SHA-256 digest: %s\nV3 Signer: certificate SHA-256 digest: %s\n' "$fingerprint" "$other" >"$work/two-keys"
printf 'Signer #1 certificate SHA-256 digest: %s\nSigner #2 certificate SHA-256 digest: %s\n' "$fingerprint" "$other" >"$work/two-signers"
printf 'DOES NOT VERIFY\nV2 Signer: public key SHA-256 digest: %s\n' "$other" >"$work/none"
printf 'V2 Signer: certificate SHA-256 digest: abcdef\n' >"$work/short"

run v0.2.0 "$work/app.apk" "$work/badging" "$work/new"
check "writes the manifest the app's test reads (new build tools)" '[ $? -eq 0 ] && cmp -s "$work/out" "$fixture"'
run v0.2.0 "$work/app.apk" "$work/badging" "$work/old"
check "writes the same manifest from older build tools' report" '[ $? -eq 0 ] && cmp -s "$work/out" "$fixture"'
run v0.2.0 "$work/app.apk" "$work/badging" "$work/two-schemes"
check "one key under two signature schemes is one signer" '[ $? -eq 0 ] && cmp -s "$work/out" "$fixture"'
run v0.2.0 "$work/app.apk" "$work/badging" "$work/colons"
check "a fingerprint in capitals with colons is written plain" '[ $? -eq 0 ] && cmp -s "$work/out" "$fixture"'
check "the manifest's hash is the file's" 'grep -q "\"sha256\": \"$(sha256sum "$work/app.apk" | cut -d" " -f1)\"" "$work/out"'

run v0.2.0 "$work/app.apk" "$work/badging" "$work/two-keys"
check "refuses two keys under two schemes" 'refused $?'
run v0.2.0 "$work/app.apk" "$work/badging" "$work/two-signers"
check "refuses two signers" 'refused $?'
run v0.2.0 "$work/app.apk" "$work/badging" "$work/none"
check "refuses a report without a signing certificate" 'refused $?'
run v0.2.0 "$work/app.apk" "$work/badging" "$work/short"
check "refuses a fingerprint that is not a SHA-256" 'refused $?'

run v0.2.1 "$work/app.apk" "$work/badging" "$work/new"
check "refuses a tag that is not the APK's version" 'refused $?'
for tag in 0.2.0 latest v0.2 'v0.2.0 x' 'v0.2.0";"'; do
    run "$tag" "$work/app.apk" "$work/badging" "$work/new"
    check "refuses the tag '$tag'" 'refused $?'
done

badging 2 0.2.0-m2
run v0.2.0-m2 "$work/app.apk" "$work/badging" "$work/new"
check "accepts a version name with a suffix" '[ $? -eq 0 ] && grep -q "\"tag\": \"v0.2.0-m2\"" "$work/out" && grep -q "\"versionName\": \"0.2.0-m2\"" "$work/out"'

badging 0 0.2.0
run v0.2.0 "$work/app.apk" "$work/badging" "$work/new"
check "refuses version code 0" 'refused $?'
printf "application-label:'ZUMROS TV'\n" >"$work/badging"
run v0.2.0 "$work/app.apk" "$work/badging" "$work/new"
check "refuses badging without a package line" 'refused $?'
badging 2 0.2.0

run v0.2.0 "$work/absent.apk" "$work/badging" "$work/new"
check "refuses a missing APK" 'refused $?'
: >"$work/empty.apk"
run v0.2.0 "$work/empty.apk" "$work/badging" "$work/new"
check "refuses an empty APK" 'refused $?'
run v0.2.0 "$work/app.apk" "$work/absent" "$work/new"
check "refuses missing badging" 'refused $?'
run v0.2.0 "$work/app.apk" "$work/badging" "$work/absent"
check "refuses a missing signature report" 'refused $?'
run v0.2.0 "$work/app.apk" "$work/badging"
check "refuses too few arguments" 'refused $?'

if [ "$failures" -ne 0 ]; then
    echo "$failures failed"
    exit 1
fi
echo "all passed"
