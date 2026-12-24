#!/usr/bin/env bash
# shellcheck disable=SC2016  # each check is a string run by eval
# Tests the checks the Publish ZUMROS TV release workflow makes before and while it publishes:
# source-version.sh, sign-manifest.sh, check-no-key.sh, verify-release.sh, sign-release.sh,
# check-newer.sh, tag-commit.sh, published-versions.sh, publish-draft.sh and discard-draft.sh.
# GitHub is a stand-in written below (gh and curl, first on PATH), which keeps its releases in a
# file; apksigner and aapt2 are stand-ins too; git is a throwaway repository; the signing key is
# made for the run by keytool and thrown away with it. Nothing here reaches GitHub or reads the release key,
# and nothing is published, tagged or deleted anywhere but in this run's own temporary directory.
set -uo pipefail

here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
failures=0
export GH_REPO=owner/zumros-tv STUB_GITHUB="$work/github.json" PUBLISH_RETRY_DELAY=0

check() {
    if eval "$2"; then echo "ok   $1"; else echo "FAIL $1"; failures=$((failures + 1)); fi
}

refused() { # the last run failed, said why, and printed nothing
    [ "$1" -ne 0 ] && [ ! -s "$work/out" ] && [ -s "$work/err" ]
}

# --- source-version.sh: the version the tagged source sets -----------------------------------

gradle() { # gradle <lines...>: the app's build file with these lines in defaultConfig
    {
        printf 'android {\n    defaultConfig {\n        applicationId = "tv.zumros.app"\n'
        printf '%s\n' "$@"
        printf '    }\n}\n'
    } >"$work/build.gradle.kts"
}
source_version() { "$here/source-version.sh" "$@" >"$work/out" 2>"$work/err"; }

gradle '        versionCode = 2' '        versionName = "0.2.0"'
source_version "$work/build.gradle.kts"
check "source: reads versionCode and versionName" '[ $? -eq 0 ] && [ "$(cat "$work/out")" = "2 0.2.0" ]'
source_version "$work/build.gradle.kts" v0.2.0
check "source: accepts the tag v<versionName>" '[ $? -eq 0 ] && [ "$(cat "$work/out")" = "2 0.2.0" ]'
source_version "$work/build.gradle.kts" v0.2.1
check "source: refuses a tag that is not v<versionName>" 'refused $?'
for tag in 0.2.0 v0.2 latest 'v0.2.0 x' 'v0.2.0";"'; do
    source_version "$work/build.gradle.kts" "$tag"
    check "source: refuses the tag '$tag'" 'refused $?'
done
gradle '        versionCode = 2' '        versionCode = 3' '        versionName = "0.2.0"'
source_version "$work/build.gradle.kts"
check "source: refuses two versionCodes" 'refused $?'
gradle '        // versionCode = 9' '        versionName = "0.2.0"'
source_version "$work/build.gradle.kts"
check "source: refuses a file whose only versionCode is commented out" 'refused $?'
gradle '        versionCode = 0' '        versionName = "0.2.0"'
source_version "$work/build.gradle.kts"
check "source: refuses versionCode 0" 'refused $?'
gradle '        versionCode = 2100000001' '        versionName = "0.2.0"'
source_version "$work/build.gradle.kts"
check "source: refuses a versionCode above Android's highest" 'refused $?'
gradle '        versionCode = 2' '        versionName = "0.2.0"' '        versionName = "0.2.1"'
source_version "$work/build.gradle.kts"
check "source: refuses two versionNames" 'refused $?'
source_version "$work/absent.kts"
check "source: refuses a missing file" 'refused $?'
source_version
check "source: refuses no arguments" 'refused $?'
source_version "$here/../../app/build.gradle.kts"
check "source: reads the app's own build file" '[ $? -eq 0 ] && grep -qE "^[1-9][0-9]* [0-9]+\.[0-9]+\.[0-9]+" "$work/out"'

# --- sign-manifest.sh: the release key's signature over update.json --------------------------

export THROWAWAY_PASSWORD="thrown-away-$$-$RANDOM"
throwaway_key() { # throwaway_key <name>: a keystore, its certificate and its public key, made for this run
    keytool -genkeypair -keystore "$work/$1.p12" -storetype PKCS12 -alias "$1" -keyalg RSA -keysize 2048 \
        -validity 10000 -dname "CN=ZUMROS TV test (thrown away)" -storepass:env THROWAWAY_PASSWORD >/dev/null 2>&1 &&
        keytool -exportcert -rfc -keystore "$work/$1.p12" -storetype PKCS12 -alias "$1" \
            -storepass:env THROWAWAY_PASSWORD -file "$work/$1.crt" >/dev/null 2>&1 &&
        openssl x509 -in "$work/$1.crt" -pubkey -noout >"$work/$1.pub"
}
if ! throwaway_key throwaway; then
    echo "FAIL keytool and openssl could not make the throwaway key"
    exit 1
fi
sign_manifest() { # sign_manifest <password> <keystore> <manifest> <signature>
    STORE_PASSWORD=$1 "$here/sign-manifest.sh" "$2" "$3" "$4" >"$work/out" 2>"$work/err"
}
signed_by() { # signed_by <public key> <manifest> <signature>: openssl's own check, as the app makes it
    { printf 'ZUMROS TV update manifest v1\n'; cat "$2"; } >"$work/signed-data"
    base64 -d "$3" >"$work/signature.bin" 2>/dev/null &&
        openssl dgst -sha256 -verify "$1" -signature "$work/signature.bin" "$work/signed-data" >/dev/null 2>&1
}
printf '{\n  "tag": "v0.2.0",\n  "versionCode": 2\n}\n' >"$work/sign-me.json"

sign_manifest "$THROWAWAY_PASSWORD" "$work/throwaway.p12" "$work/sign-me.json" "$work/sign-me.json.sig"
check "sign: signs the manifest so that the key's certificate verifies it" \
    '[ $? -eq 0 ] && signed_by "$work/throwaway.pub" "$work/sign-me.json" "$work/sign-me.json.sig"'
check "sign: writes the signature as one line of base64" \
    '[ "$(wc -l <"$work/sign-me.json.sig")" -eq 1 ] && grep -qxE "[A-Za-z0-9+/]+={0,2}" "$work/sign-me.json.sig"'
sed 's/"versionCode": 2/"versionCode": 3/' "$work/sign-me.json" >"$work/changed.json"
check "sign: the signature stands for that manifest only" \
    '! signed_by "$work/throwaway.pub" "$work/changed.json" "$work/sign-me.json.sig"'
check "sign: the signature stands for an update manifest only, not for the bare file" \
    'base64 -d "$work/sign-me.json.sig" >"$work/raw.bin" && ! openssl dgst -sha256 -verify "$work/throwaway.pub" -signature "$work/raw.bin" "$work/sign-me.json" >/dev/null 2>&1'

mkdir -p "$work/spy" "$work/sign-tmp"
cat >"$work/spy/openssl" <<SPY
#!/usr/bin/env bash
printf '%s\n' "\$*" >>"$work/spy/argv"
exec $(command -v openssl) "\$@"
SPY
chmod +x "$work/spy/openssl"
PATH="$work/spy:$PATH" TMPDIR="$work/sign-tmp" sign_manifest "$THROWAWAY_PASSWORD" "$work/throwaway.p12" "$work/sign-me.json" "$work/spied.sig"
check "sign: the password reaches openssl through the environment, never on a command line" \
    '[ $? -eq 0 ] && grep -q "env:STORE_PASSWORD" "$work/spy/argv" && ! grep -qF "$THROWAWAY_PASSWORD" "$work/spy/argv"'
check "sign: leaves no file behind but the signature" '[ -z "$(ls -A "$work/sign-tmp")" ]'

sign_manifest wrong-password "$work/throwaway.p12" "$work/sign-me.json" "$work/refused.sig"
check "sign: refuses a wrong password, and writes no signature" '[ $? -ne 0 ] && [ ! -e "$work/refused.sig" ] && [ -s "$work/err" ]'
env -u STORE_PASSWORD "$here/sign-manifest.sh" "$work/throwaway.p12" "$work/sign-me.json" "$work/refused.sig" >"$work/out" 2>"$work/err"
check "sign: refuses without STORE_PASSWORD" '[ $? -ne 0 ] && [ ! -e "$work/refused.sig" ] && grep -q STORE_PASSWORD "$work/err"'
sign_manifest "$THROWAWAY_PASSWORD" "$work/absent.p12" "$work/sign-me.json" "$work/refused.sig"
check "sign: refuses a missing keystore" '[ $? -ne 0 ] && [ ! -e "$work/refused.sig" ]'
sign_manifest "$THROWAWAY_PASSWORD" "$work/throwaway.p12" "$work/absent.json" "$work/refused.sig"
check "sign: refuses a missing manifest" '[ $? -ne 0 ] && [ ! -e "$work/refused.sig" ]'
STORE_PASSWORD=$THROWAWAY_PASSWORD "$here/sign-manifest.sh" "$work/throwaway.p12" "$work/sign-me.json" >"$work/out" 2>"$work/err"
check "sign: refuses too few arguments" '[ $? -ne 0 ] && [ -s "$work/err" ]'

# The app's tests read a manifest signed by this script with a test key, since thrown away
# (ManifestSignatureTest, UpdateFeedTest): its certificate is committed beside it.
app_fixtures="$here/../../app/src/test/resources/update"
cp "$app_fixtures/update.json" "$work/fixture.json"
cp "$app_fixtures/update.json.sig" "$work/fixture.sig"
openssl x509 -in "$app_fixtures/test-release.crt" -pubkey -noout >"$work/fixture.pub"
check "sign: the app's fixture signature is the test certificate's key's, over the fixture manifest" \
    'signed_by "$work/fixture.pub" "$work/fixture.json" "$work/fixture.sig"'

# --- check-no-key.sh: no file leaving the signing step holds the release key -----------------

no_key() { KEYSTORE_BASE64=$(base64 -w0 "$work/throwaway.p12") STORE_PASSWORD=$THROWAWAY_PASSWORD "$here/check-no-key.sh" "$@" >"$work/out" 2>"$work/err"; }
said_nothing_secret() { # neither the password nor the keystore is in what it printed
    ! grep -qF "$THROWAWAY_PASSWORD" "$work/out" "$work/err" &&
        ! grep -qF "$(base64 -w0 "$work/throwaway.p12" | cut -c 5-40)" "$work/out" "$work/err"
}
zip_of() { # zip_of <zip> <entry> <file>: <file> deflated as <entry>, as an APK holds its files
    python3 -I - "$@" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], "w", zipfile.ZIP_DEFLATED) as archive:
    archive.writestr("AndroidManifest.xml", b"<manifest/>" * 50)
    with open(sys.argv[3], "rb") as source:
        archive.writestr(sys.argv[2], source.read())
PY
}
openssl pkcs12 -in "$work/throwaway.p12" -nocerts -noenc -passin env:THROWAWAY_PASSWORD 2>/dev/null >"$work/key.pem"
openssl pkey -in "$work/key.pem" -traditional >"$work/key-rsa.pem" 2>/dev/null
openssl pkcs8 -topk8 -nocrypt -outform DER -in "$work/key.pem" >"$work/key.der" 2>/dev/null
head -c 4000 /dev/urandom >"$work/noise"
zip_of "$work/clean.apk" classes.dex "$work/noise"

no_key "$work/sign-me.json" "$work/sign-me.json.sig" "$work/clean.apk"
check "no-key: passes files that hold none of it, an APK's entries too" \
    '[ $? -eq 0 ] && grep -q "3 files, 5 files and entries searched" "$work/out" && said_nothing_secret'
{ cat "$work/sign-me.json" "$work/throwaway.p12"; } >"$work/leak"
no_key "$work/sign-me.json" "$work/leak"
check "no-key: finds the keystore itself" 'refused $? && grep -q "leak holds the keystore" "$work/err" && said_nothing_secret'
{ echo "key: $(base64 -w0 "$work/throwaway.p12")"; } >"$work/leak"
no_key "$work/leak"
check "no-key: finds the keystore in base64" 'refused $? && grep -q "holds the keystore in base64" "$work/err" && said_nothing_secret'
base64 -w76 "$work/throwaway.p12" >"$work/leak"
no_key "$work/leak"
check "no-key: finds the keystore in base64 over several lines" 'refused $? && grep -q "holds the keystore" "$work/err"'
printf 'store=%s\n' "$THROWAWAY_PASSWORD" >"$work/leak"
no_key "$work/leak"
check "no-key: finds the password" 'refused $? && grep -q "holds the store password" "$work/err" && said_nothing_secret'
zip_of "$work/leak.apk" classes.dex "$work/leak"
no_key "$work/leak.apk"
check "no-key: finds the password in an APK's compressed entry" 'refused $? && grep -q "leak.apk!classes.dex holds the store password" "$work/err"'
no_key "$work/key.pem"
check "no-key: finds the private key as PEM" 'refused $? && grep -q "holds the private key" "$work/err" && said_nothing_secret'
no_key "$work/key-rsa.pem"
check "no-key: finds the private key as a traditional RSA PEM" 'refused $? && grep -q "holds the private key (PKCS#1)" "$work/err"'
zip_of "$work/leak.apk" res/raw/key "$work/key.der"
no_key "$work/leak.apk"
check "no-key: finds the private key in DER, in an APK's entry" 'refused $? && grep -q "holds the private key" "$work/err"'
for offset in 1 2 3; do
    { head -c "$offset" /dev/zero; cat "$work/key.der"; } | base64 -w0 >"$work/leak"
    no_key "$work/leak"
    check "no-key: finds the private key in base64 that holds it $offset bytes in" 'refused $? && grep -q "holds the private key (PKCS#8) in base64" "$work/err"'
done
zip_of "$work/inner.zip" key.pem "$work/key.pem"
zip_of "$work/leak.apk" assets/inner.zip "$work/inner.zip"
no_key "$work/leak.apk"
check "no-key: finds the key in a ZIP inside the APK" 'refused $? && grep -q "inner.zip!key.pem holds" "$work/err"'
KEYSTORE_BASE64=$(base64 -w0 "$work/throwaway.p12") STORE_PASSWORD=not-the-password-at-all "$here/check-no-key.sh" "$work/sign-me.json" >"$work/out" 2>"$work/err"
check "no-key: refuses when the password does not open the keystore, as nothing could be checked" 'refused $?'
STORE_PASSWORD=$THROWAWAY_PASSWORD "$here/check-no-key.sh" "$work/sign-me.json" >"$work/out" 2>"$work/err"
check "no-key: refuses without the keystore" 'refused $?'
KEYSTORE_BASE64=$(base64 -w0 "$work/throwaway.p12") "$here/check-no-key.sh" "$work/sign-me.json" >"$work/out" 2>"$work/err"
check "no-key: refuses without the password" 'refused $?'
no_key "$work/absent"
check "no-key: refuses a missing file" 'refused $?'
no_key
check "no-key: refuses no files" 'refused $?'

# --- verify-release.sh: the signed APK, its manifest and signature, the key, the versions before

# The release key stands as the throwaway key; the stranger is any other key.
fingerprint_of() { openssl x509 -in "$work/$1.crt" -outform DER | sha256sum | cut -d' ' -f1; }
if ! throwaway_key stranger; then
    echo "FAIL keytool and openssl could not make a second throwaway key"
    exit 1
fi
pin=$(fingerprint_of throwaway)
echo "$pin" >"$work/pin-throwaway"
other=$(fingerprint_of stranger)
printf 'zumros release fixture\n' >"$work/app.apk"
badging() { # badging <package> <versionCode> <versionName>: as aapt2 writes it
    printf "package: name='%s' versionCode='%s' versionName='%s' platformBuildVersionName='17'\napplication-label:'ZUMROS TV'\n" "$1" "$2" "$3" >"$work/badging"
}
report() { # report <keys...>: as apksigner verify --print-certs --print-certs-pem writes it, one signer per key
    {
        printf 'Verifies\nVerified using v2 scheme (APK Signature Scheme v2): true\nNumber of signers: %s\n' "$#"
        local n=0 key
        for key in "$@"; do
            n=$((n + 1))
            printf 'Signer #%s certificate DN: CN=ZUMROS TV test (thrown away)\nSigner #%s certificate SHA-256 digest: %s\n' "$n" "$n" "$(fingerprint_of "$key")"
            tr -d '\r' <"$work/$key.crt" # apksigner writes LF lines, whatever keytool writes
        done
    } >"$work/report"
}
pin_file() { { echo "# the release key's certificate"; printf '%s\n' "$@"; } >"$work/pin"; }
manifest() { "$here/update-manifest.sh" "${1:-v0.2.0}" "$work/app.apk" "$work/badging" "$work/report" >"$work/update.json"; }
sign_fixture() { # sign_fixture [key]: update.json.sig, by the release key unless another is named
    STORE_PASSWORD=$THROWAWAY_PASSWORD "$here/sign-manifest.sh" "$work/${1:-throwaway}.p12" "$work/update.json" "$work/update.json.sig"
}
published() { printf '%s\n' "$@" >"$work/published"; }
verify() { # verify [tag]: verify-release.sh on the files above
    "$here/verify-release.sh" "${1:-v0.2.0}" "$work/app.apk" "$work/badging" "$work/report" "$work/update.json" \
        "$work/update.json.sig" "$work/pin" "$work/published" >"$work/out" 2>"$work/err"
}
fixtures() { badging tv.zumros.app 2 0.2.0; report throwaway; pin_file "$pin"; manifest; sign_fixture; : >"$work/published"; }

fixtures
verify
check "verify: passes a first release signed with the release key" \
    '[ $? -eq 0 ] && grep -q "versionCode 2" "$work/out" && grep -q "update.json is signed with the release key" "$work/out"'
published "1 release v0.1.0" "1 tag v0.1.0"
verify
check "verify: passes a versionCode above every one published before" '[ $? -eq 0 ]'
published "1 release v0.1.0" "2 release v0.1.9"
verify
check "verify: refuses a versionCode equal to one published before" 'refused $? && grep -q "v0.1.9" "$work/err"'
published "3 tag v0.2.1"
verify
check "verify: refuses a versionCode below one published before" 'refused $? && grep -q "v0.2.1" "$work/err"'
published "two release v0.1.0"
verify
check "verify: refuses an unreadable list of published versions" 'refused $?'
rm -f "$work/published"
verify
check "verify: refuses without the list of published versions" 'refused $?'

fixtures
report stranger
manifest
sign_fixture stranger
verify
check "verify: refuses an APK signed with another key" 'refused $? && grep -q "$other" "$work/err"'
fixtures
report throwaway stranger
verify
check "verify: refuses an APK with a second signer" 'refused $?'
fixtures
pin_file "$pin" "$other"
verify
check "verify: refuses a certificate file with two fingerprints" 'refused $?'
pin_file abcdef
verify
check "verify: refuses a certificate file without a SHA-256" 'refused $?'
rm -f "$work/pin"
verify
check "verify: refuses without the certificate file" 'refused $?'

fixtures
sed -i 's/"sha256": "[0-9a-f]*"/"sha256": "'"$other"'"/' "$work/update.json"
verify
check "verify: refuses a manifest whose checksum is not the APK's" 'refused $?'
fixtures
sed -i 's/"certificateSha256": "[0-9a-f]*"/"certificateSha256": "'"$pin"'" /' "$work/update.json"
sign_fixture
verify
check "verify: refuses a manifest that is not byte for byte the one this APK gives, signed or not" 'refused $?'
fixtures
rm -f "$work/update.json"
verify
check "verify: refuses without a manifest" 'refused $?'
fixtures
badging tv.zumros.other 2 0.2.0
manifest
sign_fixture
verify
check "verify: refuses another package" 'refused $?'
fixtures
verify v0.2.1
check "verify: refuses a tag that is not the APK's version" 'refused $?'

# The manifest's signature: the release key's, over this very manifest, read from the APK's certificate.
fixtures
sign_fixture stranger
verify
check "verify: refuses a manifest signed with another key than the APK's" 'refused $? && grep -q "signature does not verify" "$work/err"'
fixtures
rm -f "$work/update.json.sig"
verify
check "verify: refuses a manifest without its signature" 'refused $? && grep -q "no signature at" "$work/err"'
fixtures
STORE_PASSWORD=$THROWAWAY_PASSWORD "$here/sign-manifest.sh" "$work/throwaway.p12" "$work/sign-me.json" "$work/update.json.sig"
verify
check "verify: refuses the release key's signature over another manifest" 'refused $? && grep -q "signature does not verify" "$work/err"'
fixtures
{ cat "$work/update.json.sig"; cat "$work/update.json.sig"; } >"$work/two-lines.sig" && mv "$work/two-lines.sig" "$work/update.json.sig"
verify
check "verify: refuses a signature file that is not one line of base64" 'refused $? && grep -q "one line of base64" "$work/err"'
fixtures
printf 'not base64 at all\n' >"$work/update.json.sig"
verify
check "verify: refuses a signature that is not base64" 'refused $? && grep -q "one line of base64" "$work/err"'
fixtures
{ head -c 1404 /dev/zero | tr '\0' A; echo; } >"$work/update.json.sig"
verify
check "verify: refuses a signature longer than the app reads (1400 characters)" 'refused $? && grep -q "longer than the app reads" "$work/err"'
fixtures
sed -i '/-----BEGIN CERTIFICATE-----/,/-----END CERTIFICATE-----/d' "$work/report"
verify
check "verify: refuses a report that does not hold the APK's certificate itself" 'refused $? && grep -q "does not hold the APK.s certificate" "$work/err"'
fixtures
{
    sed '/-----BEGIN CERTIFICATE-----/,/-----END CERTIFICATE-----/d' "$work/report"
    cat "$work/stranger.crt"
} >"$work/mixed-report"
mv "$work/mixed-report" "$work/report"
verify
check "verify: refuses a report whose certificate is not the one its digest names" 'refused $? && grep -q "certificate in the signature report is $other" "$work/err"'
# keytool from JDK 25 on ends every PEM line with CRLF, BEGIN and END too, and the runner's
# default JDK is what the publishing workflow runs; JDK 21's keytool, and apksigner, do not.
crlf_pem() { sed '/-----BEGIN CERTIFICATE-----/,/-----END CERTIFICATE-----/s/\r*$/\r/' "$@"; }
fixtures
crlf_pem "$work/report" >"$work/crlf-report" && mv "$work/crlf-report" "$work/report"
verify
check "verify: reads a certificate whose PEM lines end in CRLF" \
    '[ $? -eq 0 ] && grep -q "update.json is signed with the release key" "$work/out"'
fixtures
{
    sed '/-----BEGIN CERTIFICATE-----/,/-----END CERTIFICATE-----/d' "$work/report"
    crlf_pem "$work/stranger.crt"
} >"$work/mixed-report"
mv "$work/mixed-report" "$work/report"
verify
check "verify: refuses a CRLF certificate that is not the one its digest names" 'refused $? && grep -q "certificate in the signature report is $other" "$work/err"'
"$here/verify-release.sh" v0.2.0 "$work/app.apk" >"$work/out" 2>"$work/err"
check "verify: refuses too few arguments" 'refused $?'

# --- sign-release.sh: the signing step, with stand-ins for apksigner and aapt2 ----------------

# apksigner's stand-in signs by appending the signer's certificate, opening the keystore with
# the password the environment names, as apksigner does; it logs every command line it gets.
mkdir -p "$work/tools"
cat >"$work/tools/apksigner" <<'PY'
#!/usr/bin/env python3
import hashlib, os, re, subprocess, sys

args = sys.argv[1:]
with open(os.environ["STUB_TOOLS_LOG"], "a", encoding="utf-8") as log:
    log.write("apksigner " + " ".join(args) + "\n")
MARK = b"\n--stand-in signature--\n"


def option(name):
    return args[args.index(name) + 1] if name in args else None


if args[0] == "sign":
    keystore, out, unsigned = option("--ks"), option("--out"), args[-1]
    for name in ("--ks-pass", "--key-pass"):
        if not (option(name) or "").startswith("env:"):
            sys.exit("stand-in: passwords only from the environment")
    password = os.environ.get(option("--ks-pass")[4:])
    if password is None:
        sys.exit("Failed to read Keystore password for signer #1: environment variable null not specified")
    # Without --ks-key-alias apksigner takes the keystore's one key, and refuses a keystore of more.
    listed = subprocess.run(["keytool", "-list", "-rfc", "-keystore", keystore, "-storepass:env", option("--ks-pass")[4:]],
                            capture_output=True)
    pems = re.findall(rb"-----BEGIN CERTIFICATE-----.+?-----END CERTIFICATE-----\n?", listed.stdout, re.S)
    if listed.returncode != 0 or b"contains 1 entry" not in listed.stdout or len(pems) != 1:
        sys.exit("Failed to load signer \"signer #1\"")
    with open(unsigned, "rb") as source:
        data = source.read()
    if os.environ.get("STUB_LEAK"):
        data += password.encode()
    with open(out, "wb") as target:
        # apksigner prints the certificate with LF lines on every JDK; keytool from JDK 25 on uses CRLF.
        target.write(data + MARK + pems[0].replace(b"\r\n", b"\n"))
elif args[0] == "verify":
    with open(args[-1], "rb") as source:
        data = source.read()
    if MARK not in data:
        print("DOES NOT VERIFY")
        sys.exit(1)
    pem = data.split(MARK, 1)[1]
    der = subprocess.run(["openssl", "x509", "-outform", "DER"], input=pem, capture_output=True).stdout
    print("Verifies\nVerified using v2 scheme (APK Signature Scheme v2): true\nNumber of signers: 1")
    print("Signer #1 certificate DN: CN=ZUMROS TV test (thrown away)")
    print("Signer #1 certificate SHA-256 digest: " + hashlib.sha256(der).hexdigest())
    if "--print-certs-pem" in args:
        sys.stdout.write(pem.decode())
else:
    sys.exit("stand-in: only sign and verify")
PY
cat >"$work/tools/aapt2" <<'PY'
#!/usr/bin/env python3
import os, sys
with open(os.environ["STUB_TOOLS_LOG"], "a", encoding="utf-8") as log:
    log.write("aapt2 " + " ".join(sys.argv[1:]) + "\n")
print("package: name='tv.zumros.app' versionCode='2' versionName='0.2.0' platformBuildVersionName='17'")
PY
chmod +x "$work/tools/apksigner" "$work/tools/aapt2"
printf 'zumros unsigned release fixture\n' >"$work/unsigned.apk"
mkdir -p "$work/sign-tmp"
sign_release() { # sign_release [out]: sign-release.sh with the throwaway key, as the signing step runs it
    rm -rf "${1:-$work/signed}"
    : >"$work/tools.log"
    KEYSTORE_BASE64=$(base64 -w0 "$work/throwaway.p12") STORE_PASSWORD=$THROWAWAY_PASSWORD \
        APKSIGNER="$work/tools/apksigner" AAPT2="$work/tools/aapt2" STUB_TOOLS_LOG="$work/tools.log" TMPDIR="$work/sign-tmp" \
        "$here/sign-release.sh" "$work/unsigned.apk" v0.2.0 "${1:-$work/signed}" >"$work/out" 2>"$work/err"
}
wrote() { # wrote <dir>: the five files the signing step hands on, and nothing else
    [ "$(cd "$1" && find . -type f | sort | tr '\n' ' ')" = "./app-release.apk ./badging.txt ./signature-report.txt ./update.json ./update.json.sig " ]
}

: >"$work/none-published"
sign_release
check "sign-release: signs the APK and its manifest, and writes the five files it hands on" '[ $? -eq 0 ] && wrote "$work/signed"'
check "sign-release: the manifest names the throwaway certificate" 'grep -q "\"certificateSha256\": \"$pin\"" "$work/signed/update.json"'
check "sign-release: the manifest's signature is the throwaway key's" 'signed_by "$work/throwaway.pub" "$work/signed/update.json" "$work/signed/update.json.sig"'
check "sign-release: what it wrote passes verify-release.sh" \
    '"$here/verify-release.sh" v0.2.0 "$work/signed/app-release.apk" "$work/signed/badging.txt" "$work/signed/signature-report.txt" "$work/signed/update.json" "$work/signed/update.json.sig" "$work/pin-throwaway" "$work/none-published" >/dev/null 2>&1'
check "sign-release: checked that nothing it wrote holds the key" 'grep -q "none holds it" "$work/out"'
check "sign-release: no password on any command line" '! grep -qF "$THROWAWAY_PASSWORD" "$work/tools.log" && grep -q "env:STORE_PASSWORD" "$work/tools.log"'
check "sign-release: signs with APK Signature Scheme v2 alone" 'grep -q -- "--v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled false --v4-signing-enabled false" "$work/tools.log"'
check "sign-release: printed neither the password nor the keystore" \
    '! grep -qF "$THROWAWAY_PASSWORD" "$work/out" "$work/err" && ! grep -qF "$(base64 -w0 "$work/throwaway.p12" | cut -c 5-40)" "$work/out" "$work/err"'
check "sign-release: leaves no keystore or other file behind" '[ -z "$(ls -A "$work/sign-tmp")" ]'

cp "$work/signed/app-release.apk" "$work/signed-before.apk"
cp "$work/signed-before.apk" "$work/unsigned.apk"
sign_release
check "sign-release: refuses an APK that is signed already" '[ $? -ne 0 ] && [ ! -e "$work/signed" ] && grep -q "signed already" "$work/err"'
printf 'zumros unsigned release fixture\n' >"$work/unsigned.apk"
STUB_LEAK=1 sign_release
check "sign-release: hands nothing on when a file it wrote holds the key" \
    '[ $? -ne 0 ] && [ ! -e "$work/signed" ] && grep -q "holds the store password" "$work/err" && [ -z "$(ls -A "$work/sign-tmp")" ]'
rm -rf "$work/signed"
KEYSTORE_BASE64=$(base64 -w0 "$work/throwaway.p12") STORE_PASSWORD=not-the-password-at-all APKSIGNER="$work/tools/apksigner" \
    AAPT2="$work/tools/aapt2" STUB_TOOLS_LOG="$work/tools.log" TMPDIR="$work/sign-tmp" \
    "$here/sign-release.sh" "$work/unsigned.apk" v0.2.0 "$work/signed" >"$work/out" 2>"$work/err"
check "sign-release: refuses a password that does not open the keystore, and hands nothing on" \
    '[ $? -ne 0 ] && [ ! -e "$work/signed" ] && [ -z "$(ls -A "$work/sign-tmp")" ]'
STORE_PASSWORD=$THROWAWAY_PASSWORD APKSIGNER="$work/tools/apksigner" AAPT2="$work/tools/aapt2" STUB_TOOLS_LOG="$work/tools.log" \
    "$here/sign-release.sh" "$work/unsigned.apk" v0.2.0 "$work/signed" >"$work/out" 2>"$work/err"
check "sign-release: refuses without the keystore" 'refused $? && [ ! -e "$work/signed" ]'
KEYSTORE_BASE64=$(base64 -w0 "$work/throwaway.p12") APKSIGNER="$work/tools/apksigner" AAPT2="$work/tools/aapt2" STUB_TOOLS_LOG="$work/tools.log" \
    "$here/sign-release.sh" "$work/unsigned.apk" v0.2.0 "$work/signed" >"$work/out" 2>"$work/err"
check "sign-release: refuses without the password" 'refused $? && [ ! -e "$work/signed" ]'
KEYSTORE_BASE64=$(base64 -w0 "$work/throwaway.p12") STORE_PASSWORD=$THROWAWAY_PASSWORD STUB_TOOLS_LOG="$work/tools.log" \
    "$here/sign-release.sh" "$work/unsigned.apk" v0.2.0 "$work/signed" >"$work/out" 2>"$work/err"
check "sign-release: refuses without the build tools" 'refused $? && [ ! -e "$work/signed" ]'
mkdir -p "$work/signed" && touch "$work/signed/stale"
KEYSTORE_BASE64=$(base64 -w0 "$work/throwaway.p12") STORE_PASSWORD=$THROWAWAY_PASSWORD APKSIGNER="$work/tools/apksigner" \
    AAPT2="$work/tools/aapt2" STUB_TOOLS_LOG="$work/tools.log" TMPDIR="$work/sign-tmp" \
    "$here/sign-release.sh" "$work/unsigned.apk" v0.2.0 "$work/signed" >"$work/out" 2>"$work/err"
check "sign-release: refuses an output directory that holds files already" 'refused $? && [ "$(ls -A "$work/signed")" = stale ]'
rm -rf "$work/signed"
sign_release_tag() { KEYSTORE_BASE64=$(base64 -w0 "$work/throwaway.p12") STORE_PASSWORD=$THROWAWAY_PASSWORD APKSIGNER="$work/tools/apksigner" \
    AAPT2="$work/tools/aapt2" STUB_TOOLS_LOG="$work/tools.log" TMPDIR="$work/sign-tmp" \
    "$here/sign-release.sh" "$work/unsigned.apk" "$1" "$work/signed" >"$work/out" 2>"$work/err"; }
sign_release_tag v0.2.1
check "sign-release: refuses a tag that is not the APK's version, and hands nothing on" '[ $? -ne 0 ] && [ ! -e "$work/signed" ]'

# --- check-newer.sh: a versionCode above every one published before --------------------------

newer() { "$here/check-newer.sh" "$@" >"$work/out" 2>"$work/err"; }
published "1 release v0.1.0" "1 tag v0.1.0"
newer 2 "$work/published"
check "newer: passes a versionCode above every one published before, naming the highest" \
    '[ $? -eq 0 ] && grep -q "higher than all 2 versions published before (the highest is 1)" "$work/out"'
: >"$work/published"
newer 2 "$work/published"
check "newer: passes when nothing was published before" '[ $? -eq 0 ] && grep -q "no version was published before" "$work/out"'
published "1 release v0.1.0" "2 tag v0.1.9"
newer 2 "$work/published"
check "newer: refuses a versionCode equal to one published before, naming it" 'refused $? && grep -q "tag v0.1.9" "$work/err"'
published "3 release v0.2.1"
newer 2 "$work/published"
check "newer: refuses a versionCode below one published before, naming it" 'refused $? && grep -q "release v0.2.1" "$work/err"'
published "two release v0.1.0"
newer 2 "$work/published"
check "newer: refuses an unreadable line" 'refused $?'
published "1 branch v0.1.0"
newer 2 "$work/published"
check "newer: refuses a line that is neither a release nor a tag" 'refused $?'
newer 2 "$work/absent"
check "newer: refuses without the list" 'refused $?'
: >"$work/published"
newer 2x "$work/published"
check "newer: refuses a versionCode that is not a number" 'refused $?'
newer 2
check "newer: refuses too few arguments" 'refused $?'

check "the committed release certificate is one SHA-256" \
    '[ "$(grep -vcE "^[[:space:]]*(#|$)" "$here/release-certificate.sha256")" -eq 1 ] && grep -vE "^[[:space:]]*(#|$)" "$here/release-certificate.sha256" | grep -qxE "[0-9a-f]{64}"'

# --- A stand-in for GitHub: gh api and public downloads, over releases kept in a file --------

mkdir -p "$work/bin" "$work/assets"
cat >"$work/bin/gh" <<'PY'
#!/usr/bin/env python3
"""The gh calls the release scripts make, answered from $STUB_GITHUB; logged to <it>.log."""
import json, os, sys

path = os.environ["STUB_GITHUB"]
with open(path, encoding="utf-8") as source:
    state = json.load(source)
args = sys.argv[1:]
with open(path + ".log", "a", encoding="utf-8") as log:
    log.write("gh " + " ".join(args) + "\n")


def fail(message):
    sys.stderr.write(message + "\n")
    sys.exit(1)


def save():
    with open(path, "w", encoding="utf-8") as target:
        json.dump(state, target)


def view(release):
    repo = os.environ["GH_REPO"]
    return {
        "id": release["id"], "tag_name": release["tag"], "draft": release["draft"], "prerelease": False,
        "target_commitish": release.get("target", "main"), "body": release.get("body", ""),
        "assets": [{
            "id": asset["id"], "name": asset["name"], "state": "uploaded",
            "url": f"https://api.github.com/repos/{repo}/releases/assets/{asset['id']}",
            "browser_download_url": f"https://github.com/{repo}/releases/download/{release['tag']}/{asset['name']}",
        } for asset in release["assets"]],
    }


if args[:1] != ["api"]:
    fail("stand-in: only gh api is served")
method, headers, fields, endpoint = "GET", [], {}, None
rest = args[1:]
while rest:
    word = rest.pop(0)
    if word == "-X":
        method = rest.pop(0)
    elif word == "-H":
        headers.append(rest.pop(0))
    elif word in ("-f", "-F"):
        key, value = rest.pop(0).split("=", 1)
        fields[key] = {"true": True, "false": False}.get(value, value) if word == "-F" else value
    elif endpoint is None:
        endpoint = word
    else:
        fail(f"stand-in: unexpected argument {word}")
git = "repos/" + os.environ["GH_REPO"] + "/git/"
if endpoint and endpoint.startswith(git) and method == "GET":
    if state.get("git_fails"):
        fail("gh: Server Error (HTTP 502)")
    where = endpoint[len(git):]
    tags, objects = state.get("tags", {}), state.get("tag_objects", {})
    if where.startswith("ref/tags/") and where[len("ref/tags/"):] in tags:
        print(json.dumps({"ref": "refs/" + where[len("ref/"):], "object": tags[where[len("ref/tags/"):]]}))
    elif where.startswith("tags/") and where[len("tags/"):] in objects:
        print(json.dumps({"sha": where[len("tags/"):], "object": objects[where[len("tags/"):]]}))
    else:
        fail("gh: Not Found (HTTP 404)")
    sys.exit(0)
prefix = "repos/" + os.environ["GH_REPO"] + "/releases"
if not endpoint or not endpoint.startswith(prefix):
    fail(f"gh: Not Found (HTTP 404) {endpoint}")
where = endpoint[len(prefix):]
releases = sorted(state["releases"], key=lambda release: -release["id"])
by_id = {str(release["id"]): release for release in releases}

if where.startswith("?") and method == "GET":
    if state.get("list_fails"):
        fail("gh: Server Error (HTTP 502)")
    query = dict(part.split("=", 1) for part in where[1:].split("&"))
    size, page = int(query["per_page"]), int(query["page"])
    print(json.dumps([view(release) for release in releases[(page - 1) * size:page * size]]))
elif where == "/latest" and method == "GET":
    latest = by_id.get(str(state.get("latest")))
    if latest is None or latest["draft"]:
        fail("gh: Not Found (HTTP 404)")
    print(json.dumps(view(latest)))
elif where.startswith("/assets/") and method == "GET":
    if "Accept: application/octet-stream" not in headers:
        fail("stand-in: an asset is read with Accept: application/octet-stream")
    for release in releases:
        for asset in release["assets"]:
            if str(asset["id"]) == where[len("/assets/"):]:
                with open(asset["file"], "rb") as source:
                    sys.stdout.buffer.write(source.read())
                sys.exit(0)
    fail("gh: Not Found (HTTP 404)")
elif where[1:] in by_id:
    release = by_id[where[1:]]
    if method == "GET":
        print(json.dumps(view(release)))
    elif method == "PATCH":
        if "draft" in fields:
            release["draft"] = fields["draft"]
        if release["draft"] and state.get("latest") == release["id"]:
            state["latest"] = state.get("previous_latest")
        if not release["draft"] and fields.get("make_latest") == "true" and not state.get("latest_sticks"):
            state["previous_latest"], state["latest"] = state.get("latest"), release["id"]
        save()
        print(json.dumps(view(release)))
    elif method == "DELETE":
        if state.get("delete_fails"):
            fail("gh: Server Error (HTTP 500)")
        state["releases"] = [kept for kept in state["releases"] if kept is not release]
        save()
    else:
        fail(f"stand-in: {method} is not served")
else:
    fail("gh: Not Found (HTTP 404)")
PY
cat >"$work/bin/curl" <<'PY'
#!/usr/bin/env python3
"""A public download from github.com/<repo>/releases/download/<tag>/<name>, as the app makes it."""
import json, os, sys

path = os.environ["STUB_GITHUB"]
with open(path, encoding="utf-8") as source:
    state = json.load(source)
args = sys.argv[1:]
with open(path + ".log", "a", encoding="utf-8") as log:
    log.write("curl " + " ".join(args) + "\n")
target = args[args.index("-o") + 1]
url = [arg for arg in args if arg.startswith("https://")][-1]
prefix = "https://github.com/" + os.environ["GH_REPO"] + "/releases/download/"
if url.startswith(prefix):
    tag, name = url[len(prefix):].split("/", 1)
    for release in state["releases"]:
        if release["tag"] == tag and not release["draft"]:
            for asset in release["assets"]:
                if asset["name"] == name:
                    with open(asset["file"], "rb") as source:
                        data = source.read()
                    with open(target, "wb") as out:
                        out.write(data + (b"changed" if state.get("public_differs") else b""))
                    sys.exit(0)
sys.stderr.write("curl: (22) The requested URL returned error: 404\n")
sys.exit(22)
PY
chmod +x "$work/bin/gh" "$work/bin/curl"
stub_path="$work/bin:$PATH"

asset_file() { # asset_file <name> <content source>: a copy the stand-in serves
    cp "$2" "$work/assets/$1"
    echo "$work/assets/$1"
}

github() { # github <python expression for the state>: the stand-in's releases, from scratch
    python3 -I - "$STUB_GITHUB" "$1" <<'PY'
import json, sys
with open(sys.argv[1], "w", encoding="utf-8") as target:
    json.dump(eval(sys.argv[2]), target)
PY
    : >"$STUB_GITHUB.log"
}

release_state() { # release_state <python expression over the state s>
    python3 -I - "$STUB_GITHUB" "$1" <<'PY'
import json, sys
with open(sys.argv[1], encoding="utf-8") as source:
    s = json.load(source)
print(eval(sys.argv[2]))
PY
}

with_stand_in() { PATH="$stub_path" "$@" >"$work/out" 2>"$work/err"; }

# --- tag-commit.sh: the tag on GitHub points at the commit built, now ------------------------

commit=1111111111111111111111111111111111111111
moved=2222222222222222222222222222222222222222
tag_object=3333333333333333333333333333333333333333
tag_commit() { with_stand_in "$here/tag-commit.sh" "$@"; }
github "{'releases': [], 'tags': {'v0.2.0': {'type': 'commit', 'sha': '$commit'}}}"
tag_commit v0.2.0 "$commit"
check "tag: passes a tag that points at the commit" '[ $? -eq 0 ] && grep -q "$commit" "$work/out"'
check "tag: asks GitHub for that one tag" 'grep -q "^gh api repos/$GH_REPO/git/ref/tags/v0.2.0$" "$STUB_GITHUB.log"'
github "{'releases': [], 'tags': {'v0.2.0': {'type': 'tag', 'sha': '$tag_object'}}, 'tag_objects': {'$tag_object': {'type': 'commit', 'sha': '$commit'}}}"
tag_commit v0.2.0 "$commit"
check "tag: follows an annotated tag to its commit" '[ $? -eq 0 ]'
github "{'releases': [], 'tags': {'v0.2.0': {'type': 'commit', 'sha': '$moved'}}}"
tag_commit v0.2.0 "$commit"
check "tag: refuses a tag moved to another commit, naming it" 'refused $? && grep -q "$moved" "$work/err"'
github "{'releases': [], 'tags': {'v0.2.0': {'type': 'tag', 'sha': '$tag_object'}}, 'tag_objects': {'$tag_object': {'type': 'commit', 'sha': '$moved'}}}"
tag_commit v0.2.0 "$commit"
check "tag: refuses an annotated tag whose commit is another" 'refused $? && grep -q "$moved" "$work/err"'
github "{'releases': [], 'tags': {}}"
tag_commit v0.2.0 "$commit"
check "tag: refuses a tag GitHub does not have, deleted or never pushed" 'refused $?'
github "{'releases': [], 'tags': {'v0.2.0': {'type': 'tag', 'sha': '$tag_object'}}, 'tag_objects': {'$tag_object': {'type': 'tag', 'sha': '$tag_object'}}}"
tag_commit v0.2.0 "$commit"
check "tag: refuses tag objects that never reach a commit" 'refused $?'
github "{'releases': [], 'tags': {'v0.2.0': {'type': 'tree', 'sha': '$commit'}}}"
tag_commit v0.2.0 "$commit"
check "tag: refuses a tag that names no commit" 'refused $?'
github "{'releases': [], 'tags': {'v0.2.0': {'type': 'commit', 'sha': '$commit'}}, 'git_fails': True}"
tag_commit v0.2.0 "$commit"
check "tag: refuses when GitHub does not answer" 'refused $?'
github "{'releases': [], 'tags': {'v0.2.0': {'type': 'commit', 'sha': '$commit'}}}"
tag_commit v0.2.0 "${commit:0:12}"
check "tag: refuses a commit that is not a full SHA-1" 'refused $?'
tag_commit v0.2.0
check "tag: refuses too few arguments" 'refused $?'

# --- published-versions.sh: every version published before, from releases and tags -----------

git_repo=$work/git
git init -q "$git_repo"
git -C "$git_repo" config user.email check@example.invalid
git -C "$git_repo" config user.name check
commit_version() { # commit_version <code> <name> [tag]; a setup that fails ends the run
    mkdir -p "$git_repo/app"
    printf 'android {\n    defaultConfig {\n        versionCode = %s\n        versionName = "%s"\n    }\n}\n' "$1" "$2" \
        >"$git_repo/app/build.gradle.kts"
    if ! git -C "$git_repo" add -A || ! git -C "$git_repo" commit -qm "$2"; then
        echo "FAIL setup: commit $2"
        exit 1
    fi
    [ -z "${3:-}" ] || git -C "$git_repo" tag "$3" || { echo "FAIL setup: tag $3"; exit 1; }
}
commit_version 1 0.1.0 v0.1.0
commit_version 2 0.1.5 nightly
commit_version 2 0.2.0 v0.2.0
published_versions() { (cd "$git_repo" && PATH="$stub_path" "$here/published-versions.sh" "$@") >"$work/out" 2>"$work/err"; }

manifest_with() { # manifest_with <name> <versionCode>: an update.json as published
    printf '{\n  "tag": "%s",\n  "versionCode": %s\n}\n' "$1" "$2" >"$work/assets/$1-$2.json"
    echo "$work/assets/$1-$2.json"
}
apk=$(asset_file app-release.apk "$work/app.apk")
m1=$(manifest_with v0.1.0 1)

github "{'releases': []}"
published_versions v0.2.0
check "published: lists an earlier tag's versionCode, skips the release's own tag and other tags" \
    '[ $? -eq 0 ] && [ "$(cat "$work/out")" = "1 tag v0.1.0" ]'
github "{'releases': [{'id': 1, 'tag': 'v0.1.0', 'draft': False, 'assets': [{'id': 11, 'name': 'app-release.apk', 'file': '$apk'}, {'id': 12, 'name': 'update.json', 'file': '$m1'}]}, {'id': 2, 'tag': 'v0.3.0', 'draft': True, 'assets': []}], 'latest': 1}"
published_versions v0.2.0
check "published: reads a published release's versionCode from its update.json, and skips a draft" \
    '[ $? -eq 0 ] && grep -qx "1 release v0.1.0" "$work/out" && ! grep -q v0.3.0 "$work/out"'
github "{'releases': [{'id': 2, 'tag': 'v0.2.0', 'draft': True, 'assets': []}]}"
published_versions v0.2.0
check "published: refuses when a draft for the tag exists" 'refused $? && grep -q "exists already (draft" "$work/err"'
github "{'releases': [{'id': 2, 'tag': 'v0.2.0', 'draft': False, 'assets': []}], 'latest': 2}"
published_versions v0.2.0
check "published: refuses when a release for the tag exists" 'refused $? && grep -q "exists already" "$work/err"'
github "{'releases': [{'id': 7, 'tag': 'v0.2.0', 'draft': True, 'assets': []}]}"
published_versions v0.2.0 7
check "published: passes over the run's own draft of the tag, named by its id" '[ $? -eq 0 ] && [ "$(cat "$work/out")" = "1 tag v0.1.0" ]'
github "{'releases': [{'id': 7, 'tag': 'v0.2.0', 'draft': True, 'assets': []}, {'id': 8, 'tag': 'v0.2.0', 'draft': True, 'assets': []}]}"
published_versions v0.2.0 7
check "published: refuses another release of the tag beside the run's own draft" 'refused $? && grep -q "id 8" "$work/err"'
github "{'releases': [{'id': 7, 'tag': 'v0.2.0', 'draft': False, 'assets': []}], 'latest': 7}"
published_versions v0.2.0 7
check "published: refuses the tag's release once it is published, even when named" 'refused $?'
github "{'releases': [{'id': 1, 'tag': 'v0.1.0', 'draft': False, 'assets': [{'id': 11, 'name': 'app-release.apk', 'file': '$apk'}]}], 'latest': 1}"
published_versions v0.2.0
check "published: refuses a published release without update.json" 'refused $? && grep -q v0.1.0 "$work/err"'
broken=$(asset_file broken.json "$work/app.apk")
github "{'releases': [{'id': 1, 'tag': 'v0.1.0', 'draft': False, 'assets': [{'id': 12, 'name': 'update.json', 'file': '$broken'}]}], 'latest': 1}"
published_versions v0.2.0
check "published: refuses an update.json without a versionCode" 'refused $?'
github "{'releases': [], 'list_fails': True}"
published_versions v0.2.0
check "published: refuses when GitHub does not list the releases" 'refused $?'
python3 -I - "$STUB_GITHUB" "$apk" "$work/assets" <<'PY'
import json, sys
state, apk, assets = sys.argv[1], sys.argv[2], sys.argv[3]
releases = []
for n in range(1, 102):
    manifest = f"{assets}/many-{n}.json"
    with open(manifest, "w", encoding="utf-8") as target:
        json.dump({"versionCode": n}, target)
    releases.append({"id": n, "tag": f"v0.0.{n}", "draft": False, "assets": [{"id": 1000 + n, "name": "update.json", "file": manifest}]})
with open(state, "w", encoding="utf-8") as target:
    json.dump({"releases": releases, "latest": 101}, target)
PY
published_versions v0.2.0
check "published: reads every page of releases" \
    '[ $? -eq 0 ] && [ "$(grep -c " release " "$work/out")" -eq 101 ] && grep -qx "1 release v0.0.1" "$work/out" && grep -qx "101 release v0.0.101" "$work/out"'
git -C "$git_repo" rm -q app/build.gradle.kts
git -C "$git_repo" commit -qm "no build file"
git -C "$git_repo" tag v0.0.9
github "{'releases': []}"
published_versions v0.2.0
check "published: refuses a tag whose versionCode cannot be read" 'refused $? && grep -q v0.0.9 "$work/err"'
git -C "$git_repo" tag -d v0.0.9 >/dev/null
published_versions
check "published: refuses no arguments" 'refused $?'

# --- publish-draft.sh: this run's draft and its files, the tag and the versions once more, then the
# latest release and its public files

fixtures
up=$(asset_file update.json "$work/update.json")
sig=$(asset_file update.json.sig "$work/update.json.sig")
apk_asset="{'id': 71, 'name': 'app-release.apk', 'file': '$apk'}"
up_asset="{'id': 72, 'name': 'update.json', 'file': '$up'}"
sig_asset="{'id': 73, 'name': 'update.json.sig', 'file': '$sig'}"
marker="Workflow run: 4242.1"
apk_sha=$(sha256sum <"$work/app.apk" | cut -d' ' -f1)
tagged="'tags': {'v0.2.0': {'type': 'commit', 'sha': '$commit'}}"
draft() { # draft [id] [fields that replace its own]: this run's draft of v0.2.0, as the workflow makes it
    printf '%s\n' "{'id': ${1:-7}, 'tag': 'v0.2.0', 'draft': True, 'target': '$commit', 'body': 'Notes for viewers.\\n\\n---\\nCommit: $commit\\nAPK SHA-256: $apk_sha\\n$marker\\n', 'assets': [$apk_asset, $up_asset, $sig_asset]${2:-}}"
}
draft_state() { # draft_state [extra state]: v0.1.0 published and latest, v0.2.0 this run's draft, the tag at its commit
    github "{'releases': [{'id': 5, 'tag': 'v0.1.0', 'draft': False, 'assets': [{'id': 51, 'name': 'update.json', 'file': '$m1'}]}, $(draft)], 'latest': 5, $tagged${1:-}}"
}
publish() { # publish [tag]: publish-draft.sh in the throwaway repository, which holds the version tags
    (cd "$git_repo" && RUN_MARKER=$marker PUBLISH_STATE=$work/publish-state PATH="$stub_path" \
        "$here/publish-draft.sh" "${1:-v0.2.0}" "$commit" "$work/app.apk" "$work/update.json" "$work/update.json.sig") \
        >"$work/out" 2>"$work/err"
}
patched() { grep -c "^gh api -X PATCH" "$STUB_GITHUB.log"; }
unpublished() { [ "$(patched)" -eq 0 ] && [ ! -s "$work/publish-state" ]; }

: >"$work/publish-state"
draft_state
publish
check "publish: publishes this run's checked draft as the latest release" \
    '[ $? -eq 0 ] && [ "$(release_state "[r[\"draft\"] for r in s[\"releases\"] if r[\"id\"] == 7][0]")" = False ] && [ "$(release_state "s[\"latest\"]")" = 7 ]'
check "publish: it is made the latest explicitly" 'grep -q "^gh api -X PATCH repos/$GH_REPO/releases/7 .*make_latest=true" "$STUB_GITHUB.log"'
check "publish: reads the three files back from GitHub's public addresses" \
    'grep -q "releases/download/v0.2.0/update.json$" "$STUB_GITHUB.log" && grep -q "releases/download/v0.2.0/update.json.sig" "$STUB_GITHUB.log" && grep -q "releases/download/v0.2.0/app-release.apk" "$STUB_GITHUB.log"'
check "publish: says, before it publishes, that it publishes this draft" '[ "$(cat "$work/publish-state")" = "publishing 7" ]'
check "publish: asks for the tag once more, after every other check and before it publishes" \
    '[ "$(grep -n "git/ref/tags/v0.2.0" "$STUB_GITHUB.log" | cut -d: -f1)" -lt "$(grep -n -- "-X PATCH" "$STUB_GITHUB.log" | head -1 | cut -d: -f1)" ] && [ "$(grep -n "git/ref/tags/v0.2.0" "$STUB_GITHUB.log" | cut -d: -f1)" -gt "$(grep -n "releases?per_page" "$STUB_GITHUB.log" | tail -1 | cut -d: -f1)" ]'

: >"$work/publish-state"
github "{'releases': [$(draft 7 ", 'assets': [{'id': 71, 'name': 'app-release.apk', 'file': '$(asset_file changed.apk "$work/update.json")'}, $up_asset, $sig_asset]")], $tagged}"
publish
check "publish: refuses a draft whose APK is not the checked one, and publishes nothing" \
    'refused $? && unpublished && [ "$(release_state "s[\"releases\"][0][\"draft\"]")" = True ]'
github "{'releases': [$(draft 7 ", 'assets': [$apk_asset, {'id': 72, 'name': 'update.json', 'file': '$apk'}, $sig_asset]")], $tagged}"
publish
check "publish: refuses a draft whose manifest is not the checked one" 'refused $? && unpublished'
github "{'releases': [$(draft 7 ", 'assets': [$apk_asset, $up_asset, {'id': 73, 'name': 'update.json.sig', 'file': '$up'}]")], $tagged}"
publish
check "publish: refuses a draft whose manifest signature is not the checked one" 'refused $? && unpublished'
github "{'releases': [$(draft 7 ", 'assets': [$apk_asset, $up_asset, $sig_asset, {'id': 74, 'name': 'notes.txt', 'file': '$up'}]")], $tagged}"
publish
check "publish: refuses a draft with a fourth file" 'refused $? && unpublished'
github "{'releases': [$(draft 7 ", 'assets': [$apk_asset, $sig_asset]")], $tagged}"
publish
check "publish: refuses a draft without its manifest" 'refused $? && unpublished'
github "{'releases': [$(draft 7 ", 'assets': [$apk_asset, $up_asset]")], $tagged}"
publish
check "publish: refuses a draft without the manifest's signature" 'refused $? && unpublished'
github "{'releases': [{'id': 5, 'tag': 'v0.1.0', 'draft': False, 'assets': []}], 'latest': 5, $tagged}"
publish
check "publish: refuses when there is no draft for the tag" 'refused $? && unpublished'
github "{'releases': [$(draft 7 ", 'draft': False")], 'latest': 7, $tagged}"
publish
check "publish: refuses a release for the tag that is published already" 'refused $? && unpublished'
github "{'releases': [$(draft 7), $(draft 8)], $tagged}"
publish
check "publish: refuses two drafts for the tag" 'refused $? && unpublished'

# The draft is this run's, made from this commit and this APK.
github "{'releases': [$(draft 7 ", 'body': 'Notes.\\nCommit: $commit\\nAPK SHA-256: $apk_sha\\nWorkflow run: 4241.1\\n'")], $tagged}"
publish
check "publish: refuses a draft another run made" 'refused $? && unpublished && grep -q "this run" "$work/err"'
github "{'releases': [$(draft 7 ", 'body': 'Notes.\\nCommit: $moved\\nAPK SHA-256: $apk_sha\\n$marker\\n'")], $tagged}"
publish
check "publish: refuses a draft whose notes name another commit" 'refused $? && unpublished'
github "{'releases': [$(draft 7 ", 'body': 'Notes.\\nCommit: $commit\\nAPK SHA-256: $moved$moved\\n$marker\\n'")], $tagged}"
publish
check "publish: refuses a draft whose notes name another APK" 'refused $? && unpublished'
github "{'releases': [$(draft 7 ", 'target': 'main'")], $tagged}"
publish
check "publish: refuses a draft whose target is not the commit built" 'refused $? && unpublished && grep -q "target" "$work/err"'

# What changed on GitHub while the run built and checked: the tag, the versions published.
github "{'releases': [$(draft)], 'tags': {'v0.2.0': {'type': 'commit', 'sha': '$moved'}}}"
publish
check "publish: refuses when the tag was moved to another commit meanwhile" 'refused $? && unpublished && grep -q "$moved" "$work/err"'
github "{'releases': [$(draft)], 'tags': {}}"
publish
check "publish: refuses when the tag was deleted meanwhile" 'refused $? && unpublished'
m2=$(manifest_with v0.1.9 2)
github "{'releases': [$(draft), {'id': 6, 'tag': 'v0.1.9', 'draft': False, 'assets': [{'id': 61, 'name': 'update.json', 'file': '$m2'}]}], 'latest': 6, $tagged}"
publish
check "publish: refuses when a release as high was published meanwhile" 'refused $? && unpublished && grep -q "v0.1.9" "$work/err"'
commit_version 3 0.3.0 v0.3.0
github "{'releases': [$(draft)], $tagged}"
publish
check "publish: refuses when a higher version was tagged meanwhile" \
    'refused $? && unpublished && grep -q "is not higher than 3, published before as tag v0.3.0" "$work/err"'
git -C "$git_repo" tag -d v0.3.0 >/dev/null
github "{'releases': [$(draft), {'id': 8, 'tag': 'v0.2.0', 'draft': True, 'assets': []}], $tagged}"
publish
check "publish: refuses a second release of the tag that appeared meanwhile" 'refused $? && unpublished'

: >"$work/publish-state"
draft_state ", 'public_differs': True"
publish
check "publish: public files that differ turn the release back into a draft" \
    'refused $? && [ "$(release_state "[r[\"draft\"] for r in s[\"releases\"] if r[\"id\"] == 7][0]")" = True ] && [ "$(release_state "s[\"latest\"]")" = 5 ]'
check "publish: and the run still says it published this draft" '[ "$(cat "$work/publish-state")" = "publishing 7" ]'
draft_state ", 'latest_sticks': True"
publish
check "publish: a release that does not become the latest turns back into a draft" \
    'refused $? && [ "$(release_state "[r[\"draft\"] for r in s[\"releases\"] if r[\"id\"] == 7][0]")" = True ]'
: >"$work/publish-state"
draft_state
(cd "$git_repo" && PUBLISH_STATE=$work/publish-state PATH="$stub_path" "$here/publish-draft.sh" v0.2.0 "$commit" \
    "$work/app.apk" "$work/update.json" "$work/update.json.sig") >"$work/out" 2>"$work/err"
check "publish: refuses without this run's marker" 'refused $? && unpublished'
(cd "$git_repo" && RUN_MARKER=$marker PATH="$stub_path" "$here/publish-draft.sh" v0.2.0 "$commit" \
    "$work/app.apk" "$work/update.json" "$work/update.json.sig") >"$work/out" 2>"$work/err"
check "publish: refuses without a file to say what it publishes" 'refused $? && [ "$(patched)" -eq 0 ]'
(cd "$git_repo" && RUN_MARKER=$marker PUBLISH_STATE=$work/publish-state PATH="$stub_path" "$here/publish-draft.sh" v0.2.0 \
    "$work/app.apk" "$work/update.json" "$work/update.json.sig") >"$work/out" 2>"$work/err"
check "publish: refuses too few arguments" 'refused $? && unpublished'

# --- discard-draft.sh: a failed run's own draft goes, unless it was ever published; nothing else

discard() { with_stand_in "$here/discard-draft.sh" "${1:-v0.2.0}" "$marker" "$work/publish-state"; }
deleted() { grep -c -- "-X DELETE" "$STUB_GITHUB.log"; }
: >"$work/publish-state"
github "{'releases': [{'id': 5, 'tag': 'v0.1.0', 'draft': False, 'assets': []}, $(draft), $(draft 9 ", 'tag': 'v0.3.0'")], 'latest': 5, $tagged}"
discard
check "discard: deletes this run's draft of the tag" '[ $? -eq 0 ] && [ "$(release_state "sorted(r[\"id\"] for r in s[\"releases\"])")" = "[5, 9]" ]'
check "discard: deletes nothing else, and no tag" '[ "$(deleted)" -eq 1 ] && ! grep -q "git/" "$STUB_GITHUB.log"'
github "{'releases': [$(draft 7 ", 'body': 'Notes.\\nWorkflow run: 4241.1\\n'")]}"
discard
check "discard: leaves a draft another run made, and fails so that the owner looks" '[ $? -ne 0 ] && [ "$(deleted)" -eq 0 ] && grep -q "7" "$work/err"'
echo "publishing 7" >"$work/publish-state"
github "{'releases': [$(draft)]}"
discard
check "discard: leaves a draft this run began to publish, and fails so that the owner looks" \
    '[ $? -ne 0 ] && [ "$(deleted)" -eq 0 ] && grep -q "publish" "$work/err"'
: >"$work/publish-state"
github "{'releases': [$(draft 7 ", 'draft': False")], 'latest': 7}"
discard
check "discard: leaves a published release of the tag, and fails so that the owner looks" \
    '[ $? -ne 0 ] && [ "$(deleted)" -eq 0 ] && grep -q "published" "$work/err"'
github "{'releases': [$(draft)], 'delete_fails': True}"
discard
check "discard: fails, saying so, when this run's draft cannot be deleted" \
    '[ $? -ne 0 ] && grep -q "could not be deleted" "$work/err" && [ "$(release_state "len(s[\"releases\"])")" = 1 ]'
github "{'releases': []}"
discard
check "discard: nothing to delete is no failure" '[ $? -eq 0 ] && [ "$(deleted)" -eq 0 ]'
github "{'releases': [], 'list_fails': True}"
discard
check "discard: says so when GitHub does not list the releases" '[ $? -ne 0 ] && [ -s "$work/err" ]'
github "{'releases': [$(draft)]}"
with_stand_in "$here/discard-draft.sh" v0.2.0
check "discard: refuses without this run's marker, and deletes nothing" '[ $? -ne 0 ] && [ "$(deleted)" -eq 0 ]'

if [ "$failures" -ne 0 ]; then
    echo "$failures failed"
    exit 1
fi
echo "all passed"
