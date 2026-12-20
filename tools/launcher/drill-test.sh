#!/usr/bin/env bash
# Tests the launcher drill's own logic without a device. drill.sh, with check.sh's functions,
# runs against a stand-in adb that plays a phone emulator whose launcher can be stopped and
# continued, on a clock that moves only when the drill or the check waits or reads the screen.
# The frozen launcher plays what a hung one does: it opens nothing, its UI dumps fail slowly, a
# first touch is held and then makes the system ask whether to wait for it, and the requests it
# was sent are carried out once it runs again. As on the real emulator (run 50655492635), the
# HOME intent resolves to Google's setup app, a cached process that a stop does not hold, while
# the launcher is the app in front on the home screen.
#
# It checks where the drill refuses to run, and that it then sends no device a command; root
# first and the freezer without root; the probe; the 40 s and 150 s scenarios and their controls;
# each way the drill can fail; and that every way out leaves the launcher running: the drill's
# own timer, its trap on TERM and INT, and the emulator's own timer when the drill is killed
# outright. The main story is told three times, the third on a slowed machine, and the three must
# match line for line. Two cases run on the real clock: the drill's timer, and a drill stopped
# while it waits.
#
#   tools/launcher/drill-test.sh        exit status 1 when a case fails
set -uo pipefail

here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=tools/launcher/drill.sh
. "$here/drill.sh"

tmp=$(mktemp -d)
# DRILL_TEST_KEEP=1 keeps every case's files, for a look at a failure.
if [ -n "${DRILL_TEST_KEEP:-}" ]; then echo "drill-test: the cases' files are in $tmp"; else trap 'rm -rf "$tmp"' EXIT; fi
bad=0
L=com.google.android.apps.nexuslauncher
SETUP=com.google.android.googlesdksetup

# The drill's own timer and clock, kept for the cases on the real clock.
eval "real_$(declare -f drill_now)"
eval "real_$(declare -f schedule_thaw)"
eval "real_$(declare -f await_thaw)"

# --- The stand-in emulator. Its state is in files, so that what a subshell does lasts. ---

get() { cat "$dev/$1"; }
put() { printf '%s' "${*:2}" >"$dev/$1"; }
is() { [ "$(<"$dev/$1")" = "$2" ]; }

# tick <s>: the clock moves on. The drill's timer goes off at its time, even within a step.
tick() {
    local now target due
    now=$(<"$dev/clock")
    target=$((now + $1))
    due=$(<"$dev/thaw_due")
    if [ -n "$due" ] && ((due <= target)); then
        put clock "$due"
        : >"$dev/thaw_due"
        sim_timer
    fi
    put clock "$target"
    sim_events
}
now() { get clock; }
sleep() {
    local s=${1%%.*}
    [ "$s" = "$1" ] || s=$((s + 1))
    tick "$s"
}
drill_now() { echo $(($(<"$dev/clock") * 1000)); }
badb() { adb_real "$@"; }
schedule_thaw() {
    put thaw_due $(($3 / 1000 + $4 + $(<"$dev/timerlag")))
    put thaw_args "$1 $2 $3"
    thaw_job=
}
await_thaw() {
    local due
    due=$(<"$dev/thaw_due")
    [ -z "$due" ] || sleep $((due - $(<"$dev/clock")))
}

# The drill's timer: thaw_on_time, as the drill's background job runs it.
sim_timer() {
    local args
    read -ra args <<<"$(<"$dev/thaw_args")"
    thaw_on_time "${args[@]}" >>"$dev/timer.log" 2>&1
}

# emulator [<setting>=<value>...]: a phone emulator on a GitHub-hosted runner, at 0 s.
#   runner=hosted|selfhosted|local   devices=<serial state>|...   qemu=1   hw=ranchu
#   su=yes|no   adbroot=yes|no   freezer=no|yes|hollow (am freeze that holds nothing)
#   cgroup=readable|unreadable: the freezer's flag for the shell   proc=readable|unreadable: a
#   process's state for root
#   stop=works|ignored   anr=<s from a first touch to the system's question; 0: never>
#   block=<s a first touch waits>   dumpfail=<s a UI dump of the frozen launcher takes to fail>
#   broken=<n: the launcher opens nothing after its n-th thaw; 0: never>
#   die=<n>:<s>   term=<n>:<s>   int=<n>:<s>   hup=<n>:<s>   kill=<n>:<s>: the launcher's process
#   dies, or the drill gets SIGTERM, SIGINT, SIGHUP or SIGKILL, <s> after the start of the n-th
#   freeze
#   timerlag=<s>: the drill's timer goes off that late   screens=ok|broken: screencap's output
#   limit=<s>: the check's limit as it runs, whatever check.sh writes
#   backstop=works|fails: whether a timer left on the emulator starts
#   front=<component>|none: the activity in front, whatever the screen; empty: the launcher's
#   intent=opens|ignored: whether the launcher opens its list for the all-apps intent
#   pidof=<pid>: the launcher's package names this process, which a stop holds, and not the one
#   whose window is in front
#   boothang=<s>: the launcher does not answer from the start until then, as after a boot
#   slow=1: each UI dump also takes a real 50 ms
emulator() {
    local setting key
    dev=$(mktemp -d "$tmp/emulator.XXXXXX")
    mkdir -p "$dev/markers"
    put clock 0
    put calls 0
    put runner hosted
    put devices "emulator-5554 device"
    put qemu 1
    put hw ranchu
    put su yes
    put adbroot yes
    put freezer no
    put cgroup readable
    put proc readable
    put stop works
    put anr 12
    put block 0
    put dumpfail 6
    put broken 0
    put die ""
    put term ""
    put int ""
    put hup ""
    put kill ""
    put timerlag 0
    put screens ok
    put limit 120
    put backstop works
    put front ""
    put intent opens
    put pidof ""
    put boothang 0
    put slow 0
    for setting in "$@"; do
        key=${setting%%=*}
        if [ "$key" = "$setting" ] || [ ! -e "$dev/$key" ]; then
            echo "emulator: unknown setting: $setting" >&2
            return 2
        fi
        put "$key" "${setting#*=}"
    done
    put adbd_uid 2000
    put pid 4321
    put stopped 0
    put kind ""
    put screen home
    put pending ""
    put touched 0
    put anr_at ""
    put answered 0
    put anr_logged 0
    put other S
    put thaws 0
    put freezes 0
    put frozen_at ""
    put thaw_due ""
    put thaw_args ""
    if ! is boothang 0; then
        put stopped 1
        put kind boot
    fi
    : >"$dev/sent"
    : >"$dev/unpinned"
    : >"$dev/actions"
    : >"$dev/timers"
    : >"$dev/timers.ps"
    : >"$dev/events"
    : >"$dev/timer.log"
}

act() { echo "$(<"$dev/clock") $*" >>"$dev/actions"; }

adb_real() {
    local all=$* calls
    [ -e "$dev/dead" ] && return 1
    calls=$(($(<"$dev/calls") + 1))
    put calls "$calls"
    if ((calls > 4000)); then
        echo "stand-in adb: 4000 calls, the drill does not stop" >&2
        exit 99
    fi
    echo "$all" >>"$dev/sent"
    [ "$all" = devices ] || [ "${ANDROID_SERIAL:-}" = emulator-5554 ] || echo "$all" >>"$dev/unpinned"
    case $all in
    devices)
        echo "List of devices attached"
        tr '|' '\n' <"$dev/devices" | sed '/^$/d' | tr ' ' '\t'
        echo
        ;;
    root)
        if is adbroot yes; then
            put adbd_uid 0
            echo "restarting adbd as root"
        else
            echo "adbd cannot run as root in production builds"
        fi
        ;;
    wait-for-device) ;;
    "logcat -d -b events") cat "$dev/events" ;;
    "logcat -b events -c") : >"$dev/events" ;;
    "exec-out screencap -p")
        act screencap
        if is screens ok; then sim_png; fi
        ;;
    exec-out*"uiautomator dump"*) act dump; sim_dump ;;
    "shell su 0 "*)
        if ! is su yes; then
            echo "/system/bin/sh: su: inaccessible or not found" >&2
            return 127
        fi
        sim_command "${all#shell su 0 }" 0
        ;;
    "shell "*) sim_command "${all#shell }" "$(<"$dev/adbd_uid")" ;;
    *)
        echo "stand-in adb: not played: $all" >&2
        return 1
        ;;
    esac
}

# sim_command <command> <uid>: a command of the device's shell, as that user.
sim_command() {
    local cmd=$1 uid=$2
    case $cmd in
    "id -u") echo "$uid" ;;
    "getprop ro.boot.qemu") get qemu ;;
    "getprop ro.kernel.qemu") ;;
    "getprop ro.hardware") get hw ;;
    "getprop ro.product.model") echo sdk_gphone64_x86_64 ;;
    "getprop ro.build.version.sdk") echo 34 ;;
    "getprop ro.build.type") echo userdebug ;;
    "am help")
        echo "Activity manager (activity) commands:"
        if ! is freezer no; then
            echo "  freeze [--sticky] <PROCESS>"
            echo "  unfreeze [--sticky] <PROCESS>"
        fi
        ;;
    "am freeze --sticky $L") sim_freeze ;;
    "am unfreeze --sticky $L") sim_unfreeze ;;
    "cmd package resolve-activity --components -a android.intent.action.MAIN -c android.intent.category.HOME") echo "$SETUP/.DefaultActivity" ;;
    "cmd package query-activities --components -a android.intent.action.MAIN -c android.intent.category.HOME")
        printf '%s\n' "$SETUP/.DefaultActivity" "$L/.NexusLauncherActivity" com.android.settings/.FallbackHome
        ;;
    "pidof $L") if [ -s "$dev/pidof" ]; then get pidof; else get pid; fi ;;
    "pidof $SETUP") echo 1766 ;;
    "settings put "* | "svc power stayon true") ;;
    "kill -STOP "* | "kill -CONT "*)
        if ((uid != 0)); then
            echo "kill: pid ${cmd##* }: Operation not permitted" >&2
            return 1
        fi
        sim_signal "${cmd#kill -}"
        ;;
    "cat /proc/"*"/stat") sim_stat "${cmd#cat /proc/}" ;;
    "cat /sys/fs/cgroup/uid_*/pid_"*"/cgroup.freeze 2>/dev/null") sim_cgroup "${cmd#*pid_}" ;;
    "touch /data/local/tmp/zumros-drill-"*) touch "$dev/markers/${cmd##*/}" ;;
    "rm -f /data/local/tmp/zumros-drill-*") rm -f "$dev/markers/"* ;;
    "rm -f /data/local/tmp/zumros-drill-"*) rm -f "$dev/markers/${cmd##*/}" ;;
    *"setsid sh -c '"*) sim_arm "$cmd" "$uid" ;;
    "ps -A -o ARGS 2>/dev/null || ps -A -f")
        printf '%s\n' ARGS /init zygote64 system_server "$L"
        cat "$dev/timers.ps"
        ;;
    "wm size") echo "Physical size: 1080x2400" ;;
    "dumpsys activity activities")
        case $(<"$dev/front") in
        none) echo "  ResumedActivity: none" ;;
        "") echo "  topResumedActivity=ActivityRecord{7 u0 $L/.NexusLauncherActivity t2}" ;;
        *) echo "  topResumedActivity=ActivityRecord{9 u0 $(<"$dev/front") t5}" ;;
        esac
        ;;
    "input keyevent KEYCODE_HOME") act HOME; sim_home_key ;;
    "input swipe "*) act swipe; sim_touch ;;
    "am start -a android.intent.action.ALL_APPS")
        act intent
        is intent ignored || sim_request
        ;;
    "input keyevent KEYCODE_ALL_APPS") act key; sim_request ;;
    "input tap "*)
        act "tap ${cmd#input tap }"
        # shellcheck disable=SC2086 # x and y
        sim_tap ${cmd#input tap }
        ;;
    *)
        echo "stand-in adb: not played: shell $cmd" >&2
        return 1
        ;;
    esac
}

sim_stat() {
    local pid=${1%/stat} state=S
    is proc readable || return 1
    if [ "$pid" = 1766 ]; then
        echo "1766 (oglesdksetup) S 591 591 0 -1 1077952832 43086 0 0 0 80 40 0 0 20 0 30"
        return 0
    fi
    if [ "$pid" = "$(<"$dev/pidof")" ]; then
        echo "$pid (nexuslauncher:x) $(<"$dev/other") 591 591 0 -1 1077952832 900 0 0 0 10 5 0 0 20 0 8"
        return 0
    fi
    if [ "$pid" != "$(<"$dev/pid")" ]; then
        echo "cat: /proc/$pid/stat: No such file or directory" >&2
        return 1
    fi
    is stopped 1 && is kind signal && state=T
    echo "$pid (ps.nexuslauncher) $state 591 591 0 -1 1077952832 43086 0 0 0 1500 400 0 0 20 0 70"
}

# sim_cgroup <pid>/...: the freezer's flag of the process's cgroup, 1 while Android's freezer
# holds it.
sim_cgroup() {
    local pid=${1%%/*}
    is cgroup readable && [ "$pid" = "$(<"$dev/pid")" ] || return 0
    if is stopped 1 && is kind freezer; then echo 1; else echo 0; fi
}

# The launcher stops, as a process that hangs: it runs nothing until it is continued.
sim_hold() {
    put stopped 1
    put kind "$1"
    put touched 0
    put anr_at ""
    put answered 0
    put anr_logged 0
    put freezes $(($(<"$dev/freezes") + 1))
    put frozen_at "$(<"$dev/clock")"
}

# It runs again: it carries out the requests it was sent, and the system's question goes.
sim_resume() {
    local thaws
    put stopped 0
    put kind ""
    put anr_at ""
    thaws=$(($(<"$dev/thaws") + 1))
    put thaws "$thaws"
    if [ -s "$dev/pending" ]; then
        if is pending apps && ! opens; then put screen home; else put screen "$(<"$dev/pending")"; fi
        put pending ""
    fi
}

sim_signal() { # sim_signal "STOP <pid>..." or "CONT <pid>..."
    local sig=${1%% *} p
    for p in ${1#* }; do
        if [ "$p" = "$(<"$dev/pidof")" ]; then
            case $sig in STOP) put other T ;; CONT) put other S ;; esac
            continue
        fi
        [ "$p" = "$(<"$dev/pid")" ] || continue
        case $sig in
        STOP) is stop works && ! is stopped 1 && sim_hold signal ;;
        CONT) is kind signal && sim_resume ;;
        esac
    done
    return 0
}

sim_freeze() {
    echo "Freezing process $L ($(<"$dev/pid")) sticky=true"
    if is freezer yes && ! is stopped 1; then sim_hold freezer; fi
    return 0
}

sim_unfreeze() {
    echo "Unfreezing process $L ($(<"$dev/pid")) sticky=true"
    if is kind freezer; then sim_resume; fi
    return 0
}

# opens: the launcher opens what it is asked, unless it opens nothing any more.
opens() {
    local broken
    broken=$(<"$dev/broken")
    ((broken == 0 || $(<"$dev/thaws") < broken))
}

sim_home_key() {
    if is stopped 1; then put pending home; else put screen home; fi
}

# The all-apps intent or key: held while the launcher is stopped, carried out after.
sim_request() {
    if is stopped 1; then
        put pending apps
    elif is screen home && opens; then
        put screen apps
    fi
}

# A swipe up. The first touch of a stopped launcher waits, then makes the system ask whether to
# wait for it; the touches after it are dropped.
sim_touch() {
    if is stopped 1; then
        if is touched 0; then
            put touched 1
            is anr 0 || put anr_at $(($(<"$dev/clock") + $(<"$dev/anr")))
            is block 0 || tick "$(<"$dev/block")"
        fi
    elif is screen home && opens; then
        put screen apps
    fi
}

asking() {
    local at
    at=$(<"$dev/anr_at")
    is stopped 1 && [ -n "$at" ] && is answered 0 && (($(<"$dev/clock") >= at))
}

# The Wait button answers the question; the launcher stays stopped.
sim_tap() {
    if asking && (($1 >= 100 && $1 <= 980 && $2 >= 1420 && $2 <= 1540)); then put answered 1; fi
    return 0
}

# A UI dump waits for the screen to be idle, then asks the window in front, which a stopped
# launcher never answers: it fails after a while, unless the launcher runs again meanwhile.
sim_dump() {
    if is slow 1; then command sleep 0.05; fi
    tick 1
    if is stopped 1 && ! asking; then
        tick $(($(<"$dev/dumpfail") - 1))
        if is stopped 1 && ! asking; then
            echo "DUMP-FAILED ERROR: null root node returned by UiTestAutomationBridge."
            return 0
        fi
    fi
    if asking; then
        if is anr_logged 0; then
            echo "am_anr : [0,$(<"$dev/pid"),$L,953794117,Input dispatching timed out]" >>"$dev/events"
            put anr_logged 1
        fi
        sim_question
    elif is screen apps; then
        sim_list
    else
        sim_home
    fi
}

# Events that come with the clock: the launcher's process dies, or the drill is stopped. The part
# of the drill that sends a signal here then waits, as a step on the device would, until the
# drill stops it: it writes its process number to $dev/sender.
sim_events() {
    local name n s
    if is kind boot && (($(<"$dev/clock") >= $(<"$dev/boothang"))); then
        put stopped 0
        put kind ""
        put anr_at ""
        if [ -s "$dev/pending" ]; then
            put screen "$(<"$dev/pending")"
            put pending ""
        fi
    fi
    for name in die term int hup kill; do
        [ -s "$dev/$name" ] || continue
        n=$(cut -d: -f1 <"$dev/$name")
        s=$(cut -d: -f2 <"$dev/$name")
        [ "$(<"$dev/freezes")" = "$n" ] && [ -n "$(<"$dev/frozen_at")" ] || continue
        (($(<"$dev/clock") >= $(<"$dev/frozen_at") + s)) || continue
        put "$name" ""
        case $name in
        die)
            echo "am_kill : [0,$(<"$dev/pid"),$L,600,stop]" >>"$dev/events"
            put pid $(($(<"$dev/pid") + 1))
            put stopped 0
            put kind ""
            put screen home
            ;;
        term | int | hup)
            echo "$BASHPID" >"$dev/sender"
            kill "-${name^^}" "$(<"$dev/drill_pid")"
            [ "$BASHPID" = "$(<"$dev/drill_pid")" ] || command sleep 20
            ;;
        kill)
            touch "$dev/dead"
            # shellcheck disable=SC2046 # one word per process
            kill -KILL $(tree_pids "$(<"$dev/drill_pid")") 2>/dev/null
            ;;
        esac
    done
}

# A timer left on the emulator: when it is due, what it checks and what it does, as the drill
# wrote it.
sim_arm() {
    local job s m action
    is backstop works || return 0
    job=${1#*setsid sh -c \'}
    job=${job%%\'*}
    s=$(sed -n 's/^sleep \([0-9]*\);.*/\1/p' <<<"$job")
    m=$(sed -n 's/.*\[ -e \([^ ]*\) \].*/\1/p' <<<"$job")
    action=$(sed -n 's/.*\] && \(.*\); rm -f .*/\1/p' <<<"$job")
    printf '%s\t%s\t%s\t%s\n' $(($(<"$dev/clock") + s)) "${m##*/}" "$action" "$2" >>"$dev/timers"
    echo "sh -c $job" >>"$dev/timers.ps"
}

# timers_until <s>: the emulator's timers that are due by then go off.
timers_until() {
    local due m action uid
    while IFS=$'\t' read -r due m action uid; do
        ((due <= $1)) && [ -e "$dev/markers/$m" ] || continue
        case $action in
        "kill -CONT "*) ((uid != 0)) || sim_signal "${action#kill -}" ;;
        "am unfreeze --sticky $L") sim_unfreeze >/dev/null ;;
        esac
        rm -f "$dev/markers/$m"
    done <"$dev/timers"
}

sim_png() {
    printf '\x89PNG\r\n\x1a\n\x00\x00\x00\x0dIHDR\x00\x00\x04\x38\x00\x00\x09\x60\x08\x06\x00\x00\x00\x00\x00\x00\x00'
    head -c 2000 /dev/zero
}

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
    printf '</node></node></hierarchy>\n'
}

sim_list() {
    printf '<?xml version="1.0" encoding="UTF-8"?><hierarchy rotation="0">'
    printf '<node class="android.widget.FrameLayout" package="%s" bounds="[0,0][1080,2400]">' "$L"
    printf '<node resource-id="%s:id/apps_view" class="android.view.ViewGroup" package="%s" bounds="[0,0][1080,2400]">' "$L" "$L"
    printf '<node resource-id="%s:id/apps_list_view" class="androidx.recyclerview.widget.RecyclerView" package="%s" bounds="[0,640][1080,2400]">' "$L" "$L"
    sim_icon Calendar 60 660
    sim_icon Camera 310 660
    printf '</node></node></node></hierarchy>\n'
}

sim_question() {
    printf '<?xml version="1.0" encoding="UTF-8"?><hierarchy rotation="0">'
    printf '<node class="android.widget.FrameLayout" package="android" bounds="[60,860][1020,1580]">'
    printf '<node text="Pixel Launcher isn'"'"'t responding" resource-id="android:id/alertTitle" class="android.widget.TextView" package="android" content-desc="" bounds="[100,900][980,1000]"/>'
    printf '<node text="Close app" resource-id="android:id/aerr_close" class="android.widget.Button" package="android" content-desc="" clickable="true" bounds="[100,1300][980,1420]"/>'
    printf '<node text="Wait" resource-id="android:id/aerr_wait" class="android.widget.Button" package="android" content-desc="" clickable="true" bounds="[100,1420][980,1540]"/>'
    printf '</node></hierarchy>\n'
}

# --- Cases and what they must show ---

fail() {
    echo "FAIL $*"
    bad=$((bad + 1))
}

# run_case <case> <emulator settings>: the drill on the stand-in, in the background as CI runs
# it, then what the emulator went through.
run_case() {
    local name=$1 rc
    shift
    emulator "$@" || {
        fail "$name: the emulator cannot be played"
        return
    }
    (
        case $(<"$dev/runner") in
        hosted) export GITHUB_ACTIONS=true RUNNER_ENVIRONMENT=github-hosted CI=true ;;
        selfhosted) export GITHUB_ACTIONS=true RUNNER_ENVIRONMENT=self-hosted CI=true ;;
        local) unset GITHUB_ACTIONS RUNNER_ENVIRONMENT CI ;;
        esac
        unset ANDROID_SERIAL
        [ "$(<"$dev/limit")" = 120 ] || drawer_wait=$(<"$dev/limit")
        echo "$BASHPID" >"$dev/drill_pid"
        drill_main "$dev/out"
    ) >"$tmp/$name" 2>&1 &
    { wait $!; } 2>/dev/null
    rc=$?
    {
        echo "exit: $rc"
        echo "clock: $(<"$dev/clock") s"
        echo "launcher: pid $(<"$dev/pid"), stopped $(<"$dev/stopped"), screen $(<"$dev/screen")"
        echo "timers armed: $(find "$dev/markers" -type f -printf '%f ' | sort)"
        echo "the drill's timer:"
        cat "$dev/timer.log"
        echo "the emulator's log:"
        cat "$dev/actions"
    } >>"$tmp/$name"
    echo "$rc" >"$tmp/$name.rc"
}

exits() { [ "$(<"$tmp/$1.rc")" = "$2" ] || fail "$1: exit status $(<"$tmp/$1.rc"), not $2"; }

says() {
    local name=$1 text
    shift
    for text in "$@"; do
        grep -qF -- "$text" "$tmp/$name" || fail "$name: does not say: $text"
    done
}

never_says() {
    local name=$1 text
    shift
    for text in "$@"; do
        ! grep -qF -- "$text" "$tmp/$name" || fail "$name: says: $text"
    done
}

# result <case> <scenario> <check> <ok|FAILED> [<found>]: results.tsv has that line.
result() {
    awk -F'\t' -v s="$2" -v c="$3" -v r="$4" -v f="${5-}" \
        '$1 == s && $2 == c && $5 == r && (f == "" || index($4, f)) { hit = 1 } END { exit !hit }' "$dev/out/results.tsv" ||
        fail "$1: no line '$2 · $3' with $4${5:+ and found [$5]}"
}

all_ok() {
    local failed
    failed=$(awk -F'\t' '$5 != "ok"' "$dev/out/results.tsv")
    [ -z "$failed" ] || fail "$1: checks failed: $(head -3 <<<"$failed" | tr '\t' ' ' | paste -sd'|' -)"
    [ -s "$dev/out/results.tsv" ] || fail "$1: no results"
}

sent_nothing() { [ ! -s "$dev/sent" ] || fail "$1: sent: $(head -3 "$dev/sent" | paste -sd'|' -)"; }

# sent_only <case> <regex>: every command sent matches it.
sent_only() {
    local extra
    extra=$(grep -vE "$2" "$dev/sent")
    [ -z "$extra" ] || fail "$1: sent more than it may: $(head -3 <<<"$extra" | paste -sd'|' -)"
}

never_sent() { ! grep -qE "$2" "$dev/sent" || fail "$1: sent: $(grep -m1 -E "$2" "$dev/sent")"; }

running() { is stopped 0 || fail "$1: the launcher is still stopped"; }

disarmed() {
    local armed
    armed=$(find "$dev/markers" -mindepth 1 -printf '%f ')
    [ -z "$armed" ] || fail "$1: the emulator's timers are still armed: $armed"
}

show() { sed 's/^/    /' "$tmp/$1"; }

# stopped_with_drill <case>: the part of the drill that sent it the signal stopped with it.
stopped_with_drill() {
    local pid state
    pid=$(<"$dev/sender")
    for _ in 1 2 3 4 5 6 7 8 9 10; do
        state=$(ps -o stat= -p "$pid" 2>/dev/null)
        if [ -z "$state" ] || [[ $state == Z* ]]; then return 0; fi
        command sleep 0.3
    done
    fail "$1: the drill's process $pid still runs after the drill stopped ($state)"
}

# Where it may not run: no device is sent anything, and the refusal says why.
run_case local runner=local
exits local 2
sent_nothing local
says local "Refused, nothing was sent to any device: not a GitHub-hosted runner"
never_says local "cleanup:"
result local where "the drill may run here" FAILED "RUNNER_ENVIRONMENT=unset"

run_case selfhosted runner=selfhosted
exits selfhosted 2
sent_nothing selfhosted
result selfhosted where "the drill may run here" FAILED "RUNNER_ENVIRONMENT=self-hosted"

# The Mi Stick, or any device over the network, is no emulator.
run_case stick devices="192.168.1.20:5555 device"
exits stick 2
sent_only stick '^devices$'
says stick "the one device is not an emulator that is ready: 192.168.1.20:5555"
never_says stick "cleanup:"

run_case two devices="emulator-5554 device|R58M123ABC device"
exits two 2
sent_only two '^devices$'
says two "2 devices attached, not one: emulator-5554 device,R58M123ABC device"

run_case none devices=""
exits none 2
sent_only none '^devices$'
says none "0 devices attached, not one"

run_case offline devices="emulator-5554 offline"
exits offline 2
sent_only offline '^devices$'

# A device on the emulator's port that does not say it is one is not trusted with a freeze.
run_case box qemu="" hw=mt8695
exits box 2
sent_only box '^(devices|shell getprop ro\.(boot|kernel)\.qemu|shell getprop ro\.hardware)$'
says box "emulator-5554 does not say that it is an emulator (qemu: none, hardware: mt8695)"

# No root and no freezer: nothing is frozen, and the drill says so and stops.
run_case nothing su=no adbroot=no freezer=no
exits nothing 3
never_sent nothing 'kill -STOP|am freeze|setsid'
says nothing "su 0 id -u: no answer; asking adbd to run as root" "no way to freeze the launcher: stopped, nothing frozen"
result nothing where "a way to freeze the launcher" FAILED "none: no su"
running nothing

# The main story: su, the probe, S40 and S150 against the check's own function, the controls.
story_su=(anr=12 block=0 dumpfail=6)
run_case su "${story_su[@]}"
exits su 0
all_ok su
running su
disarmed su
result su where "a way to freeze the launcher" ok "root: su 0 runs as uid 0"
result su where "the launcher to freeze" ok "$L/.NexusLauncherActivity, a home app, process 4321"
never_sent su "kill -(STOP|CONT) 1766"
result su where "the check's limit, as check.sh writes it and as it runs" ok "120 s and 120 s"
result su probe "asked for its list while frozen, the launcher does not show it" ok "no list: the UI dump failed"
result su S40 "the launcher is held once frozen" ok T
result su S40 "it is still held when its time is up" ok T
result su S40 "the drill thaws it after" ok "40.0 s"
result su S40 "seconds from the freeze to the open list" ok
result su S150 "the check gave up" ok 1
result su S150 "why" ok "the list did not open within 120 s"
result su S150 "seconds from the freeze to giving up" ok
result su S150 "screens kept, each a PNG of the display (1080x2400) with its UI dump" ok
result su S150 "the drill thaws it after" ok "150.0 s"
result su S150-after "the launcher opens its list at once" ok yes
result su control "the baseline, with no freeze, judged as S40" ok rejected
result su control "S40, judged as S150" ok rejected
result su control "S150, judged as S40" ok rejected
says su "(Pixel Launcher isn't responding|Close app|Wait): Wait pressed" "UI dump failed" \
    "did not open within 120 s:" "phone-list-not-opened-1.png" "probe: what it was asked while frozen, 3 s after the thaw: "
never_says su "Close app pressed" "stopped by SIG"
# Every freeze has its timer on the emulator, armed before it and 30 s after its time.
grep -qF "sleep 90; [ -e /data/local/tmp/zumros-drill-probe ] && kill -CONT 4321" "$dev/timers.ps" || fail "su: no timer for the probe"
grep -qF "sleep 180; [ -e /data/local/tmp/zumros-drill-S150 ] && kill -CONT 4321" "$dev/timers.ps" || fail "su: no timer for S150"
grep -qE '^shell su 0 setsid sh -c' "$dev/sent" || fail "su: the timer does not run as root"
[ ! -s "$dev/unpinned" ] || fail "su: sent without ANDROID_SERIAL: $(head -1 "$dev/unpinned")"

# The controls report a judge that accepts what it should not: S40's own call as the baseline.
(
    drill_out=$dev/out drill_results=$tmp/controls.tsv baseline_dir=$dev/out/S40
    : >"$drill_results"
    controls >/dev/null
    grep -qF $'control\tthe baseline, with no freeze, judged as S40\trejected\taccepted\tFAILED' "$drill_results"
) || fail "controls: a judge that accepts is not reported"

# The same story again, and on a slowed machine: the same lines.
run_case su-again "${story_su[@]}"
run_case su-slow "${story_su[@]}" slow=1
for name in su-again su-slow; do
    cmp -s "$tmp/su" "$tmp/$name" || {
        fail "$name: told differently"
        diff "$tmp/su" "$tmp/$name" | head -20
    }
done

# A launcher that does not answer after the emulator's boot, as the one PR #9 waits for: the
# check's first call waits for it, so that call is no baseline; the next opens at once.
run_case boothang boothang=45
exits boothang 0
all_ok boothang
result boothang S0 "the launcher opens its list at once" ok "call 2: status 0"
grep -qF ': Wait pressed' "$dev/out/S0-1/check.log" 2>/dev/null || fail "boothang: the first call did not wait for the launcher"

# A launcher that never answers: there is no baseline, and nothing is frozen.
run_case nohome boothang=100000
exits nohome 1
result nohome S0 "the launcher opens its list at once" FAILED "no, in 3 calls"
never_sent nohome 'kill -STOP|am freeze|setsid'

# The app in front on the home screen must be a home app, or nothing is frozen.
run_case notahome front=com.example.other/.Main
exits notahome 1
result notahome where "the launcher to freeze" FAILED "com.example.other/.Main, not a home app"
never_sent notahome 'kill -STOP|am freeze|setsid'

run_case nofront front=none
exits nofront 1
result nofront where "the launcher to freeze" FAILED "none"
never_sent nofront 'kill -STOP|am freeze|setsid'

# A process that stops but is not the window in front: the probe's swipe finds the list open, and
# the drill stops before S40. The intent is ignored, as on the real emulator.
run_case elsewhere pidof=4400 intent=ignored
exits elsewhere 3
result elsewhere probe "the launcher is held once frozen" ok T
result elsewhere probe "asked for its list while frozen, the launcher does not show it" FAILED "the list"
never_says elsewhere "S40 ·"

# Google's launcher on the emulator ignored the all-apps intent: the swipe and the key remain.
run_case intentless intent=ignored
exits intentless 0
all_ok intentless

# A timer the emulator does not start: nothing is frozen without it.
run_case unarmed backstop=fails
exits unarmed 3
result unarmed probe "the emulator's own timer is armed before the freeze" FAILED no
never_sent unarmed 'kill -STOP|am freeze'
never_says unarmed "cleanup:"
running unarmed

# Without su, adbd as root; it is asked only once su is not there.
run_case adbroot su=no
exits adbroot 0
all_ok adbroot
result adbroot where "a way to freeze the launcher" ok "root: adbd runs as uid 0 (restarting adbd as root)"
grep -qE '^shell setsid sh -c' "$dev/sent" || fail "adbroot: the timer is not left by adbd as root"
running adbroot

# Without root, Android's freezer, once the probe has shown that it holds the launcher.
run_case freezer su=no adbroot=no freezer=yes
exits freezer 0
all_ok freezer
result freezer where "a way to freeze the launcher" ok "Android's freezer, am freeze --sticky"
result freezer S40 "the launcher is held once frozen" ok "freezer=1"
result freezer S40 "it runs again after the thaw" ok "freezer=0"
running freezer
disarmed freezer

# A freezer whose flag the shell cannot read holds the launcher, but cannot be seen to: the probe
# fails on that, and the drill stops. The probe's timer on the emulator stays armed, for the
# launcher is not seen running again.
run_case unseen su=no adbroot=no freezer=yes cgroup=unreadable
exits unseen 3
result unseen probe "the launcher is held once frozen" FAILED "freezer=unreadable"
result unseen probe "it runs again after the thaw" FAILED "freezer=unreadable"
says unseen "cleanup: the thaw is not confirmed (4321: freezer=unreadable); the emulator's own timer thaws it"
never_says unseen "S40 ·"
[ -e "$dev/markers/zumros-drill-probe" ] || fail "unseen: the probe's timer on the emulator was disarmed"
running unseen

# The same with root, when the process's state cannot be read: never taken for gone.
run_case unread proc=unreadable
exits unread 3
result unread probe "the launcher is held once frozen" FAILED unreadable
says unread "cleanup: the thaw is not confirmed (4321: unreadable)"
never_says unread "S40 ·" "(4321: gone)"
[ -e "$dev/markers/zumros-drill-probe" ] || fail "unread: the probe's timer on the emulator was disarmed"
running unread

# A freezer that holds nothing is found out by the probe: stopped, nothing forced.
run_case hollow su=no adbroot=no freezer=hollow
exits hollow 3
result hollow probe "asked for its list while frozen, the launcher does not show it" FAILED "the list"
result hollow probe "the launcher is held once frozen" FAILED "freezer=0"
says hollow "the probe did not show that the freeze holds the launcher and lets it go: stopped without forcing"
never_says hollow "S40 ·"
running hollow
disarmed hollow

# A stop that does not take is found out the same way.
run_case ignored stop=ignored
exits ignored 3
result ignored probe "the launcher is held once frozen" FAILED S
never_says ignored "S40 ·"
running ignored

# A launcher that never comes back after S40: S40 fails, and the drill stops there.
run_case broken broken=2
exits broken 1
result broken S40 "the list opened" FAILED 1
result broken S40-after "the launcher opens its list at once" FAILED no
never_says broken "S150 ·"
running broken
disarmed broken

# A launcher whose process dies during S40 is not the launcher that was frozen.
run_case died die=2:20
exits died 1
result died S40 "it is the same process throughout" FAILED 4322
result died S40 "it is still held when its time is up" FAILED gone
result died S40 "seconds from the freeze to the open list" FAILED "29.0"
running died

# Android need not ask about a launcher that does not answer. Then the UI dumps fail until the
# thaw, and the all-apps intent sent at the second try opens the list after it, as the check
# before its wait could have: the list opens in time, but the wait did not engage, and S40 fails.
run_case noquestion anr=0
exits noquestion 1
result noquestion S40 "the list opened" ok 0
result noquestion S40 "the check's wait engaged" FAILED "no: 2 tries"
never_says noquestion "): Wait pressed"

# UI dumps of the frozen launcher that take 12 s to fail make a try last 44 s: the try that
# begins at 110 s outlasts the freeze, and the list opens after the thaw. S40 still passes; S150
# fails, for it cannot show that the check gave up at its limit.
run_case slowdumps dumpfail=12
exits slowdumps 1
result slowdumps S40 "the list opened" ok 0
result slowdumps S150 "the check gave up" FAILED 0

# The same, with a launcher that opens nothing after that thaw: the check gives up, but after
# the thaw, at 158 s. Its last try began within the limit, and S150 still fails on the time.
run_case late dumpfail=12 broken=3
exits late 1
result late S150 "the check gave up" ok 1
result late S150 "no try began after the limit" ok "110.0 s"
result late S150 "seconds from the freeze to giving up" FAILED "158.0"

# Screens that are not pictures of the display are not kept screens.
run_case screens screens=broken
exits screens 1
result screens S150 "screens kept, each a PNG of the display (1080x2400) with its UI dump" FAILED "2 kept, 0 of them so"

# A drill whose timer thaws late, as on a stalled runner, cannot show when the launcher was let
# go: the probe fails on it.
run_case lagging timerlag=5
exits lagging 3
result lagging probe "the drill thaws it after" FAILED "65.0 s"

# A check whose limit is not 120 s when it runs is not the check to drill: nothing is frozen.
run_case limit60 limit=60
exits limit60 1
result limit60 where "the check's limit, as check.sh writes it and as it runs" FAILED "120 s and 60 s"
never_sent limit60 'kill -STOP|am freeze|setsid'

# --- The judges and the rules for a process's state, on their own ---

# judged <expected status> <judge> <dir> <args...> -- <key=value>...: the judge on made-up facts;
# a later value of a key replaces an earlier one.
judged() {
    local want=$1 judge=$2 d=$3 args=() got
    shift 3
    while [ "$1" != -- ]; do
        args+=("$1")
        shift
    done
    shift
    mkdir -p "$d"
    printf '%s\n' "$@" | awk -F= '!($1 in v) { k[++n] = $1 } { v[$1] = $0 } END { for (i = 1; i <= n; i++) print v[k[i]] }' >"$d/facts"
    if "$judge" "$d" J "${args[@]}" quiet; then got=0; else got=1; fi
    [ "$got" = "$want" ] || fail "judges: $judge ${args[*]} on [$*]: status $got, not $want"
}
display=1080x2400
open_ok=(rc=0 why= ms=60000 tries=5 last_try_ms= waits=1 waits_said=1 dumpfails=3 rounds=1 opened_said=yes answered_said=yes limit_said=no kept=0 kept_good=0)
d=$tmp/judges
judged 0 judge_open "$d" 40 120 -- "${open_ok[@]}"
judged 0 judge_open "$d" 40 120 -- "${open_ok[@]}" ms=40000
judged 1 judge_open "$d" 40 120 -- "${open_ok[@]}" ms=39999
judged 0 judge_open "$d" 40 120 -- "${open_ok[@]}" ms=119999
judged 1 judge_open "$d" 40 120 -- "${open_ok[@]}" ms=120000
judged 1 judge_open "$d" 40 120 -- "${open_ok[@]}" rc=1
judged 1 judge_open "$d" 40 120 -- "${open_ok[@]}" tries=3 waits=0 waits_said=0 rounds=0 answered_said=no
judged 0 judge_open "$d" 40 120 -- "${open_ok[@]}" tries=4 waits=0 waits_said=0 rounds=0
judged 0 judge_open "$d" 40 120 -- "${open_ok[@]}" tries=3 waits=0 waits_said=0 rounds=1 answered_said=no
judged 0 judge_open "$d" 40 120 -- "${open_ok[@]}" tries=2 waits=1 rounds=0 answered_said=no
judged 1 judge_open "$d" 40 120 -- "${open_ok[@]}" opened_said=no
judged 1 judge_open "$d" 40 120 -- "${open_ok[@]}" waits_said=0
judged 1 judge_open "$d" 40 120 -- "${open_ok[@]}" answered_said=no
giveup_ok=(rc=1 "why=the list did not open within 120 s" ms=121000 tries=9 last_try_ms=119000 waits=1 waits_said=1 dumpfails=9 rounds=2 opened_said=no answered_said=no limit_said=yes kept=2 kept_good=2)
judged 0 judge_giveup "$d" 150 -- "${giveup_ok[@]}"
judged 0 judge_giveup "$d" 150 -- "${giveup_ok[@]}" ms=120000 last_try_ms=120999
judged 1 judge_giveup "$d" 150 -- "${giveup_ok[@]}" ms=119999
judged 0 judge_giveup "$d" 150 -- "${giveup_ok[@]}" ms=149999
judged 1 judge_giveup "$d" 150 -- "${giveup_ok[@]}" ms=150000
judged 1 judge_giveup "$d" 150 -- "${giveup_ok[@]}" rc=0
judged 1 judge_giveup "$d" 150 -- "${giveup_ok[@]}" "why=the list did not open within 60 s"
judged 1 judge_giveup "$d" 150 -- "${giveup_ok[@]}" last_try_ms=121000
judged 1 judge_giveup "$d" 150 -- "${giveup_ok[@]}" last_try_ms=
judged 1 judge_giveup "$d" 150 -- "${giveup_ok[@]}" limit_said=no
judged 1 judge_giveup "$d" 150 -- "${giveup_ok[@]}" kept=0 kept_good=0
judged 1 judge_giveup "$d" 150 -- "${giveup_ok[@]}" kept_good=1

# rule <expected status> <rule> <states>
rule() {
    local got
    if "$2" "$3"; then got=0; else got=1; fi
    [ "$got" = "$1" ] || fail "rules: $2 [$3]: status $got, not $1"
}
for w in T "T T" freezer=1; do rule 0 held_ok "$w"; done
for w in "" S R gone unreadable freezer=0 freezer=unreadable "T S" "T unreadable"; do rule 1 held_ok "$w"; done
for w in S R D gone freezer=0 "S gone"; do rule 0 released_ok "$w"; done
for w in "" T unreadable freezer=1 freezer=unreadable Z "S T"; do rule 1 released_ok "$w"; done
for w in S R D freezer=0; do rule 0 running_ok "$w"; done
for w in "" gone T unreadable freezer=unreadable "S gone"; do rule 1 running_ok "$w"; done

# proc_state reads the kernel's letter after the process's name, which may hold ") ".
for pair in "4321 (ps.nexuslauncher) T 591 0|T" "4321 (a) b) S 1 2|S" \
    "cat: /proc/4321/stat: No such file or directory|gone" "|unreadable" \
    "cat: /proc/4321/stat: Permission denied|unreadable" "error: closed|unreadable"; do
    said=${pair%|*}
    got=$(
        method=su
        as_root() { [ -z "$said" ] || echo "$said"; }
        proc_state 4321
    )
    [ "$got" = "${pair#*|}" ] || fail "rules: proc_state on [$said]: $got, not ${pair#*|}"
done

# Stopped by TERM or INT during S150: the trap thaws at once and disarms the timers.
run_case term term=3:60
exits term 143
says term "stopped by SIGTERM" "cleanup: the launcher runs (4321: S); the emulator's timers are disarmed"
never_says term "S150 · the check gave up"
running term
disarmed term
stopped_with_drill term

run_case int int=2:10
exits int 130
says int "stopped by SIGINT" "cleanup: the launcher runs"
running int
disarmed int
stopped_with_drill int

# SIGHUP while the check's call waits on the frozen launcher, and while the drill itself waits in
# the probe.
run_case hup hup=2:30
exits hup 129
says hup "stopped by SIGHUP" "cleanup: the launcher runs"
running hup
disarmed hup
stopped_with_drill hup

run_case hup-probe hup=1:5
exits hup-probe 129
says hup-probe "stopped by SIGHUP" "cleanup: the launcher runs"
never_says hup-probe "probe · "
running hup-probe
disarmed hup-probe

# Killed outright during S150: no trap runs and the launcher stays stopped, until the emulator's
# own timer goes off, 30 s after the freeze's time.
run_case killed kill=3:60
exits killed 137
is stopped 1 || fail "killed: the launcher was thawed although nothing could"
frozen_at=$(<"$dev/frozen_at")
timers_until $((frozen_at + 179))
is stopped 1 || fail "killed: the emulator's timer went off early"
timers_until $((frozen_at + 180))
running killed
disarmed killed

# --- On the real clock: the drill's timer, and a drill stopped while it waits ---

# The timer thaws at its time from the freeze, though it is set 0.4 s after it, and records when.
emulator
(
    unset -f sleep
    drill_now() { real_drill_now; }
    schedule_thaw() { real_schedule_thaw "$@"; }
    await_thaw() { real_await_thaw; }
    method=su launcher_pkg=$L frozen_pids=4321
    mkdir -p "$dev/out/t"
    sim_signal "STOP 4321"
    t0=$(drill_now)
    command sleep 0.4
    schedule_thaw "$dev/out/t" timer "$t0" 1
    await_thaw
) >"$tmp/timer" 2>&1
at=$(sed -n 's/^at_ms=//p' "$dev/out/t/thaw" 2>/dev/null)
if [ -z "$at" ] || ((at < 950 || at > 1300)); then fail "timer: thawed ${at:-no} ms after the freeze, not 1 s"; fi
running timer
says timer "timer: thawed"

# TERM while the drill waits for a call and its timer is set for 30 s: the trap stops the timer
# and thaws at once.
emulator
(
    unset -f sleep
    drill_now() { real_drill_now; }
    schedule_thaw() { real_schedule_thaw "$@"; }
    method=su launcher_pkg=$L frozen_pids=4321 frozen_ever=1
    install_traps
    mkdir -p "$dev/out/t"
    sim_signal "STOP 4321"
    schedule_thaw "$dev/out/t" waiting "$(drill_now)" 30
    echo "$thaw_job" >"$dev/timer_pid"
    sleep 60 &
    check_job=$!
    wait "$check_job"
) >"$tmp/waiting" 2>&1 &
waiting=$!
start=$(real_drill_now)
command sleep 0.5
kill -TERM "$waiting"
wait "$waiting"
rc=$?
took=$(($(real_drill_now) - start))
[ "$rc" = 143 ] || fail "waiting: exit status $rc, not 143"
((took < 5000)) || fail "waiting: the trap took ${took} ms"
running waiting
[ ! -e "$dev/out/t/thaw" ] || fail "waiting: the stopped timer thawed too"
! kill -0 "$(<"$dev/timer_pid")" 2>/dev/null || fail "waiting: the timer still runs"
says waiting "stopped by SIGTERM" "cleanup: the launcher runs"

if ((bad)); then
    echo "drill-test: $bad failed. The main story:"
    show su
    exit 1
fi
echo "drill-test: every case passed; the main story told three times alike"
