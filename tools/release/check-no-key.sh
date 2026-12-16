#!/usr/bin/env bash
# check-no-key.sh <file...>
#
# Run in the signing step, the only one that holds the release key: whether any file about to
# leave it (the files to publish, and what the step wrote about them) holds the key in a form
# it could leak in. The key comes from the environment, as the step has it: KEYSTORE_BASE64 and
# STORE_PASSWORD. Searches each file as it is, with white space removed (base64 over several
# lines), and every entry of a ZIP such as an APK, unpacked, for: the keystore and its base64,
# the password, and the private key in PKCS#8 and PKCS#1 DER, as they are and in base64 at any
# offset, which also finds a PEM file. Prints counts only, never what it looked for; refuses
# when the key cannot be read from the keystore with the password, as nothing could be checked.
set -euo pipefail

fail() {
    echo "check-no-key: $*" >&2
    exit 1
}

[ $# -ge 1 ] || fail "usage: check-no-key.sh <file...>"
[ -n "${KEYSTORE_BASE64:-}" ] || fail "KEYSTORE_BASE64 is not set"
[ -n "${STORE_PASSWORD:-}" ] || fail "STORE_PASSWORD is not set"
for file in "$@"; do
    [ -f "$file" ] && [ -r "$file" ] || fail "no file at $file"
done

python3 -I - "$@" <<'PY'
import base64, binascii, io, os, subprocess, sys, zipfile


def fail(message):
    sys.stderr.write("check-no-key: " + message + "\n")
    sys.exit(1)


try:
    keystore = base64.b64decode("".join(os.environ["KEYSTORE_BASE64"].split()), validate=True)
except (binascii.Error, ValueError):
    fail("KEYSTORE_BASE64 is not base64")


def openssl(*args, data):
    # The password reaches openssl through the environment, never on its command line.
    result = subprocess.run(["openssl", *args], input=data, capture_output=True)
    if result.returncode != 0 or not result.stdout:
        fail("the private key could not be read from the keystore with STORE_PASSWORD")
    return result.stdout


pem = openssl("pkcs12", "-nocerts", "-noenc", "-passin", "env:STORE_PASSWORD", data=keystore)
key_forms = {
    "the keystore": keystore,
    "the private key (PKCS#8)": openssl("pkcs8", "-topk8", "-nocrypt", "-outform", "DER", data=pem),
    "the private key (PKCS#1)": openssl("pkey", "-outform", "DER", data=pem),
}
password = os.environ["STORE_PASSWORD"]
needles = [
    ("the store password", password.encode("utf-8")),
    ("the store password (UTF-16)", password.encode("utf-16-le")),
]
for name, value in key_forms.items():
    needles.append((name, value))
    # Base64 of data that holds the value at any offset holds one of these three.
    for skip in range(3):
        needles.append((name + " in base64", base64.b64encode(value[skip:])[4:-4]))
if any(len(needle) < 8 for _, needle in needles):
    fail("the password is shorter than 8 characters, too short to search for")

WHITE = b" \t\r\n\v\f"
searched = 0


def search(data, where, depth=0):
    global searched
    searched += 1
    plain = data.translate(None, WHITE)
    for name, needle in needles:
        if needle in data or needle in plain:
            fail(f"{where} holds {name}")
    if depth < 3 and data[:4] == b"PK\x03\x04":
        try:
            with zipfile.ZipFile(io.BytesIO(data)) as archive:
                for entry in archive.infolist():
                    search(archive.read(entry), f"{where}!{entry.filename}", depth + 1)
        except (zipfile.BadZipFile, zipfile.LargeZipFile, NotImplementedError, EOFError) as error:
            fail(f"{where} looks like a ZIP but could not be read whole ({type(error).__name__}), so it could not be searched")


for path in sys.argv[1:]:
    with open(path, "rb") as source:
        search(source.read(), path)
print(f"check-no-key: {len(sys.argv) - 1} files, {searched} files and entries searched for the release key in {len(needles)} forms: none holds it")
PY
