#!/usr/bin/env bash
# The release build's mandatory update, end to end on an emulator, against a stand-in for
# GitHub's releases (fake_github.py).
#
#   tools/ota-check/run.sh <out-dir> <files-dir> <ui.py>
#
# <files-dir> holds what the workflow built and made: installed.apk (0.2.0, versionCode 2),
# update.apk (0.2.1, versionCode 3, the same key), foreign.apk (update.apk signed with another
# key), the manifests (update.json and foreign.json for those two; lying.json, which names the
# release key's certificate over foreign.apk; later.json, for a v0.2.2) and the stand-in's
# certificates (make-certs.sh). RELEASE_CERT is the certificate the release key must have,
# APKSIGNER the build tools' apksigner. The emulator must let adb run as root (a Google APIs
# image): device-setup.sh points GitHub's names at the stand-in there and makes its CA a system
# CA.
#
# Every scenario starts the app as its viewer does, presses only the remote's keys, and reads
# the screen as uiautomator sees it; the stand-in logs every request the app makes.
# <out-dir>/results.tsv lists every check: "ok", "noted: ..." for what is reported and decides
# nothing, or what was found instead. Screenshots and UI dumps are beside it. Exit status 1
# when a check failed.
set -uo pipefail

mkdir -p "$1"
out=$(cd "$1" && pwd)
files=$(cd "$2" && pwd)
uipy=$3
here=$(cd "$(dirname "$0")" && pwd)
repo=yigitsozbir-alt/zumros-tv
results=$out/results.tsv
state=$out/stand-in-state.json
serverlog=$out/stand-in.log
release_cert=${RELEASE_CERT:?RELEASE_CERT is not set}
apksigner=${APKSIGNER:?APKSIGNER is not set}
marker_text="kept since 0.2.0"
mkdir -p "$out/ui"
: >"$results"
: >"$serverlog"
# shellcheck source=tools/ota-check/lib.sh
. "$here/lib.sh"
marker=/data/data/$pkg/ota-check-marker

# --- The stand-in -------------------------------------------------------------------------

set_state() { # set_state <release> [apk] [rate]
    printf '{"release": "%s", "apk": "%s", "rate": %s}\n' "$1" "${2:-ok}" "${3:-0}" >"$state.tmp"
    mv "$state.tmp" "$state"
    log "stand-in: release=$1 apk=${2:-ok} rate=${3:-0}"
}

curl_stand_in() { # GitHub's names reach the stand-in, trusting its CA only
    curl -sS --noproxy '*' --cacert "$files/ca.pem" --max-time 20 \
        --resolve api.github.com:443:127.0.0.1 --resolve github.com:443:127.0.0.1 \
        --resolve release-assets.githubusercontent.com:443:127.0.0.1 "$@"
}

start_stand_in() {
    # shellcheck disable=SC2024 # the log is the runner's own file, opened by the runner's shell
    sudo -n python3 -I "$here/fake_github.py" 443 "$files/server-chain.pem" "$files/server.key" \
        "$files" "$state" "$serverlog" >>"$out/stand-in-errors.log" 2>&1 &
    local try
    for try in $(seq 1 40); do
        [ "$(curl_stand_in -o /dev/null -w '%{http_code}' https://api.github.com/ota-check/ready 2>/dev/null)" = 404 ] && return 0
        sleep 0.5
    done
    return 1
}

stop_stand_in() {
    sudo -n pkill -f "fake_github.py 443" || true
    local try
    for try in $(seq 1 20); do
        curl_stand_in -o /dev/null --max-time 2 https://api.github.com/ota-check/ready 2>/dev/null || return 0
        sleep 0.5
    done
}

checks() { grep -cF "api.github.com GET /repos/$repo/releases/latest" "$serverlog"; }
download_tries() { grep -cE "^[0-9:]+ github.com GET /$repo/releases/download/[^/]+/app-release.apk" "$serverlog"; }
downloads() { grep -cE "release-assets.githubusercontent.com GET /github-production-release-asset/1/[^/]+/app-release.apk" "$serverlog"; }
manifests() { grep -cE "release-assets.githubusercontent.com GET /github-production-release-asset/1/[^/]+/update.json" "$serverlog"; }
ask_pattern="api.github.com GET /repos/$repo/releases/latest"
package_pattern="^[0-9:]+ github.com GET /$repo/releases/download/[^/]+/app-release.apk"

# first_request <line> <extended regex>: where the first matching request after line <line> of
# the stand-in's log is, counted from there; nothing when there is none.
first_request() { tail -n +"$(($1 + 1))" "$serverlog" | grep -nE "$2" | head -1 | cut -d: -f1; }

# Seconds since the stand-in answered the app's last request for the latest release.
since_ask() {
    local at asked now
    at=$(grep -F "$ask_pattern" "$serverlog" | tail -1 | cut -d' ' -f1)
    [ -n "$at" ] || { echo 999999; return; }
    asked=$(date -d "$at" +%s) now=$(date +%s)
    ((asked > now)) && asked=$((asked - 86400))
    echo $((now - asked))
}

wait_gap() { # wait_gap <seconds>: until that long has passed since the app last asked for the release
    local left
    left=$(($1 - $(since_ask)))
    ((left > 0)) && sleep "$left"
    return 0
}

wait_count() { # wait_count <counter> <more-than> [seconds]
    local end=$((SECONDS + ${3:-30}))
    while ((SECONDS < end)); do
        (($($1) > $2)) && return 0
        sleep 1
    done
    return 1
}

# The stand-in answers as GitHub would, before the app is asked to believe it.
self_test() {
    local s="0 stand-in" latest=https://api.github.com/repos/$repo/releases/latest got
    set_state none
    expect "$s" "no release: 404" 404 "$(curl_stand_in -o /dev/null -w '%{http_code}' "$latest")"
    set_state down
    expect "$s" "busy: 503" 503 "$(curl_stand_in -o /dev/null -w '%{http_code}' "$latest")"
    set_state good
    got=$(curl_stand_in "$latest" | python3 -I -c 'import json, sys; print(json.load(sys.stdin)["tag_name"])')
    expect "$s" "good: the latest release is v0.2.1" v0.2.1 "$got"
    curl_stand_in -L -o "$out/.m.json" "https://github.com/$repo/releases/download/v0.2.1/update.json"
    expect "$s" "good: the manifest, through GitHub's redirect" "$(sha256sum <"$files/update.json")" "$(sha256sum <"$out/.m.json")"
    curl_stand_in -L -o "$out/.a.apk" "https://github.com/$repo/releases/download/v0.2.1/app-release.apk"
    expect "$s" "good: the package, through GitHub's redirect" "$(sha256sum <"$files/update.apk")" "$(sha256sum <"$out/.a.apk")"
    rm -f "$out/.m.json" "$out/.a.apk"
    set_state none
    expect "$s" "withdrawn: the package's address answers 404" 404 \
        "$(curl_stand_in -L -o /dev/null -w '%{http_code}' "https://github.com/$repo/releases/download/v0.2.1/app-release.apk")"
}

# --- The device ---------------------------------------------------------------------------

update_dir_files() { adb shell "ls -A /data/data/$pkg/cache/updates 2>/dev/null" | tr -d '\r' | paste -sd' ' -; }

# The app's own files, but its caches, which Android and the app may empty at any time.
data_files() {
    adb shell "cd /data/data/$pkg && find . -type f" | tr -d '\r' | grep -vE '^\./(cache|code_cache)/' | sort
}

write_marker() {
    adb shell "echo '$marker_text' > $marker && chown \$(stat -c %u:%g /data/data/$pkg) $marker && chmod 600 $marker && restorecon $marker"
}

read_marker() { adb shell "cat $marker 2>/dev/null" | tr -d '\r'; }

device_time() { adb shell date +%s | tr -d '\r'; }

set_device_time() { # set_device_time <seconds since 1970>
    adb shell "date @$1" >/dev/null 2>&1
    local now
    now=$(device_time)
    if ((now < $1 - 5 || now > $1 + 60)); then
        adb shell cmd alarm set-time "$(($1 * 1000))" >/dev/null 2>&1
    fi
}

resolved_ip() { adb shell ping -c 1 -W 2 "$1" 2>&1 | tr -d '\r' | grep -oE '\(([0-9]+\.){3}[0-9]+\)' | head -1 | tr -d '()'; }

wait_away() { # wait_away [seconds]: until the app is no longer in front
    local end=$((SECONDS + ${1:-15}))
    while ((SECONDS < end)); do
        resumed | grep -qF "$main" || return 0
        sleep 1
    done
    return 1
}

expect_update() { # expect_update <scenario> <check> <title>
    local found
    found=$(screen_state)
    if [ "$found" = "update: $3" ]; then record "$1" "$2" ok; else record "$1" "$2" "FAILED: expected [update: $3], found [$found]"; fi
}

expect_focus() { # expect_focus <scenario> <check> <label>
    local found
    found=$(focused)
    if grep -qF -- "$3" <<<"$found"; then record "$1" "$2" ok; else record "$1" "$2" "FAILED: focused [$found]"; fi
}

# A system dialog that is not the app's (System UI not responding, on a slow emulator).
dismiss_system_dialog() {
    local xml texts at label
    xml=$(dump) || return 0
    texts=$(ui texts <<<"$xml")
    grep -qE "isn.t responding" <<<"$texts" || return 0
    log "dismissing: $(head -2 <<<"$texts" | paste -sd'|' -)"
    for label in Wait OK; do
        if at=$(ui find "$label" <<<"$xml"); then
            read -r x y _ <<<"$at"
            adb shell input tap "$x" "$y"
            sleep 1
            return 0
        fi
    done
}

setup_device() { # setup_device <scenario>
    local s=$1 try said
    adb root >/dev/null 2>&1
    sleep 3
    adb wait-for-device
    for try in $(seq 1 30); do
        [ "$(adb shell id -u 2>/dev/null | tr -d '\r')" = 0 ] && break
        sleep 1
    done
    expect "$s" "adb runs as root on this image" 0 "$(adb shell id -u | tr -d '\r')"
    wake
    adb shell mkdir -p /data/local/tmp/ota
    printf '%s\n' "127.0.0.1 localhost" "::1 ip6-localhost" "10.0.2.2 api.github.com" "10.0.2.2 github.com" \
        "10.0.2.2 release-assets.githubusercontent.com" "10.0.2.2 objects.githubusercontent.com" >"$out/hosts"
    adb push "$out/hosts" /data/local/tmp/ota/hosts >/dev/null
    adb push "$files/ca.pem" /data/local/tmp/ota/ca.pem >/dev/null
    adb push "$here/device-setup.sh" /data/local/tmp/ota/device-setup.sh >/dev/null
    said=$(adb shell sh /data/local/tmp/ota/device-setup.sh "$(cat "$files/ca.hash")" 2>&1 | tr -d '\r')
    printf '%s\n' "$said" | tee -a "$out/device-setup.log"
    expect "$s" "GitHub's names lead to the stand-in" 10.0.2.2 "$(resolved_ip api.github.com)"
    if grep -q "the test CA among them" <<<"$said"; then
        record "$s" "the stand-in's CA is a system CA for apps started from now on" ok
    else
        record "$s" "the stand-in's CA is a system CA for apps started from now on" "FAILED: see device-setup.log"
    fi
}

# --- Scenarios ----------------------------------------------------------------------------

s0_setup() {
    local s="0 setup" now setting installer
    adb shell settings put global package_verifier_enable 0
    adb shell settings put global verifier_verify_adb_installs 0
    adb shell settings put global auto_time 0
    adb shell svc power stayon true
    adb shell settings put system screen_off_timeout 1800000
    setup_device "$s"
    now=$(date +%s)
    set_device_time "$now"
    record "$s" "device clock against the runner's" "noted: $(($(device_time) - now)) s"
    adb install -r "$files/installed.apk" >"$out/install.log" 2>&1
    expect "$s" "0.2.0 installed (versionCode)" 2 "$(version_code)"
    expect "$s" "0.2.0 installed (versionName)" 0.2.0 "$(version_name)"
    expect "$s" "0.2.0 is signed with the release key" "$release_cert" "$(installed_cert)"
    record "$s" "installing unknown apps, for the app at first" "noted: $(adb shell appops get "$pkg" REQUEST_INSTALL_PACKAGES | tr -d '\r')"
    setting=$(resolve_activity -a android.settings.MANAGE_UNKNOWN_APP_SOURCES -d "package:$pkg")
    record "$s" "this image's setting for installing unknown apps" "noted: $setting: $(launch_facts "$setting")"
    installer=$(resolve_activity -a android.intent.action.VIEW -t application/vnd.android.package-archive \
        -d "content://$pkg.fileprovider/updates/zumros-3.apk")
    record "$s" "this image's installer" "noted: $installer: $(launch_facts "$installer")"
}

s1_no_release() {
    local s="1 no release" before
    set_state none
    before=$(checks)
    fresh_launch
    verdict "$s" "the app opens on its own screen" wait_own 90
    verdict "$s" "the app asks GitHub for the latest release" wait_count checks "$before" 30
    sleep 6
    expect_app "$s" "404: no update screen"
    shot s1-no-release
    write_marker
    expect "$s" "a file of the viewer's is put in the app's data" "$marker_text" "$(read_marker)"
    data_files >"$out/data-before-update.txt"
    record "$s" "the app's data before any update" "noted: $(wc -l <"$out/data-before-update.txt") files"
}

s2_unreachable() {
    local s="2 GitHub unreachable" before
    set_state down
    before=$(checks)
    fresh_launch
    verdict "$s" "busy (503): the app opens on its own screen" wait_own 60
    verdict "$s" "busy (503): the app asked" wait_count checks "$before" 30
    sleep 6
    expect_app "$s" "busy (503): no update screen"
    shot s2-busy
    stop_stand_in
    fresh_launch
    verdict "$s" "no answer at all: the app opens on its own screen" wait_own 60
    sleep 15
    expect_app "$s" "no answer at all: no update screen"
    shot s2-no-answer
    start_stand_in || record "$s" "the stand-in starts again" "FAILED"
}

s3_network_back() {
    local s="3 network back" before back
    set_state good
    airplane on
    before=$(checks)
    fresh_launch
    verdict "$s" "offline: the app opens on its own screen" wait_own 60
    sleep 10
    expect_app "$s" "offline: no update screen"
    expect "$s" "offline: no request reached GitHub" "$before" "$(checks)"
    shot s3-offline
    airplane off
    back=$SECONDS
    verdict "$s" "the network returns: the update is found and put in front" wait_text "Yeni sürüm hazır" 120
    record "$s" "from the network's return to the update in front" "noted: $((SECONDS - back)) s"
    record "$s" "requests once the network returned" "noted: $(($(checks) - before))"
    shot s3-online
}

s4_mandatory() {
    local s="4 mandatory screen" before pid texts k gap
    set_state good
    fresh_launch
    if ! wait_text "Yeni sürüm hazır" 60; then
        record "$s" "the update screen appears" "FAILED: found [$(screen_state)]"
        shot s4-missing
        return 1
    fi
    record "$s" "the update screen appears" ok
    texts=$(screen_texts)
    printf '%s\n' "$texts" >"$out/s4-texts.txt"
    verdict "$s" "it names both versions" grep -qF "Yüklü sürüm 0.2.0 · Yeni sürüm 0.2.1" <<<"$texts"
    verdict "$s" "its one button is GÜNCELLE" grep -qxF "GÜNCELLE" <<<"$texts"
    verdict "$s" "the app behind it is not read out" bash -c '! grep -qE "hazırlanıyor|İnternet bağlantısı yok" <<<"$1"' _ "$texts"
    expect_focus "$s" "focus is on GÜNCELLE" "GÜNCELLE"
    shot s4-offered
    for k in UP DOWN LEFT RIGHT UP LEFT; do key "KEYCODE_DPAD_$k"; done
    expect_focus "$s" "after up, down, left and right, focus is still on GÜNCELLE" "GÜNCELLE"
    expect_update "$s" "after them the update is still in front" "Yeni sürüm hazır"
    pid=$(app_pid)
    key KEYCODE_BACK
    verdict "$s" "Back leaves the app for the home screen" wait_away 15
    expect "$s" "Back keeps the app's process" "$pid" "$(app_pid)"
    shot s4-after-back
    # The update on screen is asked about again on every return, at most once per 15 s.
    wait_gap 17
    before=$(checks)
    launch
    verdict "$s" "reopened 15 s or more after the last check: the app asks GitHub again" wait_count checks "$before" 20
    verdict "$s" "the release still stands: the update is in front again" wait_text "Yeni sürüm hazır" 20
    expect_focus "$s" "focus is on GÜNCELLE again" "GÜNCELLE"
    shot s4-reopened
    key KEYCODE_HOME
    wait_away 15
    gap=$(since_ask)
    before=$(checks)
    launch
    sleep 4
    record "$s" "reopened at once" "noted: $gap s after the last check"
    if ((gap <= 10)); then
        expect "$s" "reopened at once: no new request" "$before" "$(checks)"
    else
        record "$s" "reopened at once: no new request" "noted: not decided, the reopen came $gap s after the check"
    fi
    expect_update "$s" "reopened at once: the update is still in front" "Yeni sürüm hazır"
    expect_focus "$s" "reopened at once: focus is on GÜNCELLE" "GÜNCELLE"
}

s5_download_failures() {
    local s="5 download failures" before started texts mark ask get
    set_state good stall
    expect_focus "$s" "GÜNCELLE has focus" "GÜNCELLE"
    started=$SECONDS
    before=$(checks)
    key KEYCODE_DPAD_CENTER
    verdict "$s" "GÜNCELLE starts the download" wait_text "Güncelleme indiriliyor" 20
    # The stand-in sends a first part and then nothing: the screen holds still on it.
    sleep 2
    shot s5-downloading
    texts=$(ui texts <"$out/ui/s5-downloading.xml" 2>/dev/null)
    verdict "$s" "the download shows how far it is, in percent" grep -qE '^%[0-9]+$' <<<"$texts"
    verdict "$s" "and in megabytes" grep -qE '^[0-9.,]+ MB / [0-9.,]+ MB$' <<<"$texts"
    record "$s" "what the download shows" "noted: $(grep -E '%|MB' <<<"$texts" | paste -sd' ' -)"
    if wait_text "Güncelleme indirilemedi" 120; then
        record "$s" "a download that stops moving fails" ok
        record "$s" "from GÜNCELLE to the failure" "noted: $((SECONDS - started)) s"
    else
        record "$s" "a download that stops moving fails" "FAILED: found [$(screen_state)]"
    fi
    expect "$s" "GÜNCELLE downloads without asking GitHub again" "$before" "$(checks)"
    expect_focus "$s" "TEKRAR DENE has focus" "TEKRAR DENE"
    expect "$s" "no file is left in the update directory" "" "$(update_dir_files)"
    shot s5-stalled
    set_state good drop
    mark=$(wc -l <"$serverlog")
    before=$(downloads)
    key KEYCODE_DPAD_CENTER
    verdict "$s" "TEKRAR DENE downloads again" wait_count downloads "$before" 30
    ask=$(first_request "$mark" "$ask_pattern")
    get=$(first_request "$mark" "$package_pattern")
    if [ -n "$ask" ] && [ -n "$get" ] && ((ask < get)); then
        record "$s" "TEKRAR DENE asks GitHub for the release before it downloads" ok
    else
        record "$s" "TEKRAR DENE asks GitHub for the release before it downloads" "FAILED: request [${ask:-none}], package [${get:-none}]"
    fi
    sleep 4
    expect_update "$s" "a connection that breaks fails the download" "Güncelleme indirilemedi"
    expect_focus "$s" "TEKRAR DENE has focus again" "TEKRAR DENE"
    expect "$s" "no file is left in the update directory, again" "" "$(update_dir_files)"
    shot s5-dropped
}

s6_withdrawn() {
    local s="6 withdrawn release" before tries round gap
    # (a) The download of 5 failed, and GitHub does not answer: TEKRAR DENE says so and
    # downloads nothing; the app stays closed.
    set_state down
    before=$(checks) tries=$(download_tries)
    key KEYCODE_DPAD_CENTER
    verdict "$s" "unreachable: TEKRAR DENE asks GitHub" wait_count checks "$before" 20
    verdict "$s" "unreachable: Sürüm bilgisi alınamadı" wait_text "Sürüm bilgisi alınamadı" 20
    expect_focus "$s" "unreachable: TEKRAR DENE has focus" "TEKRAR DENE"
    verdict "$s" "unreachable: no way past the update" bash -c '! grep -qF "Şimdilik devam et" <<<"$1"' _ "$(screen_texts)"
    expect "$s" "unreachable: nothing is downloaded" "$tries" "$(download_tries)"
    shot s6-unreachable
    before=$(checks)
    key KEYCODE_DPAD_CENTER
    verdict "$s" "unreachable, pressed again: TEKRAR DENE asks GitHub again" wait_count checks "$before" 20
    sleep 3
    expect_update "$s" "unreachable, pressed again: the app stays closed" "Sürüm bilgisi alınamadı"
    # (b) The owner withdraws the release: TEKRAR DENE opens the app.
    set_state none
    before=$(checks)
    key KEYCODE_DPAD_CENTER
    verdict "$s" "withdrawn: TEKRAR DENE asks GitHub" wait_count checks "$before" 20
    verdict "$s" "withdrawn: the app opens on its own screen" wait_own 30
    sleep 4
    expect_app "$s" "withdrawn: still no update screen 4 s later"
    expect "$s" "withdrawn: nothing is downloaded" "$tries" "$(download_tries)"
    expect "$s" "withdrawn: no file is left in the update directory" "" "$(update_dir_files)"
    shot s6-withdrawn-opened
    # (c) Home and back at once: the app stays open and asks nothing within the hour.
    key KEYCODE_HOME
    wait_away 15
    before=$(checks)
    launch
    sleep 5
    expect_app "$s" "reopened at once: the app's own screen"
    expect "$s" "reopened at once: no new request" "$before" "$(checks)"
    shot s6-reopened-at-once
    # (d) A new process, as a restart of the TV or of the app gives.
    before=$(checks)
    fresh_launch
    verdict "$s" "restarted: the app asks GitHub again" wait_count checks "$before" 30
    verdict "$s" "restarted: the app opens on its own screen" wait_own 40
    sleep 5
    expect_app "$s" "restarted: still no update screen 5 s later"
    shot s6-restarted
    # (e) Published, in front, withdrawn, restarted: three times over.
    for round in 1 2 3; do
        set_state good
        fresh_launch
        if ! wait_text "Yeni sürüm hazır" 60; then
            record "$s" "round $round: the update is in front" "FAILED: found [$(screen_state)]"
            continue
        fi
        set_state none
        before=$(checks)
        fresh_launch
        if wait_count checks "$before" 30 && wait_own 40; then
            sleep 4
            expect_app "$s" "round $round: withdrawn and restarted, the app opens normally"
        else
            record "$s" "round $round: withdrawn and restarted, the app opens normally" "FAILED: found [$(screen_state)]"
        fi
    done
    # (f) Withdrawn while the update is on screen, then GÜNCELLE: the download fails, and
    # TEKRAR DENE finds no release and opens the app.
    set_state good
    fresh_launch
    if wait_text "Yeni sürüm hazır" 60; then
        set_state none
        key KEYCODE_DPAD_CENTER
        verdict "$s" "GÜNCELLE after the withdrawal: the download fails" wait_text "Güncelleme indirilemedi" 60
        before=$(checks) tries=$(download_tries)
        key KEYCODE_DPAD_CENTER
        verdict "$s" "then TEKRAR DENE asks GitHub" wait_count checks "$before" 20
        verdict "$s" "then the app opens on its own screen" wait_own 30
        expect "$s" "then nothing more is downloaded" "$tries" "$(download_tries)"
        shot s6-update-pressed-after-withdrawal
    else
        record "$s" "GÜNCELLE after the withdrawal: the update is in front" "FAILED: found [$(screen_state)]"
    fi
    # (g) Withdrawn while the update is on screen; the viewer leaves and comes back.
    set_state good
    fresh_launch
    if ! wait_text "Yeni sürüm hazır" 60; then
        record "$s" "return after the withdrawal: the update is in front" "FAILED: found [$(screen_state)]"
        return 1
    fi
    set_state none
    key KEYCODE_HOME
    wait_away 15
    gap=$(since_ask)
    before=$(checks)
    launch
    sleep 4
    record "$s" "back at once, $gap s after the last check" "noted: $(screen_state); requests: $(($(checks) - before))"
    key KEYCODE_HOME
    wait_away 15
    wait_gap 17
    before=$(checks)
    launch
    verdict "$s" "back 15 s or more after the last check: the app asks GitHub" wait_count checks "$before" 20
    verdict "$s" "back 15 s or more after the last check: the app opens on its own screen" wait_own 30
    sleep 4
    expect_app "$s" "back 15 s or more after the last check: still no update screen 4 s later"
    shot s6-withdrawn-on-return
}

s7_other_key() {
    local s="7 another signing key" before tries read state
    # (a) A release whose manifest names another key's certificate is no update for this app.
    set_state foreign
    before=$(checks) tries=$(download_tries) read=$(manifests)
    fresh_launch
    verdict "$s" "its manifest names another key: the app asks GitHub" wait_count checks "$before" 30
    verdict "$s" "its manifest names another key: the app reads the manifest" wait_count manifests "$read" 30
    verdict "$s" "its manifest names another key: the app opens on its own screen" wait_own 40
    sleep 5
    expect_app "$s" "its manifest names another key: no update is offered, 5 s later"
    expect "$s" "its manifest names another key: its package is not downloaded" "$tries" "$(download_tries)"
    shot s7-not-offered
    # (b) A manifest that names the release key, over a package signed with another: offered,
    # refused once downloaded, and then the app opens without downloading it again.
    set_state lying
    fresh_launch
    if ! wait_text "Yeni sürüm hazır" 60; then
        record "$s" "a manifest that names the release key is offered" "FAILED: found [$(screen_state)]"
        return 1
    fi
    record "$s" "a manifest that names the release key is offered" ok
    tries=$(download_tries)
    key KEYCODE_DPAD_CENTER
    if wait_text "Güncelleme doğrulanamadı" 120; then
        record "$s" "its package is refused when it is verified" ok
    else
        record "$s" "its package is refused when it is verified" "FAILED: found [$(screen_state)]"
    fi
    expect "$s" "its package was downloaded once" $((tries + 1)) "$(download_tries)"
    expect_focus "$s" "TEKRAR DENE has focus" "TEKRAR DENE"
    expect "$s" "the refused package is deleted" "" "$(update_dir_files)"
    expect "$s" "nothing was installed (versionCode)" 2 "$(version_code)"
    expect "$s" "nothing was installed (certificate)" "$release_cert" "$(installed_cert)"
    shot s7-refused
    before=$(checks) tries=$(download_tries)
    key KEYCODE_DPAD_CENTER
    verdict "$s" "TEKRAR DENE asks GitHub" wait_count checks "$before" 20
    verdict "$s" "the same release still published: the app opens on its own screen" wait_own 30
    sleep 4
    expect_app "$s" "the same release still published: still no update screen 4 s later"
    expect "$s" "the refused package is not downloaded again" "$tries" "$(download_tries)"
    shot s7-opened
    # The refusal is kept for the session: a new process offers that release again.
    fresh_launch
    if wait_text "Yeni sürüm hazır" 40; then state="offered again"; else state=$(screen_state); fi
    record "$s" "restarted with that release still published" "noted: $state"
    set_state none
}

s8_installed() {
    local s="8 update installed" before mode end lost tries
    # Slow enough to see the bar move; a screen whose percent keeps changing is never idle for
    # uiautomator, so the download is photographed only.
    set_state good ok 600000
    fresh_launch
    if ! wait_text "Yeni sürüm hazır" 60; then
        record "$s" "the update is in front" "FAILED: found [$(screen_state)]"
        return 1
    fi
    key KEYCODE_DPAD_CENTER
    sleep 3
    snap s8-downloading
    # The verified package goes to Android: first its setting that lets this app install.
    if wait_resumed 'com\.android\.settings/' 120; then
        record "$s" "Android's setting for installing unknown apps opens" "ok"
        record "$s" "the setting" "noted: $(resumed)"
    else
        record "$s" "Android's setting for installing unknown apps opens" "FAILED: in front [$(resumed)], [$(screen_state)]"
        shot s8-no-setting
        return 1
    fi
    shot s8-permission-setting
    key KEYCODE_BACK
    verdict "$s" "back without allowing: Kurulum izni verilmedi" wait_text "Kurulum izni verilmedi" 20
    expect_focus "$s" "TEKRAR DENE has focus" "TEKRAR DENE"
    shot s8-permission-refused
    key KEYCODE_DPAD_CENTER
    verdict "$s" "TEKRAR DENE opens the setting again" wait_resumed 'com\.android\.settings/' 60
    sleep 2
    press_label "Allow from this source" || true
    sleep 1
    mode=$(adb shell appops get "$pkg" REQUEST_INSTALL_PACKAGES | tr -d '\r')
    # This image's Settings are a phone's, not a TV's: tv.sh tries the TV's own with the remote.
    if grep -q allow <<<"$mode"; then
        record "$s" "allowed with the remote in this image's Settings" "noted: yes"
    else
        record "$s" "allowed with the remote in this image's Settings" "noted: no [$mode]; allowed through adb instead, to go on"
        adb shell appops set "$pkg" REQUEST_INSTALL_PACKAGES allow
    fi
    shot s8-permission-allowed
    key KEYCODE_BACK
    if wait_resumed 'packageinstaller' 60; then
        record "$s" "allowed: Android's installer opens with the update" ok
    else
        record "$s" "allowed: Android's installer opens with the update" "FAILED: in front [$(resumed)], [$(screen_state)]"
        shot s8-no-installer
        return 1
    fi
    sleep 2
    shot s8-installer
    record "$s" "the installer asks" "noted: $(ui texts <"$out/ui/s8-installer.xml" 2>/dev/null | head -6 | paste -sd'|' -)"
    press_label Cancel CANCEL || key KEYCODE_BACK
    verdict "$s" "cancelled in the installer: Kurulum tamamlanmadı" wait_text "Kurulum tamamlanmadı" 20
    expect "$s" "cancelled: 0.2.0 is still installed" 2 "$(version_code)"
    expect_focus "$s" "TEKRAR DENE has focus" "TEKRAR DENE"
    shot s8-not-installed
    tries=$(download_tries)
    key KEYCODE_DPAD_CENTER
    verdict "$s" "TEKRAR DENE opens the installer again" wait_resumed 'packageinstaller' 60
    expect "$s" "with the package already verified: no second download" "$tries" "$(download_tries)"
    sleep 2
    press_label Update UPDATE Install INSTALL || record "$s" "the installer's update button" "FAILED: not found"
    end=$((SECONDS + 180))
    while ((SECONDS < end)); do
        [ "$(version_code)" = 3 ] && break
        sleep 2
    done
    expect "$s" "Android installed 0.2.1 (versionCode)" 3 "$(version_code)"
    expect "$s" "Android installed 0.2.1 (versionName)" 0.2.1 "$(version_name)"
    expect "$s" "0.2.1 is signed with the same release key" "$release_cert" "$(installed_cert)"
    before=$(checks)
    sleep 3
    shot s8-installed
    record "$s" "the installer afterwards" "noted: $(ui texts <"$out/ui/s8-installed.xml" 2>/dev/null | head -6 | paste -sd'|' -)"
    press_label Done DONE || key KEYCODE_BACK
    sleep 2
    launch
    verdict "$s" "0.2.1 starts and asks GitHub" wait_count checks "$before" 40
    verdict "$s" "0.2.1 opens on its own screen" wait_own 40
    sleep 5
    expect_app "$s" "the release it came from no longer puts an update in front"
    expect "$s" "the update directory is emptied at the next start" "" "$(update_dir_files)"
    expect "$s" "the viewer's file is kept" "$marker_text" "$(read_marker)"
    data_files >"$out/data-after-update.txt"
    lost=$(comm -23 "$out/data-before-update.txt" "$out/data-after-update.txt" | paste -sd' ' -)
    expect "$s" "every file of the app's data from before the update is still there" "" "$lost"
    shot s8-after-update
}

s9_restart() {
    local s="9 restart of the device" before
    set_state later
    fresh_launch
    if ! wait_text "Yeni sürüm hazır" 60; then
        record "$s" "a later release is in front of 0.2.1" "FAILED: found [$(screen_state)]"
        return 1
    fi
    verdict "$s" "a later release is in front of 0.2.1" grep -qF "Yüklü sürüm 0.2.1 · Yeni sürüm 0.2.2" <<<"$(screen_texts)"
    shot s9-in-front
    set_state none
    expect "$s" "the app did not crash before the restart" 0 "$(app_crashes)"
    adb logcat -d -v time >"$out/logcat-before-restart.txt" 2>/dev/null
    adb reboot
    if ! boot_wait 900; then
        record "$s" "the emulator restarts" "FAILED"
        return 1
    fi
    record "$s" "the emulator restarts" ok
    sleep 20
    wake
    record "$s" "after the restart, api.github.com is GitHub's own again" "noted: $(resolved_ip api.github.com)"
    before=$(checks)
    launch
    verdict "$s" "after the restart: the app opens on its own screen" wait_own 120
    sleep 20
    expect_app "$s" "after the restart: no update screen 20 s later"
    expect "$s" "after the restart: nothing asked the stand-in" "$before" "$(checks)"
    shot s9-after-restart
}

# --- Run ----------------------------------------------------------------------------------

log "the stand-in"
start_stand_in || { record "0 stand-in" "the stand-in starts" "FAILED: see stand-in-errors.log"; exit 1; }
self_test
for scenario in s0_setup s1_no_release s2_unreachable s3_network_back s4_mandatory s5_download_failures \
    s6_withdrawn s7_other_key s8_installed s9_restart; do
    log "=== $scenario"
    dismiss_system_dialog
    "$scenario" || log "$scenario stopped early"
done
expect "end" "the app did not crash" 0 "$(app_crashes)"
adb logcat -d -v time >"$out/logcat.txt" 2>/dev/null
stop_stand_in
log "$(wc -l <"$results") checks, $failures failed"
exit $((failures > 0 ? 1 : 0))
