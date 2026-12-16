# Helpers for tools/ota-check/run.sh and tv.sh: the app on an emulator, as adb sees it.
# Needs out (the output directory), results (its results.tsv), uipy (the launcher check's
# ui.py, which reads uiautomator dumps) and apksigner. Sourced, not run.

pkg=tv.zumros.app
focuspy=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/focus.py
main=$pkg/.MainActivity
failures=0

# The update screen's titles and buttons, and the app's own first screens behind it (pairing,
# on a TV or a phone, and the screen for no network).
update_texts=("Yeni sürüm hazır" "Güncelleme indiriliyor" "Güncelleme doğrulanıyor" "Güncelleme denetleniyor"
    "Kurulum izni gerekiyor" "Kurulumu onayla" "Güncelleme indirilemedi" "Güncelleme doğrulanamadı"
    "Sürüm bilgisi alınamadı" "Kurulum izni verilmedi" "Kurulum tamamlanmadı" "Güncelleme bu cihazda kurulamıyor"
    "GÜNCELLE" "TEKRAR DENE" "Denetleniyor")
own_texts=("Bu TV hazırlanıyor" "Bu cihaz hazırlanıyor" "İnternet bağlantısı yok")

log() { echo "[ota $(date +%H:%M:%S)] $*"; }

# record <scenario> <check> <status>: "ok", "noted: ..." for what is reported and decides
# nothing, or what went wrong.
record() {
    local status=${3//$'\n'/ / }
    case $status in ok | noted:*) ;; *) failures=$((failures + 1)) ;; esac
    printf '%s\t%s\t%s\n' "$1" "$2" "${status//$'\t'/ }" >>"$results"
    log "$1 · $2: $status"
}

expect() { # expect <scenario> <check> <expected> <found>
    if [ "$3" = "$4" ]; then record "$1" "$2" ok; else record "$1" "$2" "FAILED: expected [$3], found [$4]"; fi
}

verdict() { # verdict <scenario> <check> <command...>: ok when the command succeeds
    local scenario=$1 check=$2
    shift 2
    if "$@"; then record "$scenario" "$check" ok; else record "$scenario" "$check" "FAILED"; fi
}

ui() { python3 "$uipy" "$@"; }

# The UI hierarchy of the focused window. A screen that animates may not go idle at once.
dump() {
    local xml try
    for try in 1 2 3; do
        xml=$(adb exec-out 'f=/sdcard/ota-ui.xml; rm -f $f; r=$(uiautomator dump $f 2>&1); cat $f 2>/dev/null || echo "DUMP-FAILED $r"')
        case $xml in
        "DUMP-FAILED "*) log "UI dump failed (try $try): ${xml#DUMP-FAILED }" >&2; sleep 1 ;;
        *) printf '%s\n' "$xml"; return 0 ;;
        esac
    done
    return 1
}

screen_texts() { dump | ui texts 2>/dev/null; }

# shot <name>: the display as it is, its UI dump, and the texts on it in the log.
shot() {
    adb exec-out screencap -p >"$out/$1.png"
    dump >"$out/ui/$1.xml" || true
    log "shot $1: $(ui texts <"$out/ui/$1.xml" 2>/dev/null | head -14 | paste -sd'|' -)"
}

# first_of <texts on stdin> <candidates...>: the first candidate that some text contains.
first_of() {
    local texts candidate
    texts=$(cat)
    for candidate in "$@"; do
        grep -qF -- "$candidate" <<<"$texts" && { echo "$candidate"; return 0; }
    done
    return 1
}

update_shown() { first_of "${update_texts[@]}"; }
own_shown() { first_of "${own_texts[@]}"; }

wait_text() { # wait_text <text> [seconds]: until a text on screen contains <text>
    local end=$((SECONDS + ${2:-30}))
    while ((SECONDS < end)); do
        screen_texts | grep -qF -- "$1" && return 0
        sleep 1
    done
    return 1
}

# wait_own [seconds]: until the app's own screen is in front, with no update over it.
wait_own() {
    local end=$((SECONDS + ${1:-40})) texts
    while ((SECONDS < end)); do
        texts=$(screen_texts)
        if own_shown <<<"$texts" >/dev/null && ! update_shown <<<"$texts" >/dev/null; then return 0; fi
        sleep 1
    done
    return 1
}

# What is on screen, summarised: "update: <title>", "app: <text>" or "other: <first texts>".
screen_state() {
    local texts found
    texts=$(screen_texts)
    if found=$(update_shown <<<"$texts"); then echo "update: $found"
    elif found=$(own_shown <<<"$texts"); then echo "app: $found"
    else echo "other: $(head -4 <<<"$texts" | paste -sd'|' -)"
    fi
}

focused() { dump | ui focused 2>/dev/null; }

# The activity in front, as the activity manager names it.
resumed() {
    local all line
    all=$(adb shell dumpsys activity activities | tr -d '\r')
    line=$(grep -m1 -F 'topResumedActivity=' <<<"$all") || line=$(grep -m1 -E 'm?ResumedActivity[:=]' <<<"$all")
    grep -oE '[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+' <<<"$line" | head -1
}

wait_resumed() { # wait_resumed <extended regex> [seconds]: until the activity in front matches
    local end=$((SECONDS + ${2:-30}))
    while ((SECONDS < end)); do
        resumed | grep -qE -- "$1" && return 0
        sleep 1
    done
    return 1
}

app_pid() { adb shell pidof "$pkg" | tr -d '\r'; }

launch() { # as a launcher starts the app; a running app comes back to the front
    adb shell am start -n "$main" -a android.intent.action.MAIN -c "android.intent.category.${1:-LAUNCHER}" >/dev/null 2>&1
}

# A new process, as after a restart of the TV or of the app.
fresh_launch() {
    adb shell am force-stop "$pkg"
    sleep 1
    launch "$@"
}

key() { adb shell input keyevent "$@"; sleep 1; }

snap() { adb exec-out screencap -p >"$out/$1.png"; } # the display only, when its UI is never idle

expect_app() { # expect_app <scenario> <check>: the app's own screen is in front, with no update over it
    local found
    found=$(screen_state)
    case $found in app:*) record "$1" "$2" ok ;; *) record "$1" "$2" "FAILED: found [$found]" ;; esac
}

# The installed app's signing certificate, as apksigner reads it from the package Android keeps.
# Needs apksigner (the build tools' apksigner).
installed_cert() {
    local path copy
    path=$(adb shell pm path "$pkg" | tr -d '\r' | sed -n 's/^package://p' | head -1)
    copy=$(mktemp --suffix=.apk)
    adb pull "$path" "$copy" >/dev/null 2>&1 && "$apksigner" verify --print-certs "$copy" | grep -m1 'certificate SHA-256 digest:' | awk '{print $NF}'
    rm -f "$copy"
}

# What Android would start for an intent: resolve_activity <am-style intent arguments...>.
resolve_activity() { adb shell cmd package resolve-activity --brief "$@" | tr -d '\r' | tail -1; }

# launch_facts <package/class>: how the activity is declared, from the manifest of the package
# that holds it (its launch mode decides whether a result reaches the app that started it).
launch_facts() {
    local component=$1 package class path copy
    package=${component%%/*}
    class=${component#*/}
    class=${class##*.}
    path=$(adb shell pm path "$package" | tr -d '\r' | sed -n 's/^package://p' | head -1)
    copy=$(mktemp --suffix=.apk)
    if ! adb pull "$path" "$copy" >/dev/null 2>&1; then
        rm -f "$copy"
        echo "unreadable: $path"
        return 0
    fi
    "$(dirname "$apksigner")/aapt2" dump xmltree --file AndroidManifest.xml "$copy" 2>/dev/null | awk -v want="$class" '
        /E: activity(-alias)? / { if (keep) exit; inside = 1; keep = 0; attrs = ""; next }
        /E: / { if (keep) exit; inside = 0 }
        inside && /A: / {
            line = $0
            sub(/^ *A: (http:\/\/schemas.android.com\/apk\/res\/android:)?/, "", line)
            sub(/\(0x[0-9a-f]+\)/, "", line)
            sub(/ \(Raw: .*$/, "", line)
            attrs = attrs (attrs == "" ? "" : ", ") line
            if (line ~ /^(name|targetActivity)=/ && index(line, want)) keep = 1
        }
        END { if (keep) print attrs; else print "not found" }'
    rm -f "$copy"
}

version_code() { adb shell dumpsys package "$pkg" | tr -d '\r' | grep -m1 -oE 'versionCode=[0-9]+' | cut -d= -f2; }
version_name() { adb shell dumpsys package "$pkg" | tr -d '\r' | grep -m1 -oE 'versionName=[^ ]+' | cut -d= -f2; }

airplane() { # airplane on|off
    adb shell cmd connectivity airplane-mode "$([ "$1" = on ] && echo enable || echo disable)"
    sleep 3
}

# press_label <label...>: moves focus with the D-pad to the first entry that shows one of the
# labels and presses it. Fails when none of them is on screen, or focus does not get there. A key
# that left focus where it was is not pressed again from there while focus.py offers another.
press_label() {
    local try xml step label holder keys k next tried="" last=""
    for try in $(seq 1 20); do
        xml=$(dump) || continue
        for label in "$@"; do
            step=$(python3 "$focuspy" "$label" <<<"$xml")
            [ "$step" = missing ] || break
        done
        case $step in
        done) log "pressing [$label]"; key KEYCODE_DPAD_CENTER; return 0 ;;
        missing) sleep 1 ;;
        nofocus) key KEYCODE_DPAD_DOWN ;;
        "move "*)
            read -r _ holder keys <<<"$step"
            [ "$holder" = "$last" ] || tried=""
            next=""
            for k in $keys; do
                case " $tried " in *" $k "*) ;; *) next=$k; break ;; esac
            done
            if [ -z "$next" ]; then
                tried=""
                next=${keys%% *}
            fi
            tried="$tried $next"
            last=$holder
            log "focus on $holder: $next towards [$label]"
            key "$next"
            ;;
        *) sleep 1 ;;
        esac
    done
    return 1
}

app_crashes() { adb logcat -b crash -d 2>/dev/null | tr -d '\r' | grep -c "Process: $pkg" || true; }

boot_wait() { # boot_wait [seconds]: until the emulator has booted again
    local end=$((SECONDS + ${1:-600}))
    adb wait-for-device
    while ((SECONDS < end)); do
        [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && return 0
        sleep 3
    done
    return 1
}

wake() {
    adb shell input keyevent KEYCODE_WAKEUP
    adb shell wm dismiss-keyguard >/dev/null 2>&1
    sleep 1
}
