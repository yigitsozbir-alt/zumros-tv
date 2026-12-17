#!/usr/bin/env bash
# Tests the launcher check's own logic without a device. check.sh's functions run against a
# stand-in for adb that plays a phone's launcher just after an install, on a clock that moves
# only when the check waits or reads the screen. What the check concludes may depend on what the
# launcher shows and when, never on how fast the machine runs: every case is told three times,
# the third on a slowed machine, and the three tellings must match line for line.
#
#   tools/launcher/check-test.sh        exit status 1 when a case fails
set -uo pipefail

here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=tools/launcher/check.sh
. "$here/check.sh"

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
form=phone
slow=0
bad=0
L=com.google.android.apps.nexuslauncher

# --- The stand-in phone. Its state is in files, so that what a subshell of the check does lasts.

tick() { echo $(($(<"$dev/clock") + $1)) >"$dev/clock"; }
now() { echo "$(<"$dev/clock")"; }
sleep() {
    local s=${1%%.*}
    [ "$s" = "$1" ] || s=$((s + 1))
    tick "$s"
}

# device [ready=<s>] [hang=<app>] [dumpless=<s>] [icons=<a|b|...>] [slow=1]: a phone just after
# the install, at 0 s. Its launcher opens the list of all apps from <ready> s on; the system's
# question whether to wait for <app> stays in front until Wait is pressed; UI dumps fail before
# <dumpless> s; the list holds <icons>; slow=1 makes each UI dump take a real 50 ms besides.
device() {
    local setting ready=0 hang="" dumpless=0 icons="Calendar|Camera|Chrome|Gmail|$label|Maps"
    slow=0
    for setting in "$@"; do
        case $setting in
        ready=*) ready=${setting#*=} ;;
        hang=*) hang=${setting#*=} ;;
        dumpless=*) dumpless=${setting#*=} ;;
        icons=*) icons=${setting#*=} ;;
        slow=*) slow=${setting#*=} ;;
        *) echo "device: unknown setting: $setting" >&2; return 2 ;;
        esac
    done
    dev=$(mktemp -d "$tmp/device.XXXXXX")
    echo 0 >"$dev/clock"
    echo 0 >"$dev/calls"
    echo home >"$dev/screen"
    echo "$ready" >"$dev/ready"
    printf '%s' "$hang" >"$dev/hang"
    echo "$dumpless" >"$dev/dumpless"
    tr '|' '\n' <<<"$icons" >"$dev/icons"
    : >"$dev/actions"
    out=$dev/out
    results=$out/results.tsv
    mkdir -p "$out/ui"
    : >"$results"
    failures=0
}

act() { echo "$(now) $*" >>"$dev/actions"; }

adb() {
    local all=$* calls x y
    calls=$(($(<"$dev/calls") + 1))
    echo "$calls" >"$dev/calls"
    if ((calls > 1000)); then
        echo "stand-in adb: 1000 calls, the check does not stop" >&2
        exit 99
    fi
    case $all in
    "shell wm size") echo "Physical size: 1080x2400" ;;
    "shell dumpsys activity activities") echo "  topResumedActivity=ActivityRecord{7 u0 $L/.NexusLauncherActivity t2}" ;;
    "exec-out screencap -p") act screencap; echo "a picture at $(now) s" ;;
    "shell input keyevent KEYCODE_HOME") act HOME; [ -s "$dev/hang" ] || echo home >"$dev/screen" ;;
    "shell input swipe "*) act swipe; sim_open ;;
    "shell am start -a android.intent.action.ALL_APPS") act intent; sim_open ;;
    "shell input keyevent KEYCODE_ALL_APPS") act key; sim_open ;;
    "shell input tap "*)
        act "${all#shell input }"
        read -r x y <<<"${all#shell input tap }"
        sim_tap "$x" "$y"
        ;;
    exec-out*"uiautomator dump"*)
        act dump
        ((slow)) && command sleep 0.05
        tick 1
        sim_screen
        ;;
    *) echo "stand-in adb: not played: $all" >&2; return 1 ;;
    esac
}

# The list opens once the launcher answers, and not while the system's question is in front.
# On the list a swipe scrolls it, and it is one page here.
sim_open() {
    [ -s "$dev/hang" ] && return 0
    [ "$(<"$dev/screen")" = home ] || return 0
    (($(now) >= $(<"$dev/ready"))) && echo apps >"$dev/screen"
    return 0
}

# Only the question's Wait button does anything here: the hang is over.
sim_tap() {
    if [ -s "$dev/hang" ] && (($1 >= 100 && $1 <= 980 && $2 >= 1420 && $2 <= 1540)); then
        : >"$dev/hang"
    fi
    return 0
}

sim_screen() {
    if (($(now) < $(<"$dev/dumpless"))); then
        echo "DUMP-FAILED ERROR: could not get idle state."
    elif [ -s "$dev/hang" ]; then
        sim_question
    elif [ "$(<"$dev/screen")" = apps ]; then
        sim_list
    else
        sim_home
    fi
}

# sim_icon <text> <left> <top> [<description>]: an icon as Google's launcher lays it out.
sim_icon() {
    printf '<node text="%s" resource-id="%s:id/icon" class="android.widget.TextView" package="%s" content-desc="%s" clickable="true" long-clickable="true" focused="false" bounds="[%d,%d][%d,%d]"/>' \
        "$1" "$L" "$L" "${4-$1}" "$2" "$3" $(($2 + 220)) $(($3 + 260))
}

sim_home() {
    printf '<?xml version="1.0" encoding="UTF-8"?><hierarchy rotation="0">'
    printf '<node class="android.widget.FrameLayout" package="%s" bounds="[0,0][1080,2400]">' "$L"
    printf '<node resource-id="%s:id/workspace" class="android.view.ViewGroup" package="%s" bounds="[0,140][1080,1900]">' "$L" "$L"
    sim_icon Gmail 60 1500
    sim_icon Photos 320 1500
    sim_icon YouTube 580 1500
    printf '</node></node></hierarchy>\n'
}

# The list of all apps, under the launcher's suggestion of the app, which is not its entry.
sim_list() {
    local name i=0 column row
    printf '<?xml version="1.0" encoding="UTF-8"?><hierarchy rotation="0">'
    printf '<node class="android.widget.FrameLayout" package="%s" bounds="[0,0][1080,2400]">' "$L"
    printf '<node resource-id="%s:id/apps_view" class="android.view.ViewGroup" package="%s" bounds="[0,0][1080,2400]">' "$L" "$L"
    sim_icon "$label" 60 300 "Predicted app: $label"
    printf '<node resource-id="%s:id/apps_list_view" class="androidx.recyclerview.widget.RecyclerView" package="%s" bounds="[0,640][1080,2400]">' "$L" "$L"
    while IFS= read -r name; do
        column=$((i % 4))
        row=$((i / 4))
        sim_icon "$name" $((60 + column * 250)) $((660 + row * 300))
        i=$((i + 1))
    done <"$dev/icons"
    printf '</node></node></node></hierarchy>\n'
}

# The system's question about an app that does not answer.
sim_question() {
    printf '<?xml version="1.0" encoding="UTF-8"?><hierarchy rotation="0">'
    printf '<node class="android.widget.FrameLayout" package="android" bounds="[60,860][1020,1580]">'
    printf '<node text="%s" resource-id="android:id/alertTitle" class="android.widget.TextView" package="android" content-desc="" bounds="[100,900][980,1000]"/>' \
        "$(<"$dev/hang") isn't responding"
    printf '<node text="Close app" resource-id="android:id/aerr_close" class="android.widget.Button" package="android" content-desc="" clickable="true" bounds="[100,1300][980,1420]"/>'
    printf '<node text="Wait" resource-id="android:id/aerr_wait" class="android.widget.Button" package="android" content-desc="" clickable="true" bounds="[100,1420][980,1540]"/>'
    printf '</node></hierarchy>\n'
}

# --- Stories and what they must say ---

# story <device settings>: one build's two counts in the list of all apps, as run() makes them
# on a phone, then what the phone went through.
story() {
    device "$@" || return 2
    check debug "icons named $label in the list of all apps" "1" "$(phone_drawer_count "$label")"
    check debug "icons named Leaks in the list of all apps" "0" "$(phone_drawer_count Leaks)"
    echo "clock: $(now) s"
    echo "screen: $(<"$dev/screen"); question: $(<"$dev/hang")"
    echo "kept: $(cd "$out" && for f in *.png; do [ -e "$f" ] && printf '%s ' "$f"; done)"
    echo "the phone's log:"
    cat "$dev/actions"
}

fail() {
    echo "FAIL $*"
    bad=$((bad + 1))
}

# tell <case> <device settings>: the story three times, the third on a slowed machine. The three
# must match line for line.
tell() {
    local name=$1
    shift
    echo "case: $name"
    story "$@" >"$tmp/$name" 2>&1
    story "$@" >"$tmp/$name.again" 2>&1
    story "$@" slow=1 >"$tmp/$name.slow" 2>&1
    if ! cmp -s "$tmp/$name" "$tmp/$name.again" || ! cmp -s "$tmp/$name" "$tmp/$name.slow"; then
        fail "$name: the three tellings differ"
        diff "$tmp/$name" "$tmp/$name.again" | head -20
        diff "$tmp/$name" "$tmp/$name.slow" | head -20
    fi
}

# says <case> <text>...: each text is in the case's story.
says() {
    local name=$1 text
    shift
    for text in "$@"; do
        grep -qF -- "$text" "$tmp/$name" || fail "$name: does not say: $text"
    done
}

# never_says <case> <text>...: none of the texts is in it.
never_says() {
    local name=$1 text
    shift
    for text in "$@"; do
        grep -qF -- "$text" "$tmp/$name" && fail "$name: says: $text"
    done
    return 0
}

# took <case> <from> <to>: the clock at the end of the story is within those seconds.
took() {
    local s
    s=$(sed -n 's/^clock: \([0-9]*\) s$/\1/p' "$tmp/$1")
    if [ -z "$s" ] || ((s < $2 || s > $3)); then
        fail "$1: took ${s:-?} s, not $2 to $3 s"
    fi
}

show() { sed 's/^/    /' "$tmp/$1"; }

ok_icon="debug · icons named $label in the list of all apps: ok"
ok_leaks="debug · icons named Leaks in the list of all apps: ok"

# A launcher that answers at once: the first swipe opens the list, as in most runs.
tell ready ready=0
says ready "$ok_icon" "$ok_leaks" "the list of all apps opened with: swipe"
never_says ready "did not open" "answered after" "Wait pressed"
took ready 1 30

# Runs 49911469224 and 50046993321: after the install the launcher ignored the swipe, the
# all-apps intent and the key for about half a minute, longer than one round of the three.
tell busy ready=35
says busy "$ok_icon" "$ok_leaks" "the launcher answered after"
never_says busy "FAILED"

# A launcher that never opens the list: each count fails once its 120 s are over, says so, and
# keeps what the screen showed. Neither runs on much past its limit.
tell never ready=99999
says never "found [the list did not open within 120 s]" "did not open within 120 s" \
    "in front: $L/.NexusLauncherActivity" "on screen: Gmail|Photos|YouTube" "phone-list-not-opened-1.png"
never_says never "$ok_icon" "$ok_leaks"
took never 240 260

# The first attempt of run 50046993321: the launcher itself hung after boot, and the system
# asked whether to wait for it. The check waits, as its user would, and goes on.
tell hang hang="Pixel Launcher"
says hang "(Pixel Launcher isn't responding|Close app|Wait): Wait pressed" "tap 540 1480" "$ok_icon" "$ok_leaks"
never_says hang "FAILED"

# The same question about ZUMROS TV itself is a fault of the app: never answered, failed at once.
tell own hang="$label"
says own "found [ZUMROS TV is not responding]" "left unanswered" "question: $label"
never_says own "Wait pressed" " tap "
took own 1 30

# A busy launcher may not let uiautomator read it either.
tell dumpless ready=30 dumpless=40
says dumpless "UI dump failed" "on screen: no UI dump" "the launcher answered after" "$ok_icon" "$ok_leaks"
never_says dumpless "unreadable"

# The counts are as they were: a second icon fails, LeakCanary's entry fails, and the launcher's
# suggestion of the app, described as one above every list here, is never counted as an icon.
tell twice icons="Calendar|$label|Gmail|$label"
says twice "debug · icons named $label in the list of all apps: FAILED: expected [1], found [2]" "$ok_leaks"
tell leak icons="Calendar|$label|Leaks"
says leak "$ok_icon" "debug · icons named Leaks in the list of all apps: FAILED: expected [0], found [1]"

# However long the launcher takes within the limit, the list opens; past it, it does not.
for ready in 10 60 110; do
    tell "ready-$ready" ready=$ready
    says "ready-$ready" "$ok_icon" "$ok_leaks"
done
tell late ready=125
says late "found [the list did not open within 120 s]"

if ((bad)); then
    echo "check-test: $bad failed. The busy launcher's story:"
    show busy
    exit 1
fi
echo "check-test: every case passed, each told three times alike"
