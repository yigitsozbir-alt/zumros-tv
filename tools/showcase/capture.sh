#!/usr/bin/env bash
# Captures the UI showcase by driving ZUMROS TV with remote-control key events, the way a
# viewer would. Screenshots come from the device's own screencap, so they show exactly what
# is on the display, video included. Nothing in the app is changed or stubbed.
#
#   tools/showcase/capture.sh <out-dir> <debug.apk>
#
# The APK is a debug build whose API address is the local Worker as the emulator reaches it
# (-Pzumros.apiBaseUrl=http://10.0.2.2:8787): release builds refuse a cleartext API. The main
# flow starts it with `--ez showcase true`, which hides the debug-only metrics overlay and
# test-channel button; shots 29-30 show those. Needs adb with one emulator or device, and on
# this host:
#   - the local Worker (tools/integration/local-server.sh) at $SHOWCASE_API (default
#     http://127.0.0.1:8787), with the accounts from tools/showcase/provision.py in
#     $SHOWCASE_CREDENTIALS. The administrator shares the playlist partway through;
#   - tools/showcase/serve.py, which the emulator reaches at $SHOWCASE_SERVER (default
#     http://10.0.2.2:8080, the emulator's address for its host).
# Each shot is listed in <out-dir>/manifest.tsv as file, title, and "ok" or the reason its
# state wasn't confirmed. Passwords are typed, never printed.
set -uo pipefail

out=$1
apk=$2
server=${SHOWCASE_SERVER:-http://10.0.2.2:8080}
api=${SHOWCASE_API:-http://127.0.0.1:8787}
credentials=${SHOWCASE_CREDENTIALS:?SHOWCASE_CREDENTIALS names the file provision.py wrote}
here=$(cd "$(dirname "$0")" && pwd)
pkg=tv.zumros.app
activity=$pkg/.MainActivity
launch_extras=(--ez showcase true)
manifest=$out/manifest.tsv
problems=0

mkdir -p "$out/ui"
: >"$manifest"

log() { echo "[showcase] $*"; }

# Current UI hierarchy of the focused window, as uiautomator sees it (text, focus); empty on
# failure. The old file is removed first, so a failed dump can't return a stale state.
# A failed dump (uiautomator never saw the UI idle, for one) is logged with its reason,
# because every check that reads the dump then fails, and the log should say why.
dump() {
    local xml
    xml=$(adb exec-out 'f=/sdcard/showcase-ui.xml; rm -f $f; r=$(uiautomator dump $f 2>&1); cat $f 2>/dev/null || echo "DUMP-FAILED $r"')
    case $xml in
    "DUMP-FAILED "*) echo "[showcase] UI dump failed: ${xml#DUMP-FAILED }" >&2 ;;
    *) printf '%s\n' "$xml" ;;
    esac
}

# The texts on screen (the first 30), for the log when a wait times out.
visible_text() {
    dump | grep -oE '(text|content-desc)="[^"]+"' | head -30 | tr '\n' ' '
}

# The text of the focused node, for the log when a focus check fails.
focused_text() {
    dump | python3 -c '
import sys, xml.etree.ElementTree as ET
try:
    root = ET.fromstring(sys.stdin.read())
except ET.ParseError:
    sys.exit(1)
for node in root.iter("node"):
    if node.get("focused") == "true":
        texts = [n.get("text") or n.get("content-desc") or "" for n in node.iter("node")]
        print(node.get("class"), "|", " / ".join(t for t in texts if t)[:120])
        sys.exit(0)
print("nothing focused")'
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

# Text fields, counted from the top of the screen: on the sign-in screen 0 is Username and
# 1 Password. edit_field <focused | text N | length N>: the index of the focused field, or the
# text that field N shows, or its length in characters (a password field shows one dot per
# character).
edit_field() {
    dump | python3 -c '
import sys, xml.etree.ElementTree as ET
try:
    root = ET.fromstring(sys.stdin.read())
except ET.ParseError:
    sys.exit(1)
fields = [n for n in root.iter("node") if n.get("class") == "android.widget.EditText"]
if sys.argv[1] == "focused":
    hits = [str(i) for i, n in enumerate(fields) if n.get("focused") == "true"]
    if not hits:
        sys.exit(1)
    print(hits[0])
else:
    i = int(sys.argv[2])
    if i >= len(fields):
        sys.exit(1)
    text = fields[i].get("text") or ""
    sys.stdout.buffer.write((str(len(text)) if sys.argv[1] == "length" else text).encode())' "$@"
}

# focus_field <index>: moves focus up or down onto text field <index>, at most 6 steps.
focus_field() {
    local i now
    for i in 1 2 3 4 5 6; do
        now=$(edit_field focused)
        [ "$now" = "$1" ] && return 0
        # Below the fields (the Sign in button) or under the wanted one: up; above it: down.
        if [ -n "$now" ] && [ "$now" -lt "$1" ]; then key KEYCODE_DPAD_DOWN; else key KEYCODE_DPAD_UP; fi
    done
    [ "$(edit_field focused)" = "$1" ]
}

# type_into <index> <text> [secret]: replaces what field <index> holds with <text>, typed with
# the on-screen keyboard closed (while it is open it takes the keys itself). Injected text
# sometimes loses its last characters, so it is checked and typed again; a secret is checked
# by its length only, because the field shows it as dots.
type_into() {
    local tries
    close_keyboard
    focus_field "$1" || log "text field $1 did not take focus"
    close_keyboard
    for tries in 1 2 3; do
        adb shell input keyboard keyevent KEYCODE_MOVE_END
        adb shell input keyboard keyevent $(printf 'KEYCODE_DEL %.0s' $(seq 40))
        adb shell input keyboard text "$2"
        sleep 1
        if [ "${3:-}" = secret ]; then
            [ "$(edit_field length "$1")" = "${#2}" ] && return 0
        else
            [ "$(edit_field text "$1")" = "$2" ] && return 0
        fi
        log "text field $1 does not show what was typed (attempt $tries)"
    done
    return 1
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
    adb shell am start -W -n "$activity" "${launch_extras[@]}" >/dev/null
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
    adb shell am start -W -n "$activity" "${launch_extras[@]}"
}

# Shows the info banner again (Left), so a shot of a playing channel includes it.
banner() { key KEYCODE_DPAD_LEFT; }

# Opens the channel list with OK. The release of that press once reached a control in the
# list that had just opened (docs/ui-showcase.md); TvScreen now consumes it. Should it open
# the Sources screen again, one screenshot of that is kept, and the script goes back and
# tries again.
stray_release_seen=0
open_channel_list() {
    local attempt
    for attempt in 1 2 3 4 5; do
        key KEYCODE_DPAD_CENTER
        sleep 1.5
        # The list's bottom hint: on screen only while the list is open, unlike its logo.
        on_screen "Kanal seçenekleri için" && return 0
        if on_screen "olarak giriş yapıldı"; then
            stray_release_seen=$((stray_release_seen + 1))
            log "OK on video opened the Sources screen, not the channel list (attempt $attempt)"
            [ -f "$out/x1-finding-ok-opened-sources.png" ] ||
                shot x1-finding-ok-opened-sources "Finding: OK on video opened Sources instead of the channel list"
            key KEYCODE_BACK
            ensure_foreground
            wait_gone "olarak giriş yapıldı" 10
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

# --- Main flow: sign in as Zümra, a user; the administrator shares a source meanwhile ---
password=$(python3 "$here/provision.py" password --credentials "$credentials" --user zumra)

start_fresh "$apk" || { log "install failed"; exit 1; }
wait_for 'text="Kullanıcı adı"' 60
close_keyboard
[ "$(edit_field focused)" = 0 ]
c=$?
shot 01-signin-first-launch "First launch: sign in, focus on Username (the server address is built in)" $c

# Up to the mode tabs, then the code tab; choosing it moves focus to the code field.
key KEYCODE_DPAD_UP
focused_on "Kullanıcı adı ve parola" && key KEYCODE_DPAD_RIGHT
focused_on "Başka cihazdan kod" && key KEYCODE_DPAD_CENTER
wait_for 'text="Giriş kodu"' 10
close_keyboard
[ "$(edit_field focused)" = 0 ]
c=$?
shot 02-signin-code-mode "Sign in with a code from another device, focus on the code field" $c

key KEYCODE_DPAD_UP
focused_on "Başka cihazdan kod" && key KEYCODE_DPAD_LEFT
focused_on "Kullanıcı adı ve parola" && key KEYCODE_DPAD_CENTER
wait_for 'text="Kullanıcı adı"' 10
type_into 0 zumra
type_into 1 not-her-password secret
close_keyboard
# Below the password: Show password (Remember me beside it), then Sign in.
key KEYCODE_DPAD_DOWN
focused_on 'Parolayı göster' && key KEYCODE_DPAD_DOWN
focused_on 'Giriş yap'
c=$?
shot 03-signin-filled "Username and password typed with the remote, focus on Sign in" $c

key KEYCODE_DPAD_CENTER
wait_for "Kontrol edip tekrar dene." 30
c=$?
shot 04-signin-refused "Sign-in refused: wrong password" $c

type_into 1 "$password" secret
close_keyboard
key KEYCODE_DPAD_DOWN
focused_on 'Parolayı göster' && key KEYCODE_DPAD_DOWN
focused_on 'Giriş yap' && key KEYCODE_DPAD_CENTER
wait_for "Henüz kaynak yok" 30
focused_on "Tekrar kontrol et"
c=$?
shot 05-sources-empty "Signed in as Zümra before any source is shared: Check again has focus" $c

# The administrator adds the test-pattern playlist, shared with both accounts by default,
# as he would in the admin panel; Check again then finds it, and the only source opens.
python3 "$here/provision.py" add-source --server "$api" --credentials "$credentials" \
    --name "Showcase test patterns" --url "$server/showcase.m3u" || log "adding the source failed"
key KEYCODE_DPAD_CENTER
wait_for "Test pattern 1080p (live HLS)" 30
wait_gone "Kanal yükleniyor" 20
c=$?
sleep 2
banner
shot 06-player-banner "The shared source opens by itself: its first channel plays, with the info banner" $c

wait_gone "Test pattern 1080p (live HLS)" 10
c=$?
shot 07-player-fullscreen "Full-screen video, no overlays" $c

open_channel_list
c=$?
shot 08-channel-list "Channel list, focused on the playing channel" $c

key KEYCODE_DPAD_DOWN
focused_on "Test pattern 720p (MPEG-TS)"
c=$?
shot 09-channel-list-focus "Channel list: focus moved, playing marker stays on channel 1" $c

# Channel 2 is a 6-second MPEG-TS file; over HTTP it isn't looped, so it soon ends.
# The banner hides 4 s after the press, so this shot is taken without the usual pauses.
t0=$(date +%s%N)
adb shell input dpad keyevent KEYCODE_DPAD_CENTER
shot 10-channel-switched "Channel 2 selected: the banner shows it at once" "after:Test pattern 720p (MPEG-TS)"
log "shot 10 finished $(( ($(date +%s%N) - t0) / 1000000 )) ms after the key press was sent"

wait_for "Bu yayın sona erdi." 30
c=$?
shot 11-error-stream-ended "Playback error: the stream ended (a 6-second test file)" $c

key KEYCODE_DPAD_UP
wait_for "Kanal yükleniyor" 10
c=$?
shot 12-player-loading-channel "Channel up to a slow channel: banner shows Loading channel" $c

wait_for 'text="Arabelleğe alınıyor"' 40
c=$?
shot 13-player-buffering "Slow connection: buffering indicator" $c

key KEYCODE_DPAD_UP
wait_for 'Bağlantıyı kontrol et."' 45
c=$?
shot 14-error-no-connection "Playback error: server unreachable (Retry focused)" $c

key KEYCODE_DPAD_RIGHT
focused_on "Kanal listesi"
c=$?
shot 14b-error-channel-list-focused "Playback error: focus on Channel list" $c

key KEYCODE_DPAD_RIGHT
focused_on "Sonraki kanal"
c=$?
shot 15-error-next-focused "Playback error: focus on Next channel" $c

key KEYCODE_DPAD_CENTER
wait_for "şu anda kullanılamıyor" 30
c=$?
shot 16-error-unavailable "Playback error: stream missing (HTTP 404)" $c

key KEYCODE_DPAD_RIGHT KEYCODE_DPAD_RIGHT KEYCODE_DPAD_CENTER
wait_for "desteklenmiyor." 30
c=$?
shot 17-error-unsupported "Playback error: unsupported format (DASH)" $c

key KEYCODE_DPAD_RIGHT KEYCODE_DPAD_RIGHT KEYCODE_DPAD_CENTER
wait_for "kopya korumalı (DRM)" 30
c=$?
shot 18-error-protected "Playback error: copy-protected stream (DRM)" $c

key KEYCODE_DPAD_RIGHT KEYCODE_DPAD_RIGHT KEYCODE_DPAD_CENTER
wait_for "copy 1" 15
wait_gone "Kanal yükleniyor" 20
sleep 2
open_channel_list
c=$?
shot 19-channel-list-scrolled "Channel list reopened lower down, on the playing channel 8" $c

# Left from a channel jumps to the category selector at the top of the sidebar (the only
# control with the ▾ arrow); OK opens the category panel beside it, on the category shown.
# Sources is above the categories, Refresh on its left.
key KEYCODE_DPAD_LEFT
focused_on "▾"
key KEYCODE_DPAD_CENTER
wait_for "Kategoriler" 10
key KEYCODE_DPAD_UP
focused_on "Yenile" && key KEYCODE_DPAD_RIGHT
focused_on "Kaynaklar"
c=$?
shot 20-channel-list-sources-button "Category panel beside the sidebar: focus on Sources" $c

key KEYCODE_DPAD_CENTER
wait_for "Zümra olarak giriş yapıldı" 10
focused_on "Showcase test patterns"
c=$?
shot 21-sources-screen "Sources: the shared source, marked Playing, has focus; signed in as Zümra" $c

# Down to the buttons, Right to Sign in another device: the code a TV's sign-in takes.
key KEYCODE_DPAD_DOWN
focused_on "Tekrar kontrol et" && key KEYCODE_DPAD_RIGHT
focused_on "Başka bir cihazda giriş yap" && key KEYCODE_DPAD_CENTER
wait_for "Kod: " 15
c=$?
shot 22-sources-device-code "Sign in another device: a one-time code for the other device's sign-in" $c

key KEYCODE_BACK
ensure_foreground
wait_gone "olarak giriş yapıldı" 10
adb shell am force-stop "$pkg"
adb shell am start -W -n "$activity" "${launch_extras[@]}"
sleep 6
foreground && ! on_screen 'text="Kullanıcı adı"' && ! on_screen "olarak giriş yapıldı"
c=$?
shot 23-restart-resumes-channel "Restart while signed in: the last channel resumes at once" $c

# --- The sidebar: the editor beside it, a category, search, and Back from search ---
# focus_down_to <text>: moves focus down until it is on <text>, at most 12 steps.
# Focus moving into a text field can open the on-screen keyboard, which then takes the next
# Down itself; so the keyboard is closed before each step.
focus_down_to() {
    local i
    for i in $(seq 12); do
        focused_on "$1" && return 0
        if ime_shown; then
            key KEYCODE_BACK
            ensure_foreground
        fi
        key KEYCODE_DPAD_DOWN
    done
    focused_on "$1" && return 0
    log "focus did not reach $1; focused: $(focused_text)"
    return 1
}

wait_gone "Kanal yükleniyor" 20
open_channel_list
key KEYCODE_MENU
wait_for "Favorilere ekle" 10
c=$?
shot 24-sidebar-channel-editor "Channel options open as a panel beside the sidebar (Menu)" $c

key KEYCODE_BACK
wait_gone "Favorilere ekle" 10
key KEYCODE_DPAD_LEFT
focused_on "▾"
key KEYCODE_DPAD_CENTER
wait_for "Kategoriler" 10
focus_down_to "Error states"
key KEYCODE_DPAD_CENTER
wait_gone "Kategoriler" 10
focused_on "Missing stream (HTTP 404)"
c=$?
shot 25-sidebar-category "Sidebar: the Error states category, focus on its first channel" $c

# Left to the category selector, Right to Search beside it.
key KEYCODE_DPAD_LEFT
focused_on "▾"
key KEYCODE_DPAD_RIGHT
focused_on "Ara"
key KEYCODE_DPAD_CENTER
sleep 1
close_keyboard
[ -n "$(edit_field focused)" ] && adb shell input keyboard text "copy"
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

# --- What only debug builds show: test channels and the metrics overlay ---
launch_extras=()
start_fresh "$apk" || { log "reinstall failed"; exit 1; }
wait_for "Yerleşik test kanallarını kullan" 60
close_keyboard
focus_down_to "Yerleşik test kanallarını kullan"
c=$?
shot 29-debug-signin-test-channels "Debug build: sign-in screen with the test-channel button focused" $c

key KEYCODE_DPAD_CENTER
# The channel's name is in the info banner for only 4 seconds, and a UI dump can take seconds
# while video plays, so the wait may never see it. The metrics overlay stays on screen: its
# video line shows that the 1080p channel plays. The banner is brought back after the wait.
wait_for "Video: 1920" 40 && wait_gone "Kanal yükleniyor" 20
c=$?
[ "$c" = 0 ] || log "test channel did not play; on screen: $(visible_text)"
sleep 3
banner
shot 30-debug-test-mode-metrics "Debug build: test channel with the Test mode label and metrics overlay" $c

log "$(wc -l <"$manifest") screenshots, $problems with problems; OK opened the Sources screen $stray_release_seen time(s)"
exit 0
