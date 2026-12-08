#!/usr/bin/env bash
# Turns the important lines of a failed Gradle log into GitHub error annotations,
# so a failure can be read from the run summary without downloading logs.
set -uo pipefail
log="${1:?gradle log path}"
[ -f "$log" ] || exit 0

emit() { # title, file with lines
  [ -s "$2" ] || return 0
  local body
  body="$(head -c 30000 "$2" | sed -e 's/%/%25/g' | awk 'BEGIN{ORS="%0A"} {print}')"
  echo "::error title=$1::$body"
}

grep -E '^e: ' "$log" | sed -E 's#file://[^ ]*/app/src/#app/src/#' | head -60 > /tmp/kotlin-errors.txt
grep -E ': Error: |Lint found [0-9]+ error' "$log" | head -40 > /tmp/lint-errors.txt
grep -E 'FAILED$|Test.*FAILED|AssertionError|Exception' "$log" | grep -v '^e: ' | head -40 > /tmp/test-failures.txt
awk '/\* What went wrong:/{flag=1} /\* Try:/{flag=0} flag' "$log" | head -40 > /tmp/what-went-wrong.txt

emit "Kotlin compile errors" /tmp/kotlin-errors.txt
emit "Lint errors" /tmp/lint-errors.txt
emit "Test failures" /tmp/test-failures.txt
emit "Gradle: what went wrong" /tmp/what-went-wrong.txt

# JUnit XML failures with their messages.
python3 - <<'PY' > /tmp/junit-failures.txt
import glob, xml.etree.ElementTree as ET
paths = glob.glob('app/build/test-results/**/*.xml', recursive=True)
paths += glob.glob('app/build/outputs/androidTest-results/**/*.xml', recursive=True)
for path in paths:
    try:
        root = ET.parse(path).getroot()
    except ET.ParseError:
        continue
    for case in root.iter('testcase'):
        for child in case:
            if child.tag in ('failure', 'error'):
                message = (child.get('message') or child.text or '').strip().splitlines()
                detail = ' | '.join(line.strip() for line in message[:6])[:900]
                print(f"{case.get('classname')} > {case.get('name')}: {detail}")
PY
emit "JUnit failures" /tmp/junit-failures.txt
exit 0
