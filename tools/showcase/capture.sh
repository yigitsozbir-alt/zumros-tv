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
# test-channel button; shots 43-44 show those. Needs adb with one emulator or device, and on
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
shot 06-player-banner "The shared source opens by itself: its first channel plays, with the banner, the logo and the clock" "after:Test pattern 1080p (live HLS)"

wait_gone "Test pattern 1080p (live HLS)" 15
c=$?
shot 07-player-fullscreen "Full-screen video, nothing over it" $c

# --- The channel panel, and playback's states as channels are changed ---
open_channel_list && focused_on "Test pattern 1080p (live HLS)"
c=$?
shot 08-channel-panel "Channel panel over the playing video, focus on the playing channel" $c

key KEYCODE_DPAD_DOWN
focused_on "Test pattern 720p (MPEG-TS)"
c=$?
shot 09-channel-panel-focus "Channel panel: focus moved, the playing marker stays on channel 1" $c

# Channel 2 is a 6-second MPEG-TS file; over HTTP it isn't looped, so it soon ends.
# The banner hides a few seconds after the press, so this shot is taken without the usual pauses.
t0=$(date +%s%N)
adb shell input dpad keyevent KEYCODE_DPAD_CENTER
shot 10-channel-switched "Channel 2 chosen: the panel closes and the banner shows it at once" "after:Test pattern 720p (MPEG-TS)"
log "shot 10 finished $(( ($(date +%s%N) - t0) / 1000000 )) ms after the key press was sent"

wait_for "Bu yayın sona erdi." 30 && focused_on "Tekrar dene"
c=$?
shot 11-error-stream-ended "Playback error: the stream ended (a 6-second test file); Retry has focus" $c

# Up and Down change channel under the error panel too.
key KEYCODE_DPAD_UP
wait_for "Kanal yükleniyor" 10
c=$?
shot 12-player-loading-channel "Channel up to a slow channel: the banner shows Loading channel" $c

wait_for "Arabelleğe alınıyor" 40
c=$?
shot 13-player-buffering "Slow connection: the buffering indicator" $c

key KEYCODE_DPAD_UP
wait_for "Bağlantıyı kontrol et." 45 && focused_on "Tekrar dene"
c=$?
shot 14-error-no-connection "Playback error: server unreachable (Retry focused)" $c

key KEYCODE_DPAD_RIGHT
focused_on "Kanal listesi"
c=$?
shot 15-error-channel-list-focused "Playback error: focus on Channel list" $c

key KEYCODE_DPAD_UP
wait_for "şu anda kullanılamıyor" 30
c=$?
shot 16-error-unavailable "Playback error: stream missing (HTTP 404)" $c

key KEYCODE_DPAD_UP
wait_for "desteklenmiyor." 30
c=$?
shot 17-error-unsupported "Playback error: unsupported format (DASH)" $c

key KEYCODE_DPAD_UP
wait_for "kopya korumalı (DRM)" 30
c=$?
shot 18-error-protected "Playback error: copy-protected stream (DRM)" $c

key KEYCODE_DPAD_UP
wait_for "copy 1" 15
wait_gone "Kanal yükleniyor" 20
sleep 2
open_channel_list && focused_on "copy 1"
c=$?
shot 19-channel-panel-scrolled "Channel panel reopened lower down, on the playing channel 8" $c

# --- Categories, a channel's options, search ---
key KEYCODE_DPAD_LEFT
wait_for "Kategoriler" 10 && focused_on "Tüm kanallar"
c=$?
shot 20-categories "Left from a channel: the categories in the same panel, focus on the one shown" $c

focus_to "Ara" KEYCODE_DPAD_UP 10
c=$?
shot 21-categories-search-focused "Above the categories: Search and Settings; focus on Search" $c

focus_to "Error states" KEYCODE_DPAD_DOWN 10 && key KEYCODE_DPAD_CENTER
wait_gone "Kategoriler" 10
focused_on "Missing stream (HTTP 404)"
c=$?
shot 22-category-chosen "The Error states category, focus on its first channel" $c

open_options && focused_on "Favorilere ekle"
c=$?
shot 23-channel-options "OK held on a channel: its options in a dialog of their own" $c

focus_to "Kanal bilgisi" KEYCODE_DPAD_DOWN 8 && key KEYCODE_DPAD_CENTER
wait_for "Yayın akışı kimliği" 10 && focused_on "Kapat"
c=$?
shot 24-channel-info "Channel information" $c

key KEYCODE_DPAD_CENTER
wait_gone "Yayın akışı kimliği" 10
focused_on "Missing stream (HTTP 404)" || log "focus did not return to the channel; focused: $(focused_text)"
open_options && focus_to "Numarayı değiştir" KEYCODE_DPAD_DOWN 8 && key KEYCODE_DPAD_CENTER
wait_for "için yeni numara" 10
c=$?
shot 25-channel-number "Change number: typed on the dialog's own number keys" $c

key KEYCODE_BACK
ensure_foreground
wait_gone "için yeni numara" 10
focused_on "Missing stream (HTTP 404)" || log "focus did not return to the channel; focused: $(focused_text)"

to_search_icon && key KEYCODE_DPAD_CENTER
wait_for "Kanal Ara" 10 && focused_is "A"
c=$?
shot 26-search-empty "Search: the panel's own keys, focus on the first" $c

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
shot 27-search-typed "Search: copy typed with the remote, the results beside the keys" $c

focus_to "copy" KEYCODE_DPAD_LEFT 8
c=$?
shot 28-search-result-focused "Search: focus on a result" $c

key KEYCODE_BACK
ensure_foreground
wait_gone "Kanal Ara" 10
focused_on "Missing stream (HTTP 404)"
c=$?
shot 29-search-closed "Back from search: focus returns to the channel focused before it" $c

# --- Settings, and the sources and account behind them ---
to_search_icon && key KEYCODE_DPAD_RIGHT
focused_on "Ayarlar" && key KEYCODE_DPAD_CENTER
wait_for "Görüntü oranı" 10 && focused_on "Görüntü"
c=$?
shot 30-settings-display "Settings: Display, focus on the section's name" $c

key KEYCODE_DPAD_RIGHT
focused_on "Görüntü oranı" && key KEYCODE_DPAD_CENTER
wait_for "Görüntü ekranı doldurur" 10
c=$?
shot 31-settings-display-changed "Settings: OK on Aspect ratio changes it at once (Fill)" $c
# Back to Fit, so the video in the later shots is whole.
for _ in 1 2 3; do
    on_screen "Görüntünün tamamı görünür" && break
    key KEYCODE_DPAD_CENTER
done

key KEYCODE_DPAD_LEFT
focus_to "Oynatma" KEYCODE_DPAD_DOWN 3 && wait_for "Arabellek" 10
c=$?
shot 32-settings-playback "Settings: Playback" $c

focus_to "Uygulama" KEYCODE_DPAD_DOWN 3 && wait_for "Kaynaklar ve hesap" 10
c=$?
shot 33-settings-app "Settings: App" $c

focus_to "Cihaz" KEYCODE_DPAD_DOWN 3 && wait_for "Uygulama belleği sınırı" 15
c=$?
shot 34-settings-device "Settings: Device, as the device itself reports" $c

key KEYCODE_DPAD_RIGHT
focus_to "H.26" KEYCODE_DPAD_DOWN 20
c=$?
shot 35-settings-device-decoders "Settings: Device, down among the video decoders" $c

key KEYCODE_DPAD_LEFT
focus_to "Tanılama" KEYCODE_DPAD_DOWN 3 && wait_for "Kanal sayısı" 10
c=$?
shot 36-settings-diagnostics "Settings: Diagnostics" $c

key KEYCODE_DPAD_RIGHT
focus_to "Oynatma durumu" KEYCODE_DPAD_DOWN 8
c=$?
shot 37-settings-diagnostics-playback "Settings: Diagnostics, down to what is playing" $c

key KEYCODE_DPAD_LEFT
focus_to "Uygulama" KEYCODE_DPAD_UP 4 && key KEYCODE_DPAD_RIGHT
focused_on "Kaynaklar ve hesap" && key KEYCODE_DPAD_CENTER
wait_for "Zümra olarak giriş yapıldı" 10 && focused_on "Showcase test patterns"
c=$?
shot 38-sources "Sources and account: the shared source, marked Playing, has focus" $c

focus_to "Başka bir cihazda giriş yap" KEYCODE_DPAD_DOWN 4 && key KEYCODE_DPAD_CENTER
wait_for "Kod: " 15
c=$?
shot 39-sources-device-code "Sign in another device: a one-time code for the other device's sign-in" $c

focus_to "Çıkış yap" KEYCODE_DPAD_DOWN 3 && key KEYCODE_DPAD_CENTER
wait_for "Bu cihazdan çıkış yapılsın mı?" 10 && focused_on "Vazgeç"
c=$?
shot 40-sources-sign-out "Sign out asks first, and starts on Cancel" $c

key KEYCODE_DPAD_CENTER
wait_gone "Bu cihazdan çıkış yapılsın mı?" 10
key KEYCODE_BACK
ensure_foreground
wait_gone "olarak giriş yapıldı" 10
focused_on "Kaynaklar ve hesap"
c=$?
shot 41-settings-after-sources "Back from the sources: Settings again, on the row that opened them" $c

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
shot 42-restart-resumes-channel "Restart while signed in: the last channel resumes at once" $c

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
shot 43-debug-signin-test-channels "Debug build: sign-in screen with the test-channel button focused" $c

key KEYCODE_DPAD_CENTER
# The channel's name is in the banner for only a few seconds, and a UI dump can take seconds
# while video plays, so the wait may never see it. The metrics overlay stays on screen: its
# video line shows that the 1080p channel plays. The banner is brought back after the wait.
wait_for "Video: 1920" 40 && wait_gone "Kanal yükleniyor" 20
c=$?
[ "$c" = 0 ] || log "test channel did not play; on screen: $(visible_text)"
sleep 3
banner
shot 44-debug-test-mode-metrics "Debug build: test channel with the Test mode label and metrics overlay" $c

log "$(wc -l <"$manifest") screenshots, $problems with problems"
exit 0
