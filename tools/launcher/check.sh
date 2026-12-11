#!/usr/bin/env bash
# Checks how ZUMROS TV starts from a real launcher, on a phone or on a TV, and photographs the
# launcher with the app in it.
#
#   tools/launcher/check.sh <phone|tv> <out-dir> <debug.apk> <release.apk>
#
# Needs adb with one emulator or device. For each of the two builds it asks the device itself:
#   - which activities of the package a phone's launcher (LAUNCHER) and a TV's
#     (LEANBACK_LAUNCHER) list: one each, MainActivity, and no other activity that answers MAIN,
#     such as a debug tool's;
#   - what the system starts for each of those and for Open in the system's settings (INFO);
# then it starts the app the way its user does, from the launcher's own list of apps (a touch
# on a phone, the remote on a TV), starts it again while it runs, and starts it after a stop
# through each launcher category. Every start must end in MainActivity, in one task, with no
# crash.
#
# The release APK must be installable, so CI signs it with a key made for the run. Both APKs
# are built with a server address that does not exist: the run writes nothing to the owner's
# backend, and the release build's pairing screen shows that it cannot reach its server.
#
# <out-dir>/results.tsv lists every check (form, build, check, "ok" or what was found); the
# screenshots are beside it and the launcher's UI dumps in <out-dir>/ui. Exit status 1 when a
# check failed.
set -uo pipefail

form=$1
out=$2
debug_apk=$3
release_apk=$4
here=$(cd "$(dirname "$0")" && pwd)
pkg=tv.zumros.app
main=$pkg/.MainActivity
label="ZUMROS TV"
results=$out/results.tsv
failures=0

case $form in phone | tv) ;; *) echo "usage: check.sh <phone|tv> <out-dir> <debug.apk> <release.apk>" >&2; exit 2 ;; esac
mkdir -p "$out/ui"
: >"$results"

log() { echo "[launcher] $*"; }

# check <build> <name> <expected> <found>
check() {
    local status=ok
    if [ "$3" != "$4" ]; then
        status="FAILED: expected [$3], found [$4]"
        failures=$((failures + 1))
    fi
    printf '%s\t%s\t%s\t%s\n' "$form" "$1" "$2" "$status" >>"$results"
    log "$1 · $2: $status"
}

ui() { python3 "$here/ui.py" "$@"; }

# The UI hierarchy of the focused window, as uiautomator sees it. A launcher that plays a
# preview never goes idle, so a failed dump is tried again.
dump() {
    local xml try
    for try in 1 2 3; do
        xml=$(adb exec-out 'f=/sdcard/launcher-ui.xml; rm -f $f; r=$(uiautomator dump $f 2>&1); cat $f 2>/dev/null || echo "DUMP-FAILED $r"')
        case $xml in
        "DUMP-FAILED "*) echo "[launcher] UI dump failed (try $try): ${xml#DUMP-FAILED }" >&2; sleep 1 ;;
        *) printf '%s\n' "$xml"; return 0 ;;
        esac
    done
    return 1
}

# shot <name>: the display as it is, and the UI dump that goes with it.
shot() {
    sleep 1
    adb exec-out screencap -p >"$out/$1.png"
    dump >"$out/ui/$1.xml" || true
    log "captured $1.png: $(ui texts <"$out/ui/$1.xml" | head -12 | paste -sd'|' -)"
}

# What the package manager answers a launcher: the package's activities for MAIN and a category.
entries() {
    local args=(-a android.intent.action.MAIN)
    [ -n "$1" ] && args+=(-c "android.intent.category.$1")
    adb shell cmd package query-activities --components "${args[@]}" -p "$pkg" | tr -d '\r' |
        grep -F "$pkg/" | sort -u | paste -sd' ' -
}

# What the system starts for MAIN and a category in the package.
resolved() {
    adb shell cmd package resolve-activity --components -a android.intent.action.MAIN \
        -c "android.intent.category.$1" -p "$pkg" | tr -d '\r' | paste -sd' ' -
}

# The activity in front, as the activity manager names it.
resumed() {
    local all line
    all=$(adb shell dumpsys activity activities | tr -d '\r')
    line=$(grep -m1 -F 'topResumedActivity=' <<<"$all") || line=$(grep -m1 -E 'm?ResumedActivity[:=]' <<<"$all")
    grep -oE '[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+' <<<"$line" | head -1
}

wait_resumed() { # wait_resumed <component> [seconds]
    local end=$((SECONDS + ${2:-30}))
    while ((SECONDS < end)); do
        [ "$(resumed)" = "$1" ] && return 0
        sleep 1
    done
    return 1
}

# How many MainActivity records exist: singleTask keeps it at one however often it is started.
instances() {
    adb shell dumpsys activity activities | tr -d '\r' |
        grep -cE "Hist +#[0-9]+: ActivityRecord\{[^}]*$pkg/\.MainActivity"
}

app_pid() { adb shell pidof "$pkg" | tr -d '\r'; }

on_screen() { dump | grep -qF -- "$1"; }

wait_for() { # wait_for <fixed-string> [seconds]
    local end=$((SECONDS + ${2:-30}))
    while ((SECONDS < end)); do
        on_screen "$1" && return 0
        sleep 1
    done
    return 1
}

go_home() {
    adb shell input keyevent KEYCODE_HOME
    sleep 3
}

display_size() { adb shell wm size | tr -d '\r' | grep -oE '[0-9]+x[0-9]+' | tail -1; }

# --- A phone's launcher: the app drawer, opened as its user opens it ---

# Opens the list of all apps: the system's all-apps key, or else a swipe up on the home screen.
# Scrolls the list until the app's icon is in it. Prints the icon's "x y left top right bottom".
phone_find_icon() {
    local size w h try at
    size=$(display_size)
    w=${size%x*}
    h=${size#*x}
    go_home
    adb shell input keyevent KEYCODE_ALL_APPS
    sleep 2
    if ! at=$(dump | ui find "$label"); then
        go_home
        adb shell input swipe $((w / 2)) $((h * 70 / 100)) $((w / 2)) $((h * 25 / 100)) 300
        sleep 2
    fi
    for try in 1 2 3 4 5 6; do
        at=$(dump | ui find "$label") && { echo "$at"; return 0; }
        adb shell input swipe $((w / 2)) $((h * 75 / 100)) $((w / 2)) $((h * 40 / 100)) 400
        sleep 1
    done
    return 1
}

# Puts the icon on the home screen the way its user does: a long press in the list of apps and
# a drag onto the home screen.
phone_place_on_home() {
    local size w h at x y
    size=$(display_size)
    w=${size%x*}
    h=${size#*x}
    go_home
    if dump | ui find "$label" >/dev/null; then
        log "the launcher already shows the icon on the home screen"
        return 0
    fi
    at=$(phone_find_icon) || return 1
    read -r x y _ <<<"$at"
    adb shell input draganddrop "$x" "$y" $((w * 37 / 100)) $((h * 62 / 100)) 3000
    sleep 2
    go_home
    dump | ui find "$label" >/dev/null
}

# --- A TV's launcher: the row or grid of apps, walked with the remote ---

# Brings the launcher's apps on screen: the home screen when it shows the app's tile, or else
# the launcher's view of all apps, where the tile may still be further down.
tv_show_apps() {
    local home
    go_home
    dump | ui find "$label" >/dev/null && return 0
    home=$(resumed)
    adb shell input keyevent KEYCODE_ALL_APPS
    sleep 3
    if [ "$(resumed)" = "$home" ] && ! dump | ui find "$label" >/dev/null; then
        adb shell am start -a android.intent.action.ALL_APPS >/dev/null 2>&1
        sleep 3
    fi
    log "apps view: $(resumed)"
}

# Moves focus onto the app's tile with the D-pad, one key at a time, reading the screen after
# each. A tile below the screen is reached by going down.
tv_focus_tile() {
    local next
    for _ in $(seq 60); do
        next=$(dump | ui step "$label")
        case $next in
        done) return 0 ;;
        KEYCODE_*) adb shell input dpad keyevent "$next" ;;
        missing) adb shell input dpad keyevent KEYCODE_DPAD_DOWN ;;
        nofocus) adb shell input dpad keyevent KEYCODE_DPAD_DOWN ;;
        *) log "cannot read the launcher: $next" ;;
        esac
        sleep 1
    done
    log "focus did not reach the tile; focused: $(dump | ui focused)"
    return 1
}

# --- One build, from install to its last start ---

# run <build> <apk> <text its first screen shows> <text it must not show>
run() {
    local build=$1 apk=$2 first=$3 absent=$4 at x y pid seen
    log "=== $build build on a $form ==="
    adb shell am force-stop "$pkg" >/dev/null 2>&1
    adb uninstall "$pkg" >/dev/null 2>&1 || true
    adb logcat -b crash -c || true
    seen=$(adb install "$apk" 2>&1 | tr -d '\r' | tail -1)
    check "$build" "installs" "Success" "$seen"
    [ "$seen" = Success ] || return 1

    check "$build" "phone launcher entries (LAUNCHER)" "$main" "$(entries LAUNCHER)"
    check "$build" "TV launcher entries (LEANBACK_LAUNCHER)" "$main" "$(entries LEANBACK_LAUNCHER)"
    check "$build" "every activity that answers MAIN" "$main" "$(entries '')"
    check "$build" "the system starts for LAUNCHER" "$main" "$(resolved LAUNCHER)"
    check "$build" "the system starts for LEANBACK_LAUNCHER" "$main" "$(resolved LEANBACK_LAUNCHER)"
    check "$build" "the system starts for INFO (Open in settings)" "$main" "$(resolved INFO)"

    if [ "$form" = phone ]; then
        at=$(phone_find_icon)
        check "$build" "the app drawer shows the icon" "0" "$?"
        shot "phone-$build-app-drawer"
        check "$build" "icons named $label in the drawer" "1" "$(ui count "$label" <"$out/ui/phone-$build-app-drawer.xml")"
        check "$build" "icons named Leaks in the drawer" "0" "$(ui count Leaks <"$out/ui/phone-$build-app-drawer.xml")"
        if [ -n "$at" ]; then
            read -r x y _ <<<"$at"
            adb shell input tap "$x" "$y"
        fi
    else
        tv_show_apps
        tv_focus_tile
        check "$build" "the remote reaches the tile" "0" "$?"
        shot "tv-$build-apps"
        check "$build" "tiles named $label" "1" "$(ui count "$label" <"$out/ui/tv-$build-apps.xml")"
        check "$build" "tiles named Leaks" "0" "$(ui count Leaks <"$out/ui/tv-$build-apps.xml")"
        adb shell input dpad keyevent KEYCODE_DPAD_CENTER
    fi
    wait_resumed "$main" 30
    check "$build" "the launcher's entry opens MainActivity" "$main" "$(resumed)"
    wait_for "$first" 40
    check "$build" "its first screen shows: $first" "0" "$?"
    shot "$form-$build-first-screen"
    check "$build" "its first screen does not show: $absent" "0" "$(grep -cF -- "$absent" "$out/ui/$form-$build-first-screen.xml")"

    # Home, then the launcher's own intent again: the running activity comes back, no second one.
    pid=$(app_pid)
    go_home
    adb shell am start -W -a android.intent.action.MAIN -c "android.intent.category.$own" \
        -f 0x10200000 -n "$main" >/dev/null
    wait_resumed "$main" 20
    check "$build" "a second start returns to MainActivity" "$main" "$(resumed)"
    check "$build" "MainActivity records after the second start" "1" "$(instances)"
    check "$build" "the second start keeps the running process" "$pid" "$(app_pid)"

    local category
    for category in LAUNCHER LEANBACK_LAUNCHER; do
        adb shell am force-stop "$pkg"
        sleep 1
        adb shell monkey -p "$pkg" -c "android.intent.category.$category" --pct-syskeys 0 1 \
            >"$out/monkey-$build-$category.log" 2>&1
        wait_resumed "$main" 30
        check "$build" "a cold start through $category" "$main" "$(resumed)"
    done
    wait_for "$first" 40
    check "$build" "the cold start shows: $first" "0" "$?"

    adb logcat -d -b crash >"$out/crash-$build.log" 2>/dev/null || true
    adb logcat -d -t 3000 >"$out/logcat-$build.log" 2>/dev/null || true
    check "$build" "crashes of the app" "0" "$(grep -cF "$pkg" "$out/crash-$build.log")"
}

# --- Device setup: keep the display awake ---
adb wait-for-device
adb shell settings put secure screensaver_enabled 0 || true
adb shell settings put system screen_off_timeout 2147483647 || true
adb shell svc power stayon true || true
log "display: $(display_size), $(adb shell wm density | tr -d '\r')"
log "device: $(adb shell getprop ro.product.model | tr -d '\r'), API $(adb shell getprop ro.build.version.sdk | tr -d '\r')"
log "launcher: $(adb shell cmd package resolve-activity --components -a android.intent.action.MAIN -c android.intent.category.HOME | tr -d '\r' | paste -sd' ' -)"
go_home
shot "$form-launcher-before-install"

# The debug build asks for a password (its form is for tests and the showcase); the release
# build never does: it pairs, and says so in words that depend on the device.
if [ "$form" = phone ]; then pairing="Bu cihaz hazırlanıyor"; else pairing="Bu TV hazırlanıyor"; fi
# The category this form's own launcher starts the app with.
if [ "$form" = phone ]; then own=LAUNCHER; else own=LEANBACK_LAUNCHER; fi
run debug "$debug_apk" 'text="Kullanıcı adı"' "$pairing"
run release "$release_apk" "$pairing" 'class="android.widget.EditText"'

# --- The launcher with the release build in it, for docs/screenshots/launcher ---
adb shell am force-stop "$pkg"
if [ "$form" = phone ]; then
    phone_place_on_home
    check release "the icon can be placed on the home screen" "0" "$?"
    go_home
    shot phone-home
    phone_find_icon >/dev/null
    shot phone-app-drawer
else
    go_home
    shot tv-home
    tv_show_apps
    tv_focus_tile
    shot tv-apps
fi
go_home

log "$(wc -l <"$results") checks, $failures failed"
[ "$failures" = 0 ]
