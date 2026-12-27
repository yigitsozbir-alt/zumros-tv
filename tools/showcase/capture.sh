#!/usr/bin/env bash
# Captures the UI showcase by driving ZUMROS TV with remote-control key events, the way a
# viewer would. Screenshots come from the device's own screencap, so they show exactly what
# is on the display, video included. Nothing in the app is changed or stubbed, but for one: an
# emulator has no microphone, so in shots 79-81 a speech service of the debug build's own hears
# a script (ScriptedSpeechService). Android's question before it is the real one.
#
#   tools/showcase/capture.sh <out-dir> <debug.apk>
#
# The APK is a debug build whose API address is the local Worker as the emulator reaches it
# (-Pzumros.apiBaseUrl=http://10.0.2.2:8787): release builds refuse a cleartext API. The main
# flow starts it with `--ez showcase true`, which hides the debug-only metrics overlay and
# test-channel button; shots 46-47 show those. Shots 01 and 48-52 start it with
# `--ez pairing true` as well, which signs in the way release builds do: with a code the
# administrator approves. Shots 53-58 show the mandatory update screen, which only release
# builds reach, as a debug build's preview of it (`--es update_preview <state>`).
# Needs adb with one emulator or device, and on this host:
#   - the local Worker (tools/integration/local-server.sh) at $SHOWCASE_API (default
#     http://127.0.0.1:8787), with the accounts from tools/showcase/provision.py in
#     $SHOWCASE_CREDENTIALS. The administrator shares the playlist partway through;
#   - tools/showcase/serve.py, which the emulator reaches at $SHOWCASE_SERVER (default
#     http://10.0.2.2:8080, the emulator's address for its host);
#   - Node 22, for tools/showcase/friend.mjs: it plays the friend on the phone in the Watch
#     Party shots (61-81), over the same local Worker.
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

# focused_is <text>: the focused node, or a node inside it, shows exactly <text>. For a control
# whose whole label is a letter or two, which other labels contain.
focused_is() {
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
            if wanted in (n.get("text"), n.get("content-desc")):
                sys.exit(0)
sys.exit(1)' "$1"
}

# focus_to <text> <keycode> [steps]: presses the key until focus is on <text>, at most <steps>
# times (8 unless given).
focus_to() {
    local i
    for i in $(seq "${3:-8}"); do
        focused_on "$1" && return 0
        key "$2"
    done
    focused_on "$1" && return 0
    log "focus did not reach $1; focused: $(focused_text)"
    return 1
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

# shot <name> <title> [state-confirmed: 0 = yes] [absent-text]
# The third argument is the exit status of the check that confirmed the state, or
# "after:<text>" for a state that lasts only seconds (the banner): it cannot be confirmed
# first, because a dump waits for the UI to go idle and can take seconds while video plays.
# Its dump is read while the picture is taken: read after it, a slow dump found the banner
# already gone. Where a step brings such a state back, the caller names it in $again; when the
# dump still missed the state, that step is repeated and the shot taken again, at most twice.
# A fourth argument is a text that dump must not hold: what the state gives way to.
shot() {
    local name=$1 title=$2 confirmed=${3:-0} absent=${4:-} status=ok after='' tries=0 reading
    case $confirmed in after:*) after=${confirmed#after:} ;; esac
    while :; do
        # Let the frame after the last change reach the display; a short-lived state gets less.
        if [ -z "$after" ]; then
            sleep 0.7
            adb exec-out screencap -p >"$out/$name.png"
            break
        fi
        sleep 0.3
        dump >"$out/ui/$name.xml" &
        reading=$!
        adb exec-out screencap -p >"$out/$name.png"
        wait "$reading" || true
        if [ -z "${again:-}" ] || [ "$tries" -ge 2 ] || grep -qF -- "$after" "$out/ui/$name.xml"; then
            break
        fi
        tries=$((tries + 1))
        log "$name: the dump missed the state; repeating the step (attempt $tries)"
        $again
    done
    if ! foreground; then
        status="ZUMROS TV was not the focused window"
    elif [ -z "$after" ] && [ "$confirmed" != 0 ]; then
        status="state not confirmed before capture"
    fi
    [ -n "$after" ] || dump >"$out/ui/$name.xml" || true
    if [ "$status" = ok ] && [ -n "$after" ] && ! grep -qF -- "$after" "$out/ui/$name.xml"; then
        status="state not confirmed after capture"
    fi
    if [ "$status" = ok ] && [ -n "$absent" ] && grep -qF -- "$absent" "$out/ui/$name.xml"; then
        status="the state had passed at the capture"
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

last_switch() { adb logcat -d -s ZumrosMetrics:I 2>/dev/null | grep -F channel_switch_ms | tail -n 1 || true; }

# Changes channel with Up and returns at the new one's first picture, which a debug build logs:
# in a room, the three seconds until the others follow count from there.
zap() {
    local before
    local end=$((SECONDS + 15))
    before=$(last_switch)
    adb shell input dpad keyevent KEYCODE_DPAD_UP
    while ((SECONDS < end)); do
        [ "$(last_switch)" = "$before" ] || return 0
        sleep 0.2
    done
    log "no picture came after Up"
    return 1
}

# Shows the info banner again (Left), so a shot of a playing channel includes it.
banner() { key KEYCODE_DPAD_LEFT; }

# Opens the channel panel with OK on the playing video. Its bottom hint is on screen only
# while the channels are listed.
panel_hint="basılı tut: seçenekler"
open_channel_list() {
    local attempt
    for attempt in 1 2 3 4; do
        key KEYCODE_DPAD_CENTER
        sleep 1.5
        on_screen "$panel_hint" && return 0
        log "the channel panel did not open or did not stay open (attempt $attempt); on screen: $(visible_text)"
        sleep 2
    done
    return 1
}

# A channel's options: OK held on its row, as the panel's hint says; Menu where a remote has it.
open_options() {
    adb shell input dpad keyevent --longpress KEYCODE_DPAD_CENTER
    wait_for "Favorilere ekle" 5 && return 0
    log "holding OK did not open the options; trying Menu"
    key KEYCODE_MENU
    wait_for "Favorilere ekle" 5
}

# From a channel row to Search, at the panel's top right: Left opens the categories, and above
# the first of them stand Search and Settings.
to_search_icon() {
    key KEYCODE_DPAD_LEFT
    wait_for "Kategoriler" 10
    focus_to "Ara" KEYCODE_DPAD_UP 10
}

# --- Device setup: keep the display awake; no screensaver over the app. ---
adb wait-for-device
adb shell settings put secure screensaver_enabled 0 || true
adb shell settings put system screen_off_timeout 2147483647 || true
adb shell svc power stayon true || true
log "display: $(adb shell wm size | tr -d '\r') $(adb shell wm density | tr -d '\r')"
log "device: $(adb shell getprop ro.product.model | tr -d '\r'), API $(adb shell getprop ro.build.version.sdk | tr -d '\r')"

# --- Sign in as Zümra, a user; the administrator shares a source meanwhile ---
password=$(python3 "$here/provision.py" password --credentials "$credentials" --user zumra)

# The brand intro is over within a second, and at once on an emulator whose animations are
# off. For this one shot the system's animation scale stretches it to 17 seconds; the picture
# is the intro's own, taken as it settles. Until it ends, the screen under it tells a screen
# reader nothing, which is how the shot is confirmed.
# The app is started the way release builds start, with the pairing screen under the intro:
# the debug build's sign-in form takes focus under it, and in 17 seconds the emulator's
# on-screen keyboard opens over the picture.
animator_scale=$(adb shell settings get global animator_duration_scale | tr -d '\r')
adb shell settings put global animator_duration_scale 20
launch_extras=(--ez showcase true --ez pairing true)
start_fresh "$apk" || { log "install failed"; exit 1; }
sleep 15
shot 01-intro "The brand intro at launch, slowed for the capture: the mark settled, its line of light grown" 'after:content-desc="ZUMROS TV"' 'Bu TV hazırlanıyor'
case $animator_scale in
"" | null) adb shell settings delete global animator_duration_scale >/dev/null ;;
*) adb shell settings put global animator_duration_scale "$animator_scale" ;;
esac
log "animation scale back to: $(adb shell settings get global animator_duration_scale | tr -d '\r')"

launch_extras=(--ez showcase true)
start_fresh "$apk" || { log "reinstall failed"; exit 1; }
wait_for 'text="Kullanıcı adı"' 60
close_keyboard
[ "$(edit_field focused)" = 0 ]
c=$?
shot 02-signin-first-launch "First launch: sign in, focus on Username (the server address is built in)" $c

# Up to the mode tabs, then the code tab; choosing it moves focus to the code field.
key KEYCODE_DPAD_UP
focused_on "Kullanıcı adı ve parola" && key KEYCODE_DPAD_RIGHT
focused_on "Başka cihazdan kod" && key KEYCODE_DPAD_CENTER
wait_for 'text="Giriş kodu"' 10
close_keyboard
[ "$(edit_field focused)" = 0 ]
c=$?
shot 03-signin-code-mode "Sign in with a code from another device, focus on the code field" $c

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
shot 04-signin-filled "Username and password typed with the remote, focus on Sign in" $c

key KEYCODE_DPAD_CENTER
wait_for "Kontrol edip tekrar dene." 30
c=$?
shot 05-signin-refused "Sign-in refused: wrong password" $c

type_into 1 "$password" secret
close_keyboard
key KEYCODE_DPAD_DOWN
focused_on 'Parolayı göster' && key KEYCODE_DPAD_DOWN
focused_on 'Giriş yap' && key KEYCODE_DPAD_CENTER
wait_for "Henüz kaynak yok" 30
focused_on "Tekrar kontrol et"
c=$?
shot 06-sources-empty "Signed in as Zümra before the account has a source: Check again has focus" $c

# The account's own test-pattern playlist is added, as on the web page; Check again then finds
# it, and the only source opens.
python3 "$here/provision.py" add-source --server "$api" --credentials "$credentials" \
    --name "Showcase test patterns" --url "$server/showcase.m3u" || log "adding the source failed"
key KEYCODE_DPAD_CENTER
# The banner comes and goes within seconds, and a dump can miss it; the sources screen closing
# and the loading line leaving are what can be waited for.
wait_gone "olarak giriş yapıldı" 40 || log "the sources did not close; on screen: $(visible_text)"
wait_gone "Kanal yükleniyor" 30
sleep 2
banner
again=banner shot 07-player-banner "The shared source opens by itself: its first channel plays, with the banner, the logo and the clock" "after:Test pattern 1080p (live HLS)"

wait_gone "Test pattern 1080p (live HLS)" 15
c=$?
shot 08-player-fullscreen "Full-screen video, nothing over it" $c

# --- The channel panel, and playback's states as channels are changed ---
open_channel_list && focused_on "Test pattern 1080p (live HLS)"
c=$?
shot 09-channel-panel "Channel panel over the playing video, focus on the playing channel" $c

key KEYCODE_DPAD_DOWN
focused_on "Test pattern 720p (MPEG-TS)"
c=$?
shot 10-channel-panel-focus "Channel panel: focus moved, the playing marker stays on channel 1" $c

# Channel 2 is a 6-second MPEG-TS file; over HTTP it isn't looped, so it soon ends.
# The banner hides a few seconds after the press, so this shot is taken without the usual pauses.
t0=$(date +%s%N)
adb shell input dpad keyevent KEYCODE_DPAD_CENTER
shot 11-channel-switched "Channel 2 chosen: the panel closes and the banner shows it at once" "after:Test pattern 720p (MPEG-TS)"
log "shot 11 finished $(( ($(date +%s%N) - t0) / 1000000 )) ms after the key press was sent"

wait_for "Bu yayın sona erdi." 30 && focused_on "Tekrar dene"
c=$?
shot 12-error-stream-ended "Playback error: the stream ended (a 6-second test file); Retry has focus" $c

# Up and Down change channel under the error panel too.
key KEYCODE_DPAD_UP
wait_for "Kanal yükleniyor" 10
c=$?
shot 13-player-loading-channel "Channel up to a slow channel: the banner shows Loading channel" $c

wait_for "Arabelleğe alınıyor" 40
c=$?
shot 14-player-buffering "Slow connection: the buffering indicator" $c

key KEYCODE_DPAD_UP
wait_for "Bağlantıyı kontrol et." 45 && focused_on "Tekrar dene"
c=$?
shot 15-error-no-connection "Playback error: server unreachable (Retry focused)" $c

key KEYCODE_DPAD_RIGHT
focused_on "Kanal listesi"
c=$?
shot 16-error-channel-list-focused "Playback error: focus on Channel list" $c

key KEYCODE_DPAD_UP
wait_for "şu anda kullanılamıyor" 30
c=$?
shot 17-error-unavailable "Playback error: stream missing (HTTP 404)" $c

key KEYCODE_DPAD_UP
wait_for "desteklenmiyor." 30
c=$?
shot 18-error-unsupported "Playback error: unsupported format (DASH)" $c

key KEYCODE_DPAD_UP
wait_for "kopya korumalı (DRM)" 30
c=$?
shot 19-error-protected "Playback error: copy-protected stream (DRM)" $c

key KEYCODE_DPAD_UP
wait_for "copy 1" 15
wait_gone "Kanal yükleniyor" 20
sleep 2
open_channel_list && focused_on "copy 1"
c=$?
shot 20-channel-panel-scrolled "Channel panel reopened lower down, on the playing channel 8" $c

# --- Categories, a channel's options, search ---
key KEYCODE_DPAD_LEFT
wait_for "Kategoriler" 10 && focused_on "Tüm kanallar"
c=$?
shot 21-categories "Left from a channel: the categories in the same panel, focus on the one shown" $c

focus_to "Ara" KEYCODE_DPAD_UP 10
c=$?
shot 22-categories-search-focused "Above the categories: Search and Settings; focus on Search" $c

focus_to "Error states" KEYCODE_DPAD_DOWN 10 && key KEYCODE_DPAD_CENTER
wait_gone "Kategoriler" 10
focused_on "Missing stream (HTTP 404)"
c=$?
shot 23-category-chosen "The Error states category, focus on its first channel" $c

open_options && focused_on "Favorilere ekle"
c=$?
shot 24-channel-options "OK held on a channel: its options in a dialog of their own" $c

focus_to "Kanal bilgisi" KEYCODE_DPAD_DOWN 8 && key KEYCODE_DPAD_CENTER
wait_for "Yayın akışı kimliği" 10 && focused_on "Kapat"
c=$?
shot 25-channel-info "Channel information" $c

key KEYCODE_DPAD_CENTER
wait_gone "Yayın akışı kimliği" 10
focused_on "Missing stream (HTTP 404)" || log "focus did not return to the channel; focused: $(focused_text)"
open_options && focus_to "Numarayı değiştir" KEYCODE_DPAD_DOWN 8 && key KEYCODE_DPAD_CENTER
wait_for "için yeni numara" 10
c=$?
shot 26-channel-number "Change number: typed on the dialog's own number keys" $c

key KEYCODE_BACK
ensure_foreground
wait_gone "için yeni numara" 10
focused_on "Missing stream (HTTP 404)" || log "focus did not return to the channel; focused: $(focused_text)"

# --- Favorites: two channels of this category, then the category that holds them ---
open_options && focused_on "Favorilere ekle" && key KEYCODE_DPAD_CENTER
wait_gone "Favorilere ekle" 10 && focused_on "Missing stream (HTTP 404)"
c=$?
shot 27-favorite-added "Add to favorites chosen: the dialog closes, and the channel's row carries the star" $c

key KEYCODE_DPAD_DOWN
focused_on "Unsupported format (DASH)" && open_options && focused_on "Favorilere ekle" && key KEYCODE_DPAD_CENTER
wait_gone "Favorilere ekle" 10 || log "the second favorite was not added; on screen: $(visible_text)"
key KEYCODE_DPAD_LEFT
wait_for "Kategoriler" 10 && focus_to "Favoriler" KEYCODE_DPAD_UP 6 && key KEYCODE_DPAD_CENTER
wait_gone "Kategoriler" 10
# The category's third channel was not added, so its absence tells the two lists apart.
focused_on "Missing stream (HTTP 404)" && on_screen "Unsupported format (DASH)" && ! on_screen "Copy-protected stream (DRM)"
c=$?
shot 28-favorites "Favorites: the two channels just added, focus on the first" $c

to_search_icon && key KEYCODE_DPAD_CENTER
wait_for "Kanal Ara" 10 && focused_is "A"
c=$?
shot 29-search-empty "Search: the panel's own keys, focus on the first" $c

# C, O, P, Y on the key grid (rows ABCÇDEF, GĞHIİJK, LMNOÖPR, SŞTUÜVY), from A.
key KEYCODE_DPAD_RIGHT KEYCODE_DPAD_RIGHT KEYCODE_DPAD_CENTER
key KEYCODE_DPAD_DOWN KEYCODE_DPAD_DOWN KEYCODE_DPAD_RIGHT KEYCODE_DPAD_CENTER
key KEYCODE_DPAD_RIGHT KEYCODE_DPAD_RIGHT KEYCODE_DPAD_CENTER
key KEYCODE_DPAD_DOWN KEYCODE_DPAD_RIGHT KEYCODE_DPAD_CENTER
if ! wait_for "Aranan: copy" 5; then
    log "the key grid typed something else: $(dump | grep -oE 'Aranan: [^"]*' | head -1); typing with a keyboard instead"
    focus_to "Temizle" KEYCODE_DPAD_DOWN 8 && key KEYCODE_DPAD_CENTER
    adb shell input keyboard text "copy"
fi
wait_for "Aranan: copy" 5 && wait_for "copy 2" 10
c=$?
shot 30-search-typed "Search: copy typed with the remote, the results beside the keys" $c

focus_to "copy" KEYCODE_DPAD_LEFT 8
c=$?
shot 31-search-result-focused "Search: focus on a result" $c

key KEYCODE_BACK
ensure_foreground
wait_gone "Kanal Ara" 10
focused_on "Missing stream (HTTP 404)"
c=$?
shot 32-search-closed "Back from search: focus returns to the channel focused before it" $c

# --- Settings, and the sources and account behind them ---
to_search_icon && key KEYCODE_DPAD_RIGHT
focused_on "Ayarlar" && key KEYCODE_DPAD_CENTER
wait_for "Görüntü oranı" 10 && focused_on "Görüntü"
c=$?
shot 33-settings-display "Settings: Display, focus on the section's name" $c

key KEYCODE_DPAD_RIGHT
focused_on "Görüntü oranı" && key KEYCODE_DPAD_CENTER
wait_for "Görüntü ekranı doldurur" 10
c=$?
shot 34-settings-display-changed "Settings: OK on Aspect ratio changes it at once (Fill)" $c
# Back to Fit, so the video in the later shots is whole.
for _ in 1 2 3; do
    on_screen "Görüntünün tamamı görünür" && break
    key KEYCODE_DPAD_CENTER
done

key KEYCODE_DPAD_LEFT
focus_to "Oynatma" KEYCODE_DPAD_DOWN 3 && wait_for "Arabellek" 10
c=$?
shot 35-settings-playback "Settings: Playback" $c

focus_to "Uygulama" KEYCODE_DPAD_DOWN 3 && wait_for "Kaynaklar ve hesap" 10
c=$?
shot 36-settings-app "Settings: App" $c

focus_to "Cihaz" KEYCODE_DPAD_DOWN 3 && wait_for "Uygulama belleği sınırı" 15
c=$?
shot 37-settings-device "Settings: Device, as the device itself reports" $c

key KEYCODE_DPAD_RIGHT
focus_to "H.26" KEYCODE_DPAD_DOWN 20
c=$?
shot 38-settings-device-decoders "Settings: Device, down among the video decoders" $c

key KEYCODE_DPAD_LEFT
focus_to "Tanılama" KEYCODE_DPAD_DOWN 3 && wait_for "Kanal sayısı" 10
c=$?
shot 39-settings-diagnostics "Settings: Diagnostics" $c

key KEYCODE_DPAD_RIGHT
focus_to "Oynatma durumu" KEYCODE_DPAD_DOWN 8
c=$?
shot 40-settings-diagnostics-playback "Settings: Diagnostics, down to what is playing" $c

key KEYCODE_DPAD_LEFT
focus_to "Uygulama" KEYCODE_DPAD_UP 4 && key KEYCODE_DPAD_RIGHT
focused_on "Kaynaklar ve hesap" && key KEYCODE_DPAD_CENTER
wait_for "Zümra olarak giriş yapıldı" 10 && focused_on "Showcase test patterns"
c=$?
shot 41-sources "Sources and account: the shared source, marked Playing, has focus" $c

focus_to "Başka bir cihazda giriş yap" KEYCODE_DPAD_DOWN 4 && key KEYCODE_DPAD_CENTER
wait_for "Kod: " 15
c=$?
shot 42-sources-device-code "Sign in another device: a one-time code for the other device's sign-in" $c

focus_to "Çıkış yap" KEYCODE_DPAD_DOWN 3 && key KEYCODE_DPAD_CENTER
wait_for "Bu cihazdan çıkış yapılsın mı?" 10 && focused_on "Vazgeç"
c=$?
shot 43-sources-sign-out "Sign out asks first, and starts on Cancel" $c

key KEYCODE_DPAD_CENTER
wait_gone "Bu cihazdan çıkış yapılsın mı?" 10
key KEYCODE_BACK
ensure_foreground
wait_gone "olarak giriş yapıldı" 10
focused_on "Kaynaklar ve hesap"
c=$?
shot 44-settings-after-sources "Back from the sources: Settings again, on the row that opened them" $c

# Back from Settings is the channel panel; Back again, the video.
key KEYCODE_BACK
ensure_foreground
wait_for "$panel_hint" 10 || log "Back from Settings did not show the channel panel; on screen: $(visible_text)"
key KEYCODE_BACK
ensure_foreground
wait_gone "$panel_hint" 10
adb shell am force-stop "$pkg"
adb shell am start -W -n "$activity" "${launch_extras[@]}"
sleep 6
foreground && ! on_screen 'text="Kullanıcı adı"' && ! on_screen "olarak giriş yapıldı"
c=$?
shot 45-restart-resumes-channel "Restart while signed in: the last channel resumes at once" $c

# --- Watch Party: Zümra's TV, and Yiğit on the phone (tools/showcase/friend.mjs) ---
coproc FRIEND { node "$here/friend.mjs" "$api" "$credentials" 2>&1; }
friend_in=${FRIEND[1]} friend_out=${FRIEND[0]}
friend() { # friend <command> [text]
    local answer
    echo "$*" >&"$friend_in"
    read -r -t 30 answer <&"$friend_out" || answer="no answer"
    [ "$answer" = ok ] && return 0
    log "the friend's $1: $answer"
    return 1
}

# The app remembers a channel that may have failed in the shots above; a live one plays here.
open_channel_list && focus_to "Test pattern 1080p · copy 2" KEYCODE_DPAD_DOWN 24 && key KEYCODE_DPAD_CENTER
wait_gone "Kanal yükleniyor" 30
sleep 2

# The seat icon stands left of Search, over the categories.
open_channel_list && to_search_icon && key KEYCODE_DPAD_LEFT
focused_on "Watch Party" && on_screen "Kısayol: yayında iki kez Sağ"
c=$?
shot 61-watch-entry "Channel panel: focus on the seat icon, the way into Watch Party, with its shortcut below" $c

key KEYCODE_DPAD_CENTER
wait_for "Aynı kanalı arkadaşlarınla birlikte izle." 20 && focused_on "Özel oda kur"
c=$?
shot 62-watch-home "Watch Party before the first friend: open a private room, or show the friend code" $c

focus_to "Kodum" KEYCODE_DPAD_DOWN 3 && key KEYCODE_DPAD_CENTER
wait_for "Arkadaş kodun" 10
friend_code=""
for _ in $(seq 10); do
    friend_code=$(dump | grep -oE '[A-Z0-9]{4}-[A-Z0-9]{4}' | head -1)
    [ -n "$friend_code" ] && break
    sleep 1
done
[ -n "$friend_code" ]
c=$?
shot 63-watch-code "The friend code, to be read out: a friend types it on the phone" $c

friend request "$friend_code"
key KEYCODE_BACK
wait_for "1 arkadaşlık isteğin var." 20 && focus_to "Yiğit" KEYCODE_DPAD_DOWN 3
key KEYCODE_DPAD_CENTER
wait_for "Yiğit arkadaşın olmak istiyor" 10 && focused_on "Kabul et"
c=$?
shot 64-watch-request "Yiğit typed the code on the phone: a friendship is accepted here" $c
key KEYCODE_DPAD_CENTER
wait_gone "Yiğit arkadaşın olmak istiyor" 20

# Nothing is pressed for the invitation: the server tells the TV of it.
wait_for "Özel oda kur" 10 || log "Watch Party's first page did not come back; on screen: $(visible_text)"
friend open "Cuma gecesi"
friend say "Selam! Koltuğun hazır."
wait_for "1 davetin var." 20 && focused_on "seni davet etti"
c=$?
shot 65-watch-invited "Yiğit opened a room on the phone: the invitation comes by itself and is the first thing in focus" $c

key KEYCODE_DPAD_CENTER
wait_for "Yiğit seni odasına davet etti" 10 && focused_on "Odaya katıl"
c=$?
shot 66-watch-invitation "The invitation: what joining shows to whom, focus on joining" $c

key KEYCODE_DPAD_CENTER
wait_for "2 kişi" 30
friend say "Hangi kanaldasın?"
wait_for "Hangi kanaldasın?" 15
c=$?
shot 67-watch-room "In the room: the channel plays on, the chat and one-press reactions at the right" $c

# Down from the reactions is the voice; the ready phrases and the keys stand right of it.
to_write() { focus_to "Sesle yaz" KEYCODE_DPAD_DOWN 4 && key KEYCODE_DPAD_RIGHT && focused_on "Mesaj yaz"; }
to_write && key KEYCODE_DPAD_CENTER
wait_for "Bir dakika, geliyorum" 10 && focused_on "Hazırım"
c=$?
shot 68-watch-phrases "Writing with the remote: ready phrases first, a keyboard below them" $c

key KEYCODE_DPAD_CENTER
wait_for "Mesaj yaz" 15 && wait_for "Hazırım" 15
friend say "Harika, başlıyoruz."
wait_for "Harika, başlıyoruz." 15
c=$?
shot 69-watch-chat "Zümra's answer in the chat, sent with two presses" $c

# The first press asks for the microphone, as it will on the TV. The question is a window of
# Android's own, so its picture is taken here: shot() wants this app in front.
focus_to "Sesle yaz" KEYCODE_DPAD_DOWN 4 && key KEYCODE_DPAD_CENTER
allow="While using the app"
status="state not confirmed before capture"
wait_for "$allow" 20 && status=ok
sleep 1
adb exec-out screencap -p >"$out/78-watch-microphone.png"
dump >"$out/ui/78-watch-microphone.xml"
printf '%s\t%s\t%s\n' "78-watch-microphone.png" "The first press on Sesle yaz: Android asks for the microphone" "$status" >>"$manifest"
[ "$status" = ok ] || problems=$((problems + 1))
log "captured 78-watch-microphone: $status"
{ focus_to "$allow" KEYCODE_DPAD_DOWN 3 || focus_to "$allow" KEYCODE_DPAD_UP 3; } && key KEYCODE_DPAD_CENTER
if ! wait_for "Çayı koydum seni bekliyorum" 20; then
    # The rest does not depend on Android's window having taken the keys.
    log "the answer to Android's question did not arrive; on screen: $(visible_text)"
    adb shell pm grant "$pkg" android.permission.RECORD_AUDIO
    ensure_foreground
    wait_for "Yeniden dene" 5 && key KEYCODE_DPAD_CENTER
fi
wait_for "Çayı koydum seni bekliyorum" 20 && on_screen "Dinliyorum" && focused_on "Bitti"
c=$?
shot 79-watch-listening "Sesle yaz: the words appear as they are said, while the channel plays on without its sound" $c

key KEYCODE_DPAD_CENTER
wait_for "Doğruysa gönder" 15 && focused_on "Gönder"
c=$?
shot 80-watch-heard "The message as it was heard: nothing is sent before it has been read" $c

sleep 1
key KEYCODE_DPAD_CENTER
wait_gone "Doğruysa gönder" 10 && wait_for "Çayı koydum seni bekliyorum" 15
friend say "Geliyorum!"
wait_for "Geliyorum!" 15
c=$?
shot 81-watch-said "The message in the chat, said instead of typed" $c

to_write && key KEYCODE_DPAD_CENTER
wait_for "Bir dakika, geliyorum" 10 && focus_to "Sesle yaz" KEYCODE_DPAD_DOWN 8 && key KEYCODE_DPAD_RIGHT KEYCODE_DPAD_CENTER
wait_for "Gönder" 10 && key KEYCODE_DPAD_CENTER KEYCODE_DPAD_RIGHT KEYCODE_DPAD_CENTER
wait_for "Gönder" 5
c=$?
shot 70-watch-typing "The keyboard: letters typed with the remote, the message above them" $c
key KEYCODE_BACK
key KEYCODE_BACK

wait_for "2 kişi" 10 || log "the room did not come back; on screen: $(visible_text)"
focus_to "Katılımcılar" KEYCODE_DPAD_UP 12 && key KEYCODE_DPAD_CENTER
wait_for "Oda sahibi" 10 && on_screen "Odadan çık"
c=$?
shot 71-watch-people "Who is in the room, and the way out" $c
key KEYCODE_BACK
wait_for "Mesaj yaz" 10
key KEYCODE_BACK
wait_gone "Mesaj yaz" 10

said() { friend say "Gördün mü?" && friend react 👏; }
said
again=said shot 72-watch-message "The room closed, the picture whole: a message and a reaction pass over it, focus stays on the video" "after:Gördün mü?"

banner
again=banner shot 73-watch-banner "In a room the player wears Watch Party's colours, and the banner names the room" "after:Cuma gecesi · 2 kişi"

wait_gone "Cuma gecesi · 2 kişi" 20
copy=3
friend_zaps() {
    friend channel "showcase-copy-$copy" "Test pattern 1080p · copy $copy"
    copy=$((7 - copy))
}
friend_zaps
again=friend_zaps shot 74-watch-friend-changes "Yiğit changed the room's channel: this TV finds it in its own list and follows" "after:Yiğit kanalı değiştirdi"

wait_gone "Yiğit kanalı değiştirdi" 20
sleep 2
zap
again=zap shot 75-watch-room-follows "Zümra changes channel: the room follows after 3 seconds, unless Back keeps it to her" "after:3 saniye içinde"

wait_gone "3 saniye içinde" 20
sleep 4
zap
key KEYCODE_BACK
sleep 1
key KEYCODE_DPAD_RIGHT
wait_for "Odaya dön:" 15 && focused_on "Odaya dön:"
c=$?
shot 76-watch-apart "After Back: she watches apart, the chat stays open and the way back has focus" $c
key KEYCODE_BACK
wait_gone "Odaya dön:" 10

friend close
shot 77-watch-closed "Yiğit closed the room: a short word, and the player is ZUMROS TV's own again" "after:Oda kapatıldı"

# The TV is left on its channel, with nothing of Watch Party open: no key brings the invitation.
wait_gone "Oda kapatıldı" 20
sleep 5
invites() { friend close; friend open "Film akşamı"; }
friend open "Film akşamı"
again=invites shot 82-watch-invitation-arrives "Yiğit invites again while the channel plays: the TV says so within seconds, with nothing pressed" "after:Yiğit seni odasına davet etti"
friend close
exec {friend_in}>&-

# --- What only debug builds show: test channels and the metrics overlay ---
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

launch_extras=()
start_fresh "$apk" || { log "reinstall failed"; exit 1; }
wait_for "Yerleşik test kanallarını kullan" 60
close_keyboard
focus_down_to "Yerleşik test kanallarını kullan"
c=$?
shot 46-debug-signin-test-channels "Debug build: sign-in screen with the test-channel button focused" $c

key KEYCODE_DPAD_CENTER
# The channel's name is in the banner for only a few seconds, and a UI dump can take seconds
# while video plays, so the wait may never see it. The metrics overlay stays on screen: its
# video line shows that the 1080p channel plays. The banner is brought back after the wait.
wait_for "Video: 1920" 40 && wait_gone "Kanal yükleniyor" 20
c=$?
[ "$c" = 0 ] || log "test channel did not play; on screen: $(visible_text)"
sleep 3
banner
shot 47-debug-test-mode-metrics "Debug build: test channel with the Test mode label and metrics overlay" $c

# --- What release builds show first: a code to approve, never a password form ---
# Release builds refuse the local Worker's plain http, so the debug build is started the way
# they sign in (`--ez pairing true`); the screens and the requests are the same.

# The code on screen ("7KQ4 - MZ2P"), as it is typed into the panel ("7KQ4-MZ2P").
pairing_code() {
    dump | grep -oE 'text="[A-Z2-9]{4} - [A-Z2-9]{4}"' | head -1 | sed -e 's/^text="//' -e 's/"$//' -e 's/ //g'
}

launch_extras=(--ez showcase true --ez pairing true)
start_fresh "$apk" || { log "reinstall failed"; exit 1; }
wait_for "Onay bekleniyor" 60
c=$?
code=$(pairing_code)
shot 48-pairing-code "Started the way release builds sign in: this TV's code, waiting for the administrator" $c

# The administrator approves the code for Zümra's account, as on the panel's Cihazlar page.
if [ -n "$code" ]; then
    python3 "$here/provision.py" approve-pairing --server "$api" --credentials "$credentials" \
        --code "$code" --user zumra || log "approving the code failed"
else
    log "no code on screen: $(visible_text)"
fi
# The TV asks every five seconds; nothing is pressed on it.
wait_gone "Bu TV hazırlanıyor" 30
c=$?
shot 49-pairing-approved "The code approved in the panel: the TV signs in as Zümra by itself" $c

# The playlist answers after six seconds; then the account's last channel loads.
wait_gone "olarak giriş yapıldı" 40 || log "the sources did not close; on screen: $(visible_text)"
wait_gone "Kanal yükleniyor" 30
sleep 2
banner
again=banner shot 50-pairing-plays "The paired TV plays the account's last channel; nothing was typed on it" "after:Test pattern 1080p"

# --- No network at the first start: the connection screen ---
# The emulator's network is turned off in the system, as pulling the cable or losing Wi-Fi
# would; adb does not travel over it. Which step does it depends on the emulator's image, so
# each is logged with what the system answered.

# The system's default network: its number, or "none". Every line of the long dump is read: a
# command that stopped at the first match would cut adb short, and pipefail calls that a failure.
default_network() {
    adb shell dumpsys connectivity 2>/dev/null | tr -d '\r' | sed -n 's/^ *Active default network: *//p' | head -1
}
offline() { [ "$(default_network)" = none ]; }
online() { [[ "$(default_network)" =~ ^[0-9]+$ ]]; }
wait_until() { # wait_until <command> <seconds>
    local end=$((SECONDS + $2))
    while ((SECONDS < end)); do
        "$1" && return 0
        sleep 1
    done
    return 1
}
# The network interfaces with their flags ("eth0<BROADCAST,MULTICAST,UP,LOWER_UP>"), for the log
# when a step fails. adb's shell may not list them unless it runs as root.
interfaces() {
    local list
    list=$(adb shell ip -o link show 2>/dev/null | tr -d '\r' |
        sed -E 's/^[0-9]+: ([^:@]+)[^<]*<([^>]*)>.*/\1<\2>/' | tr '\n' ' ')
    echo "${list:-not listed without root}"
}
# One line of what a command printed, for the log.
answer() { "$@" 2>&1 | tr -d '\r' | tr '\n' ' '; }

# Ethernet off or on through its own service, which needs no root: setEthernetEnabled is the
# 13th call of IEthernetManager in Android 13 and 14 (packages/modules/Connectivity), and asks
# for NETWORK_SETTINGS, which adb's shell holds.
ethernet_enabled() { answer adb shell service call ethernet 13 i32 "$1"; }

ethernet_switched=0
rooted=0
network_off() {
    adb shell svc wifi disable
    adb shell svc data disable >/dev/null 2>&1 # a TV has no mobile data to turn off
    adb shell cmd connectivity airplane-mode enable
    wait_until offline 10 && return 0

    # A wired network stays up through all of that.
    log "still online (network $(default_network)) with Wi-Fi off: a wired network; turning Ethernet off"
    ethernet_switched=1
    log "the Ethernet service answered: $(ethernet_enabled 0)"
    wait_until offline 15 && return 0

    log "still online (network $(default_network)); taking the interfaces down as root"
    log "adb root: $(answer adb root)"
    # adbd restarts to become root, and drops off adb a moment after the command has returned.
    sleep 3
    adb wait-for-device
    local uid
    uid=$(adb shell id -u 2>&1 | tr -d '\r')
    log "adb's shell runs as uid $uid"
    if [ "$uid" = 0 ]; then
        rooted=1
        log "interfaces down: $(answer adb shell 'for i in eth0 wlan0; do ip link set dev $i down && echo $i; done')"
        wait_until offline 20 && return 0
    fi
    log "interfaces: $(interfaces)"
    return 1
}
network_on() {
    if [ "$rooted" = 1 ]; then
        log "interfaces up: $(answer adb shell 'for i in eth0 wlan0; do ip link set dev $i up && echo $i; done')"
    fi
    [ "$ethernet_switched" = 1 ] && log "the Ethernet service answered: $(ethernet_enabled 1)"
    adb shell cmd connectivity airplane-mode disable
    adb shell svc wifi enable
    adb shell svc data enable >/dev/null 2>&1
    wait_until online 90
}

log "network before: $(default_network)"
if network_off; then
    log "network off: $(default_network)"
    start_fresh "$apk" || log "reinstall failed"
    wait_for "İnternet bağlantısı yok" 60 && focused_on "Tekrar dene"
    c=$?
    shot 51-connection-none "No network at the first start: the connection screen, focus on Try again" $c

    if network_on; then
        log "network on again: $(default_network)"
    else
        log "the network did not return: $(default_network); interfaces: $(interfaces)"
    fi
    wait_gone "İnternet bağlantısı yok" 60 && wait_for "Onay bekleniyor" 60
    c=$?
    shot 52-connection-back "The network returns: the screen leaves by itself and the TV shows its code" $c
else
    log "the emulator's network could not be turned off ($(default_network)); the connection screen is not captured"
    problems=$((problems + 1))
    network_on || true
fi

# --- The mandatory update, which only release builds reach ---
# A debug build checks no release; it shows the screen as a preview, with a made-up offer and
# nothing checked, downloaded or installed. The update covers whatever the app shows below.
update_preview() { # update_preview <state>
    adb shell am force-stop "$pkg"
    launch_extras=(--ez showcase true --es update_preview "$1")
    adb shell am start -W -n "$activity" "${launch_extras[@]}" >/dev/null
    # The brand intro plays over it first.
    sleep 2
}

update_preview offered
wait_for "Yeni sürüm hazır" 30 && focused_on "GÜNCELLE"
c=$?
shot 53-update-offered "A newer release: the update covers the app, focus on GÜNCELLE" $c

update_preview downloading
wait_for "Güncelleme indiriliyor" 30 && focused_on "İndiriliyor"
c=$?
shot 54-update-downloading "Downloading: the percent, the bar and the megabytes; the button waits, with focus" $c

update_preview download_failed
wait_for "Güncelleme indirilemedi" 30 && focused_on "TEKRAR DENE"
c=$?
shot 55-update-download-failed "The download failed: the error stays on the screen, focus on TEKRAR DENE" $c

update_preview not_installed
wait_for "Kurulum tamamlanmadı" 30 && focused_on "TEKRAR DENE"
c=$?
shot 56-update-not-installed "The installation was cancelled: the app and its data are as they were" $c

update_preview unavailable
wait_for "bu cihazda kurulamıyor" 30 && focused_on "TEKRAR DENE"
c=$?
shot 57-update-unavailable "A device that cannot install: the explanation, and a way to go on" $c

key KEYCODE_DPAD_RIGHT
focused_on "Şimdilik devam et"
c=$?
shot 58-update-unavailable-continue "Right from TEKRAR DENE: focus on going on without the update" $c

update_preview not_installed_again
wait_for "Aynı sorun yeniden yaşandı" 30 && focused_on "TEKRAR DENE"
c=$?
shot 59-update-not-installed-again "The same failure again: how long going on puts the update off, focus on TEKRAR DENE" $c

key KEYCODE_DPAD_RIGHT
focused_on "Şimdilik devam et"
c=$?
shot 60-update-not-installed-again-continue "Right from TEKRAR DENE: focus on putting the update off" $c

log "$(wc -l <"$manifest") screenshots, $problems with problems"
exit 0
