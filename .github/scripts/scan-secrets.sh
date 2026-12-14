#!/usr/bin/env bash
# Fails if a tracked file looks like it holds a secret: a private key or keystore, a local
# secrets file, a well-known token format, a ZUMROS device token outside the tests, or a
# playlist that points anywhere but reserved test hosts. Prints the file and line, never
# the matched value. Run from the repository root.
set -uo pipefail

found=0
report() {
  echo "::error file=$1::$2"
  found=1
}

# Files that must never be committed, whatever they hold.
while IFS= read -r path; do
  case "$path" in
    *.dev.vars.example) ;;
    *.jks | *.keystore | *.p12 | *.pfx | *.pem | *.key) report "$path" "key or keystore file" ;;
    .env | */.env | .env.* | */.env.* | .dev.vars | */.dev.vars | .dev.vars.* | */.dev.vars.*) report "$path" "local secrets file" ;;
    google-services.json | */google-services.json | local.properties | */local.properties) report "$path" "machine-specific configuration" ;;
  esac
done < <(git ls-files)

# Contents. Lockfiles hold integrity hashes that look random; they are left out.
scan() {
  local label=$1 pattern=$2 hits
  shift 2
  hits=$(git grep -nIE -e "$pattern" -- . ':!*package-lock.json' "$@" | cut -d: -f1,2)
  [ -z "$hits" ] && return
  while IFS=: read -r file line; do
    echo "::error file=$file,line=$line::$label"
  done <<< "$hits"
  found=1
}
scan "private key" '-----BEGIN ([A-Z]+ )*PRIVATE KEY-----'
scan "AWS access key" 'AKIA[0-9A-Z]{16}'
scan "GitHub token" 'gh[pousr]_[A-Za-z0-9]{36,}|github_pat_[A-Za-z0-9_]{22,}'
scan "Slack token" 'xox[abprs]-[A-Za-z0-9-]{10,}'
scan "Google API key" 'AIza[0-9A-Za-z_-]{35}'
scan "Cloudflare API token assignment" 'CLOUDFLARE_API_TOKEN[[:space:]]*[=:][[:space:]]*["'\'']?[A-Za-z0-9_-]{30,}'
scan "Worker secret assignment" '^[[:space:]]*(PEPPER|SOURCE_KEY|BOOTSTRAP_TOKEN)[[:space:]]*=[[:space:]]*[^[:space:]]{8,}'
scan "ZUMROS device token outside the tests" 'zt1_[A-Za-z0-9_-]{30,}' ':!app/src/test/**' ':!app/src/androidTest/**' ':!server/test/**' ':!admin/src/**/*.test.*' ':!admin/e2e/**'

# Playlists are synthetic except for the explicitly documented public ATV sample endpoints.
# Keep this allowlist exact-host only; never allow arbitrary real hosts or signed query tokens.
while IFS= read -r path; do
  while IFS=: read -r line url; do
    host=$(printf '%s' "$url" | sed -E 's#^[a-zA-Z][a-zA-Z0-9+.-]*://([^/:?#]*).*#\1#')
    case "$host" in
      example.com | *.example.com | example.org | *.example.org | example.net | *.example.net | *.invalid | *.test | www.atv.com.tr | trkvz-live.ercdn.net | localhost | 127.0.0.1 | "") ;;
      *) report "$path" "playlist line $line points at a real host" ;;
    esac
  done < <(grep -noE '[a-zA-Z][a-zA-Z0-9+.-]*://[^[:space:]"]+' "$path" | grep -vE '^[0-9]+:asset://')
done < <(git ls-files '*.m3u' '*.m3u8')

if [ "$found" -ne 0 ]; then
  echo "Possible secrets found. Remove them from the commit (and rotate any that were real)." >&2
  exit 1
fi
echo "No secrets found in $(git ls-files | wc -l) tracked files."
