#!/usr/bin/env bash
# The release build on the Android TV system image (API 34, 1080p), whose adb has no root, so
# GitHub cannot be stood in for: what the TV's own software shows of the update's steps.
#
#   tools/ota-check/tv.sh <out-dir> <files-dir> <ui.py>
#
# <files-dir> holds installed.apk (0.2.0, signed with the release key). RELEASE_CERT and
# APKSIGNER as for run.sh. The app asks the real GitHub, which has no release of it, and must
# open on its own screen, online and offline. Then Android TV's own setting for installing
# unknown apps is opened as the app opens it, and turned on with the remote; the installer the
# app would hand the update to is only named, as nothing here can offer one.
set -uo pipefail

mkdir -p "$1"
out=$(cd "$1" && pwd)
files=$(cd "$2" && pwd)
uipy=$3
here=$(cd "$(dirname "$0")" && pwd)
results=$out/results.tsv
release_cert=${RELEASE_CERT:?RELEASE_CERT is not set}
apksigner=${APKSIGNER:?APKSIGNER is not set}
latest=https://api.github.com/repos/yigitsozbir-alt/zumros-tv/releases/latest
mkdir -p "$out/ui"
: >"$results"
# shellcheck source=tools/ota-check/lib.sh
. "$here/lib.sh"

s="TV image"
wake
adb shell settings put global package_verifier_enable 0
adb shell settings put global verifier_verify_adb_installs 0
adb shell svc power stayon true
adb install -r "$files/installed.apk" >"$out/install.log" 2>&1
expect "$s" "0.2.0 installed (versionCode)" 2 "$(version_code)"
expect "$s" "0.2.0 installed (versionName)" 0.2.0 "$(version_name)"
expect "$s" "0.2.0 is signed with the release key" "$release_cert" "$(installed_cert)"

# GitHub as it is: no release of the app.
record "$s" "GitHub's answer for the latest release, asked from the runner" \
    "noted: $(curl -sS -o /dev/null -w '%{http_code}' --max-time 20 "$latest" 2>&1)"
fresh_launch LEANBACK_LAUNCHER
verdict "$s" "started from the TV's row of apps, the app opens on its own screen" wait_own 90
sleep 25
expect_app "$s" "25 s later: no update screen"
shot tv-online

# No network at all.
airplane on
fresh_launch LEANBACK_LAUNCHER
verdict "$s" "offline: the app opens on its own screen" wait_own 60
sleep 10
expect_app "$s" "offline: no update screen"
shot tv-offline
airplane off
sleep 5

# What would take the update's two steps on this image: the setting, and the installer. The app
# starts both for a result; an activity declared to open in a task of its own would answer it
# at once, before the viewer has done anything.
setting=$(resolve_activity -a android.settings.MANAGE_UNKNOWN_APP_SOURCES -d "package:$pkg")
record "$s" "the setting for installing unknown apps, for this app" "noted: $setting"
record "$s" "how the setting is declared" "noted: $(launch_facts "$setting")"
record "$s" "the setting, for no app in particular" "noted: $(resolve_activity -a android.settings.MANAGE_UNKNOWN_APP_SOURCES)"
installer=$(resolve_activity -a android.intent.action.VIEW -t application/vnd.android.package-archive \
    -d "content://$pkg.fileprovider/updates/zumros-3.apk")
record "$s" "the installer for a package the app hands over" "noted: $installer"
record "$s" "how the installer is declared" "noted: $(launch_facts "$installer")"

# The setting as the app opens it, and the remote in it.
before=$(adb shell appops get "$pkg" REQUEST_INSTALL_PACKAGES | tr -d '\r')
adb shell am start -a android.settings.MANAGE_UNKNOWN_APP_SOURCES -d "package:$pkg" >/dev/null 2>&1
if wait_resumed '[Ss]ettings' 30; then
    record "$s" "the TV's setting opens for the app" ok
else
    record "$s" "the TV's setting opens for the app" "FAILED: in front [$(resumed)]"
fi
record "$s" "the setting's screen" "noted: $(resumed)"
sleep 3
shot tv-setting
if press_label "ZUMROS TV" "Allow from this source" "Allow from this source " "Trust this source"; then
    sleep 3
    shot tv-setting-pressed
fi
after=$(adb shell appops get "$pkg" REQUEST_INSTALL_PACKAGES | tr -d '\r')
record "$s" "turned on with the remote" "noted: before [$before], after [$after]"
key KEYCODE_BACK
sleep 2
shot tv-setting-left

expect "$s" "the app did not crash" 0 "$(app_crashes)"
adb logcat -d -v time >"$out/logcat.txt" 2>/dev/null
log "$(wc -l <"$results") checks, $failures failed"
exit $((failures > 0 ? 1 : 0))
