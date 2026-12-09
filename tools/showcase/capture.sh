#!/usr/bin/env bash
# Captures the UI showcase by driving ZUMROS TV with remote-control key events, the way a
# viewer would. Screenshots come from the device's own screencap, so they show exactly what
# is on the display, video included. Nothing in the app is changed or stubbed.
#
#   tools/showcase/capture.sh <out-dir> <app.apk> [debug.apk]
#
# <app.apk> is driven through the main flow; the optional debug APK adds the debug-only
# test channels and metrics overlay. Needs adb with one emulator or device, and
# tools/showcase/serve.py reachable from it at $SHOWCASE_SERVER (default
# http://10.0.2.2:8080, the emulator's address for its host). Each shot is listed in
# <out-dir>/manifest.tsv as file, title, and "ok" or the reason its state wasn't confirmed.
set -uo pipefail

out=$1
apk=$2
debug_apk=${3:-}
server=${SHOWCASE_SERVER:-http://10.0.2.2:8080}
pkg=tv.zumros.app
activity=$pkg/.MainActivity
manifest=$out/manifest.tsv
problems=0

mkdir -p "$out/ui"
: >"$manifest"

log() { echo "[showcase] $*"; }

# Current UI hierarchy of the focused window, as uiautomator sees it (text, focus); empty on
# failure. The old file is removed first, so a failed dump can't return a stale state.
dump() {
    adb exec-out 'f=/sdcard/showcase-ui.xml; rm -f $f; uiautomator dump $f >/dev/null 2>&1; cat $f 2>/dev/null'
}

on_screen() { dump | grep -qF -- "$1"; }

# wait_for <fixed-string> [seconds]: until the UI hierarchy contains the string.
wait_for() {
    local end=$((SECONDS + ${2:-20}))
    while ((SECONDS < end)); do
        on_screen "$1" && return 0
        sleep 0.5
    done
    log "timed out waiting for: $1"
    return 1
}

# wait_gone <fixed-string> [seconds]
wait_gone() {
    local end=$((SECONDS + ${2:-20}))
    while ((SECONDS < end)); do
        on_screen "$1" || return 0
        sleep 0.5
    done
    log "still on screen: $1"
    return 1
}

# focused_on <text>: the focused node, or a node inside it, shows <text>. Compose may merge a
# button's label into the clickable node, so text and content descriptions are both checked.
focused_on() {
    dump | python3 -c '
import sys, xml.etree.ElementTree as ET
wanted = sys.argv[1]
try:
    root = ET.fromstring(sys.stdin.read())
except ET.ParseError:
    sys.exit(1)
for node in root.iter("node"):
    if node.get("focused") == "true":
        for n in node.iter("node"):
            if wanted in (n.get("text") or "") or wanted in (n.get("content-desc") or ""):
                sys.exit(0)
sys.exit(1)' "$1"
}

# True when the URL text field has focus.
field_focused() {
    dump | tr '>' '\n' | grep -F 'class="android.widget.EditText"' | grep -qF 'focused="true"'
}

# Remote-control keys. They are sent from a D-pad source, as a TV remote's are: Compose
# moves focus out of a text field only for D-pad keys, not for keyboard arrows.
key() {
    local k
    for k in "$@"; do
        adb shell input dpad keyevent "$k"
        sleep 0.5
    done
}

# True when the on-screen keyboard's window is visible.
ime_shown() {
    adb shell dumpsys window windows 2>/dev/null | awk '
        /Window #[0-9]+ Window\{[0-9a-f]+ u0 InputMethod\}/ { ime = 1; next }
        /Window #[0-9]+ Window\{/ { ime = 0 }
        ime && /isVisible=true/ { found = 1 }
        END { exit !found }'
}

log_ime() {
    log "keyboard: window $(ime_shown && echo visible || echo hidden);" \
        "$(adb shell dumpsys input_method 2>/dev/null | grep -oE '(mInputShown|mIsInputViewShown|mImeWindowVis|mShowRequested)=[^ ]*' | sort -u | tr '\n' ' ')"
}

# What the window manager knows of the keyboard's size: its window and the insets it gives the
# app. An app is told it is covered only through those insets, so a keyboard that gives none
# floats over the app without the app knowing.
log_ime_insets() {
    adb shell dumpsys window windows 2>/dev/null | awk '
        /Window #[0-9]+ Window\{[0-9a-f]+ u0 InputMethod\}/ { ime = 1; next }
        /Window #[0-9]+ Window\{/ { ime = 0 }
        ime && /mAttrs=|Requested w=|mGivenContentInsets|mGivenVisibleInsets|mTouchableInsets|touchable region|mFrame=|isVisible=/' |
        sed -E 's/^ +//' | head -12 | while IFS= read -r line; do log "keyboard window: $line"; done
    adb shell dumpsys window 2>/dev/null | grep -E 'type=ime|mType=ime|ImeInsetsSourceProvider' |
        sed -E 's/^ +//' | sort -u | head -12 | while IFS= read -r line; do log "keyboard insets: $line"; done
}

foreground() { adb shell dumpsys window 2>/dev/null | grep -E 'mCurrentFocus=' | grep -qF "$pkg/"; }

# Back on a root screen sends the app to the background, as on a real TV; bring it back.
ensure_foreground() {
    foreground && return 0
    log "ZUMROS TV left the foreground; bringing it back"
    adb shell am start -W -n "$activity" >/dev/null
    sleep 1
}

close_keyboard() {
    log_ime
    if ime_shown; then
        key KEYCODE_BACK
        ensure_foreground
    fi
}

# shot <name> <title> [state-confirmed: 0 = yes]
# The third argument is the exit status of the check that confirmed the state, or
# "after:<text>" for a state that lasts only seconds (the 4-second banner): the shot is taken
# first and then confirmed from its UI dump, because a dump waits for the UI to go idle and
# can take seconds while video plays.
shot() {
    local name=$1 title=$2 confirmed=${3:-0} status=ok
    # Let the frame after the last change reach the display; a short-lived state gets less.
    if [ "${confirmed#after:}" = "$confirmed" ]; then sleep 0.7; else sleep 0.3; fi
    adb exec-out screencap -p >"$out/$name.png"
    if ! foreground; then
        status="ZUMROS TV was not the focused window"
    elif [ "${confirmed#after:}" = "$confirmed" ] && [ "$confirmed" != 0 ]; then
        status="state not confirmed before capture"
    fi
    dump >"$out/ui/$name.xml" || true
    if [ "$status" = ok ] && [ "${confirmed#after:}" != "$confirmed" ] &&
        ! grep -qF -- "${confirmed#after:}" "$out/ui/$name.xml"; then
        status="state not confirmed after capture"
    fi
    printf '%s\t%s\t%s\n' "$name.png" "$title" "$status" >>"$manifest"
    [ "$status" = ok ] || problems=$((problems + 1))
    log "captured $name: $status"
    ensure_foreground # so one failed step doesn't spoil the rest
}

start_fresh() { # start_fresh <apk>
    adb uninstall "$pkg" >/dev/null 2>&1 || true
    adb install -r "$1" || return 1
    adb shell am start -W -n "$activity"
}

# Moves focus from the URL field to "Load playlist", closing the on-screen keyboard first.
# A remote's D-pad Down does this on a device, but Compose deliberately ignores D-pad keys
# from virtual input devices, and adb's keys come from one; so Tab, which Compose handles as
# "next", stands in for it here.
field_to_load() {
    close_keyboard
    adb shell input keyboard keyevent KEYCODE_TAB
    sleep 0.5
    focused_on "Load playlist" && return 0
    log "focus did not reach Load playlist"
    log_ime
    return 1
}

field_shows() { dump | tr '>' '\n' | grep -F 'class="android.widget.EditText"' | grep -qF -- "text=\"$1\""; }

# submit_url <url>: from the import screen, with focus anywhere below the URL field.
submit_url() {
    local tries
    for tries in 1 2 3 4; do
        field_focused && break
        key KEYCODE_DPAD_UP
    done
    field_focused || log "the URL field did not take focus"
    # Type with the on-screen keyboard closed: while it is open it takes the keys itself.
    close_keyboard
    # Injected text sometimes loses its last characters, so check it and type it again.
    for tries in 1 2 3; do
        adb shell input keyboard keyevent KEYCODE_MOVE_END
        adb shell input keyboard keyevent $(printf 'KEYCODE_DEL %.0s' $(seq 80))
        adb shell input keyboard text "$1"
        sleep 1
        field_shows "$1" && break
        log "the URL field does not show $1 (attempt $tries)"
    done
    field_to_load
    key KEYCODE_DPAD_CENTER
}

# Shows the info banner again (Left), so a shot of a playing channel includes it.
banner() { key KEYCODE_DPAD_LEFT; }

# Opens the channel list with OK. The release of that press can reach a control in the list
# that has just opened (reported in docs/ui-showcase.md). When it opens the import screen
# instead, one screenshot of that is kept, and the script goes back and tries again.
stray_release_seen=0
open_channel_list() {
    local attempt
    for attempt in 1 2 3 4 5; do
        key KEYCODE_DPAD_CENTER
        sleep 1.5
        on_screen 'text="Channels"' && return 0
        if on_screen "Import a playlist"; then
            stray_release_seen=$((stray_release_seen + 1))
            log "OK on video opened the import screen, not the channel list (attempt $attempt)"
            [ -f "$out/x1-finding-ok-opened-import.png" ] ||
                shot x1-finding-ok-opened-import "Finding: OK on video opened Change playlist instead of the channel list"
            key KEYCODE_BACK
            ensure_foreground
            wait_gone "Import a playlist" 10
        else
            log "the channel list did not open or did not stay open (attempt $attempt)"
        fi
        sleep 2
    done
    return 1
}

# --- Device setup: keep the display awake; no screensaver over the app. ---
adb wait-for-device
adb shell settings put secure screensaver_enabled 0 || true
adb shell settings put system screen_off_timeout 2147483647 || true
adb shell svc power stayon true || true
log "display: $(adb shell wm size | tr -d '\r') $(adb shell wm density | tr -d '\r')"
log "device: $(adb shell getprop ro.product.model | tr -d '\r'), API $(adb shell getprop ro.build.version.sdk | tr -d '\r')"

# --- Main flow ---
start_fresh "$apk" || { log "install failed"; exit 1; }
wait_for "Import a playlist" 60
c=$?
shot 01-first-launch-import "First launch: import screen, no playlist yet" $c

log_ime
if ime_shown; then
    close_keyboard
    shot 02-import-keyboard-closed "Import screen after closing the on-screen keyboard"
fi

field_to_load
c=$?
shot 03-import-load-focused "Import screen: focus on Load playlist" $c

submit_url "http://playlist.invalid/channels.m3u"
wait_for "Check the connection and try again." 30
c=$?
shot 04-import-error-unreachable "Import error: the playlist server can't be reached" $c

submit_url "$server/empty.m3u"
wait_for "No playable channels were found" 30
c=$?
shot 05-import-error-empty "Import error: the playlist has no channels" $c

submit_url "$server/showcase.m3u"
wait_for "Loading the playlist" 5
c=$?
shot 06-import-loading "Import: loading the playlist" $c

wait_for "Test pattern 1080p (live HLS)" 30
wait_gone "Loading channel" 20
c=$?
sleep 2
banner
shot 07-player-banner "Live channel playing, with the info banner" $c

wait_gone "Test pattern 1080p (live HLS)" 10
c=$?
shot 08-player-fullscreen "Full-screen video, no overlays" $c

open_channel_list
c=$?
shot 09-channel-list "Channel list, focused on the playing channel" $c

key KEYCODE_DPAD_DOWN
focused_on "Test pattern 720p (MPEG-TS)"
c=$?
shot 10-channel-list-focus "Channel list: focus moved, playing marker stays on channel 1" $c

# Channel 2 is a 6-second MPEG-TS file; over HTTP it isn't looped, so it soon ends.
# The banner hides 4 s after the press, so this shot is taken without the usual pauses.
t0=$(date +%s%N)
adb shell input dpad keyevent KEYCODE_DPAD_CENTER
shot 11-channel-switched "Channel 2 selected: the banner shows it at once" "after:Test pattern 720p (MPEG-TS)"
log "shot 11 finished $(( ($(date +%s%N) - t0) / 1000000 )) ms after the key press was sent"

wait_for "This stream has ended." 30
c=$?
shot 12-error-stream-ended "Playback error: the stream ended (a 6-second test file)" $c

key KEYCODE_DPAD_UP
wait_for "Loading channel" 10
c=$?
shot 13-player-loading-channel "Channel up to a slow channel: banner shows Loading channel" $c

wait_for 'text="Buffering"' 40
c=$?
shot 14-player-buffering "Slow connection: buffering indicator" $c

key KEYCODE_DPAD_UP
wait_for 'Check the connection."' 45
c=$?
shot 15-error-no-connection "Playback error: server unreachable (Retry focused)" $c

key KEYCODE_DPAD_RIGHT
focused_on "Next channel"
c=$?
shot 16-error-next-focused "Playback error: focus on Next channel" $c

key KEYCODE_DPAD_CENTER
wait_for "available right now" 30
c=$?
shot 17-error-unavailable "Playback error: stream missing (HTTP 404)" $c

key KEYCODE_DPAD_RIGHT KEYCODE_DPAD_CENTER
wait_for "supported." 30
c=$?
shot 18-error-unsupported "Playback error: unsupported format (DASH)" $c

key KEYCODE_DPAD_RIGHT KEYCODE_DPAD_CENTER
wait_for "copy-protected (DRM)" 30
c=$?
shot 19-error-protected "Playback error: copy-protected stream (DRM)" $c

key KEYCODE_DPAD_RIGHT KEYCODE_DPAD_CENTER
wait_for "copy 1" 15
wait_gone "Loading channel" 20
sleep 2
open_channel_list
c=$?
shot 20-channel-list-scrolled "Channel list reopened lower down, on the playing channel 8" $c

# Left from a channel jumps to the category selector at the top of the sidebar (the only
# control with the ▾ arrow); OK opens the category panel beside it, on the category shown.
# Change playlist is above the categories, Refresh on its left.
key KEYCODE_DPAD_LEFT
focused_on "▾"
key KEYCODE_DPAD_CENTER
wait_for "Categories" 10
key KEYCODE_DPAD_UP
focused_on "Refresh" && key KEYCODE_DPAD_RIGHT
focused_on "Change playlist"
c=$?
shot 21-channel-list-change-playlist "Category panel beside the sidebar: focus on Change playlist" $c

key KEYCODE_DPAD_CENTER
wait_for "Import a playlist" 10
c=$?
shot 22-import-change-playlist "Change playlist: import screen over playback, current address kept" $c

key KEYCODE_BACK
ensure_foreground
wait_gone "Import a playlist" 10
adb shell am force-stop "$pkg"
adb shell am start -W -n "$activity"
sleep 6
foreground && ! on_screen "Import a playlist"
c=$?
shot 23-restart-resumes-channel "Restart with a saved playlist: the last channel resumes at once" $c

# --- The sidebar: the editor beside it, a category, search, and Back from search ---
# focus_down_to <text>: moves focus down until it is on <text>, at most 12 steps.
focus_down_to() { local i; for i in $(seq 12); do focused_on "$1" && return 0; key KEYCODE_DPAD_DOWN; done; focused_on "$1"; }

wait_gone "Loading channel" 20
open_channel_list
key KEYCODE_MENU
wait_for "Add to favorites" 10
c=$?
shot 24-sidebar-channel-editor "Channel options open as a panel beside the sidebar (Menu)" $c

key KEYCODE_BACK
wait_gone "Add to favorites" 10
key KEYCODE_DPAD_LEFT
focused_on "▾"
key KEYCODE_DPAD_CENTER
wait_for "Categories" 10
focus_down_to "Error states"
key KEYCODE_DPAD_CENTER
wait_gone "Categories" 10
focused_on "Missing stream (HTTP 404)"
c=$?
shot 25-sidebar-category "Sidebar: the Error states category, focus on its first channel" $c

# Left to the category selector, Right to Search beside it.
key KEYCODE_DPAD_LEFT
focused_on "▾"
key KEYCODE_DPAD_RIGHT
focused_on "Search"
key KEYCODE_DPAD_CENTER
sleep 1
close_keyboard
field_focused && adb shell input keyboard text "copy"
wait_for "copy 2" 10
# OK on the field opens the on-screen keyboard. The list ends above a keyboard that gives its
# height; the emulator's gives none (docs/channel-management.md, section 5), and the log says so.
ime_shown || key KEYCODE_DPAD_CENTER
sleep 1.5
ime_shown && on_screen "copy 2"
c=$?
shot 26-sidebar-search-keyboard "Search with the on-screen keyboard open" $c
log_ime_insets

# The open keyboard would take the next Back.
close_keyboard
on_screen "copy 2"
c=$?
shot 27-sidebar-search "Sidebar: search results for copy, keyboard closed" $c

close_keyboard
key KEYCODE_BACK
ensure_foreground
wait_gone "copy 2" 10
focused_on "Missing stream (HTTP 404)"
c=$?
shot 28-sidebar-search-closed "Back from search: focus returns to the channel focused before it" $c

# --- Debug build: test channels and the metrics overlay ---
if [ -n "$debug_apk" ]; then
    start_fresh "$debug_apk" || { log "debug install failed"; exit 1; }
    wait_for "Use built-in test channels" 60
    field_to_load
    key KEYCODE_DPAD_RIGHT
    focused_on "Use built-in test channels"
    c=$?
    shot 29-debug-import-test-channels "Debug build: import screen with the test-channel button focused" $c

    key KEYCODE_DPAD_CENTER
    wait_for "Test pattern 1080p (HLS)" 30
    wait_gone "Loading channel" 20
    c=$?
    sleep 3
    banner
    shot 30-debug-test-mode-metrics "Debug build: test channel with the Test mode label and metrics overlay" $c
fi

log "$(wc -l <"$manifest") screenshots, $problems with problems; OK opened the import screen $stray_release_seen time(s)"
exit 0
