#!/usr/bin/env bash
# Tests the launcher drill's own logic without a device. drill.sh, with check.sh's functions,
# runs against a stand-in adb that plays a phone emulator whose launcher can be stopped and
# continued, on a clock that moves only when the drill or the check waits or reads the screen.
#
# The frozen launcher plays what Android 14 does with one (AOSP; the real emulator, run
# 50657018831): a touch of its window waits up to 30 s; 5 s after the first, Android logs that it
# does not respond (am_anr), among other apps' events, and later asks whether to wait for it. Wait leaves it frozen and
# makes Android ask again 5 s later; the Home key closes the question, which ends the process
# ("user request after error"), and a new launcher process starts on the home screen. Continued
# after an ANR, the process is traced for a moment (t). Its UI dumps fail slowly, and the
# requests it was sent are carried out once it runs again. As on the real emulator (run
# 50655492635), the HOME intent resolves to Google's setup app, while the launcher is the app in
# front on the home screen.
#
# It checks where the drill refuses to run, and that it then sends no device a command; root
# first and the freezer without root; the probe; S40, S150 and their controls; the check's limit,
# when Android never ends the launcher; each way the drill can fail; that a timer left armed by
# one freeze is never let go off in a later one; the rehearsals of the ways a drill ends; and that
# every way out leaves the launcher running: the drill's own timer, its trap on TERM, INT and HUP,
# and the emulator's own timer when the drill is killed outright. A cancelled run is played as
# the runner plays it: the process that reads the drill's output exits, and the drill is not
# told; then drill.sh --after-cancel stops what is left of it and thaws what it froze. The main
# story is told three times, the third on a slowed machine, and the three must match line for
# line. Two cases run on the real clock: the drill's timer, and a drill stopped while it waits.
#
#   tools/launcher/drill-test.sh        exit status 1 when a case fails
set -uo pipefail

here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=tools/launcher/drill.sh
. "$here/drill.sh"

L=com.google.android.apps.nexuslauncher
SETUP=com.google.android.googlesdksetup
# A rehearsal's drill runs this script, on the same stand-in emulator (the entry below).
hold_script=$here/drill-test.sh

# The drill's own timer and clock, kept for the cases on the real clock.
eval "real_$(declare -f drill_now)"
eval "real_$(declare -f schedule_thaw)"
eval "real_$(declare -f await_thaw)"

# --- The stand-in emulator. Its state is in files, so that what a subshell or another process
# does lasts. ---

get() { cat "$dev/$1"; }
put() { printf '%s' "${*:2}" >"$dev/$1"; }
is() { [ "$(<"$dev/$1")" = "$2" ]; }

# tick <s>: the clock moves on, never back. The drill's timer goes off at its time, even within
# a step, after what came before it; then what comes with the clock.
tick() {
    local target due
    target=$(($(<"$dev/clock") + $1))
    due=$(<"$dev/thaw_due")
    if [ -n "$due" ] && ((due <= target)); then
        (($(<"$dev/clock") >= due)) || put clock "$due"
        : >"$dev/thaw_due"
        sim_events
        sim_timer
    fi
    (($(<"$dev/clock") >= target)) || put clock "$target"
    sim_events
}
now() { get clock; }
# A fraction of a second counts as a whole one.
sleep() {
    local s=${1%%.*} f=''
    [ "$s" = "$1" ] || f=${1#*.}
    [[ $f =~ [1-9] ]] && s=$((s + 1))
    tick "$s"
}
drill_now() { echo $(($(<"$dev/clock") * 1000)); }
# The drill's own commands, bounded as its timeout bounds them: a touch waits no longer.
badb() { touch_bound=$adb_bound adb_real "$@"; }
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
#   stop=works|ignored
#   anr=<s from a first touch of the frozen window to Android's ANR event; 0: none>
#   ask=<s from a first touch to Android's question; 0: never>
#   reask=<s from Wait to the question again; 0: never again>
#   block=<s a touch of a frozen window waits>   dumpfail=<s a UI dump of it takes to fail>
#   traced=<s>[,<s>...]: how long the launcher is traced (t) once continued after an ANR, per
#   freeze; the last value holds for the later ones
#   waitkills=1: Wait ends the launcher   skew=<s>: the device's clock is that far ahead
#   broken=<n: the launcher opens nothing after its n-th thaw; 0: never>
#   die=<n>:<s>   term=<n>:<s>   int=<n>:<s>   hup=<n>:<s>   kill=<n>:<s>: the launcher's process
#   dies, or the drill gets SIGTERM, SIGINT, SIGHUP or SIGKILL, <s> after the start of the n-th
#   freeze
#   cancel=<n>:<s>[:stuck]: <s> after the start of the n-th freeze the run is cancelled: the
#   process that reads the drill's output exits; with stuck, the drill also goes no further, as
#   one that waits
#   timerlag=<s>: the drill's timer goes off that late   screens=ok|broken: screencap's output
#   limit=<s>: the check's limit as it runs, whatever check.sh writes
#   backstop=works|fails|dead: a timer left on the emulator starts, does not start, or is listed
#   but never goes off
#   backstoplag=<s>: a timer left on the emulator goes off that much later (earlier, when less
#   than 0)
#   listing=works|fails: whether the emulator lists the drill's markers
#   front=<component>|none: the activity in front, whatever the screen; empty: the launcher's
#   intent=opens|ignored: whether the launcher opens its list for the all-apps intent
#   pidof=<pid>: the launcher's package names this process, which a stop holds, and not the one
#   whose window is in front
#   boothang=<s>: the launcher does not answer from the start until then, as after a boot
#   slow=1: each UI dump also takes a real 50 ms
#   homekey=<s>: each Home key takes that long
#   linger=<n>: what the step after a cancel kills is still listed for that many looks, as a
#   kernel ends a process in its own time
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
    put anr 5
    put ask 20
    put reask 5
    put block 30
    put dumpfail 6
    put traced 1
    put waitkills 0
    put skew 0
    put broken 0
    put die ""
    put term ""
    put int ""
    put hup ""
    put kill ""
    put cancel ""
    put timerlag 0
    put screens ok
    put limit 120
    put backstop works
    put backstoplag 0
    put listing works
    put front ""
    put intent opens
    put pidof ""
    put boothang 0
    put slow 0
    put homekey 0
    put linger 0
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
    put anr_due ""
    put anr_logged 0
    put ask_at ""
    put traced_until ""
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
    : >"$dev/fired"
    : >"$dev/log.events"
    : >"$dev/log.main"
    : >"$dev/timer.log"
}

act() { echo "$(<"$dev/clock") $*" >>"$dev/actions"; }

# sim_log <buffer> <text> [<s>]: a line of Android's log, stamped as logcat -v epoch shows it, on
# the device's clock (the stand-in's, plus skew).
sim_log() {
    printf '%d.%03d  %s\n' $((1766000000 + ${3:-$(<"$dev/clock")} + $(<"$dev/skew"))) 0 "$2" >>"$dev/log.$1"
}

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
    "logcat -b main -b system -b crash -b events -c") : >"$dev/log.events" && : >"$dev/log.main" ;;
    "logcat -d -v epoch -b events") cat "$dev/log.events" ;;
    "logcat -d -v epoch -s zumros-drill") grep -F ' zumros-drill: ' "$dev/log.main" ;;
    "logcat -d -v epoch -b main -b system -b crash") cat "$dev/log.main" ;;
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

# The drill's listing of its markers, word for word.
# shellcheck disable=SC2016 # the command as the drill sends it
listing='for f in /data/local/tmp/zumros-drill-*; do [ -e "$f" ] && echo "${f##*/}"; done; echo listed'

# sim_command <command> <uid>: a command of the device's shell, as that user.
sim_command() {
    local cmd=$1 uid=$2 p f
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
    "kill -0 "*)
        p=${cmd#kill -0 }
        if [ "$p" = "$(<"$dev/pid")" ] || [ "$p" = 1766 ] || [ "$p" = "$(<"$dev/pidof")" ]; then
            ((uid == 0)) && return 0
            echo "kill: $p: Operation not permitted" >&2
        else
            echo "kill: $p: No such process" >&2
        fi
        return 1
        ;;
    "cat /proc/"*"/stat") sim_stat "${cmd#cat /proc/}" ;;
    "cat /sys/fs/cgroup/uid_*/pid_"*"/cgroup.freeze 2>/dev/null") sim_cgroup "${cmd#*pid_}" ;;
    "touch /data/local/tmp/zumros-drill-"*) touch "$dev/markers/${cmd##*/}" ;;
    "rm -f /data/local/tmp/zumros-drill-*") rm -f "$dev/markers/"* ;;
    "rm -f /data/local/tmp/zumros-drill-"*) rm -f "$dev/markers/${cmd##*/}" ;;
    "$listing")
        is listing works || return 1
        for f in "$dev/markers"/*; do [ -e "$f" ] && echo "${f##*/}"; done
        echo listed
        ;;
    "log -t zumros-drill "*) sim_log main "2000  2000 I zumros-drill: ${cmd#log -t zumros-drill }" ;;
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
    "input keyevent KEYCODE_HOME")
        act HOME
        sim_home_key
        is homekey 0 || tick "$(<"$dev/homekey")"
        ;;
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

# A process's state: T while a stop holds it, t while it is traced, else S.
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
    if is stopped 1 && is kind signal; then state=T; elif is stopped 1 && is kind traced; then state=t; fi
    echo "$pid (ps.nexuslauncher) $state 591 591 0 -1 1077952832 43086 0 0 0 1500 400 0 0 20 0 70"
}

# sim_cgroup <pid>/...: the freezer's flag of the process's cgroup, 1 while Android's freezer
# holds it; nothing for a process that is gone.
sim_cgroup() {
    local pid=${1%%/*}
    is cgroup readable && [ "$pid" = "$(<"$dev/pid")" ] || return 0
    if is stopped 1 && is kind freezer; then echo 1; else echo 0; fi
}

# per_freeze <setting>: the setting's value for the freeze under way: the n-th of its comma list,
# or its last.
per_freeze() {
    local list n
    IFS=, read -ra list <<<"$(<"$dev/$1")"
    n=$(<"$dev/freezes")
    ((n >= 1)) || n=1
    if ((n <= ${#list[@]})); then echo "${list[n - 1]}"; else echo "${list[-1]}"; fi
}

# The launcher stops, as a process that hangs: it runs nothing until it is continued.
sim_hold() {
    put stopped 1
    put kind "$1"
    put touched 0
    put anr_due ""
    put anr_logged 0
    put ask_at ""
    put freezes $(($(<"$dev/freezes") + 1))
    put frozen_at "$(<"$dev/clock")"
}

# It is continued: its window answers again, so Android's question goes and is not asked again.
# After an ANR, Android's debugger holds it for a while first (t).
sim_resume() {
    local t
    put ask_at ""
    put anr_due ""
    t=$(per_freeze traced)
    if is anr_logged 1 && is kind signal && ((t > 0)); then
        put kind traced
        put traced_until $(($(<"$dev/clock") + t))
        return 0
    fi
    sim_run
}

# It runs again: it carries out the requests it was sent.
sim_run() {
    put stopped 0
    put kind ""
    put thaws $(($(<"$dev/thaws") + 1))
    if [ -s "$dev/pending" ]; then
        if is pending apps && ! opens; then put screen home; else put screen "$(<"$dev/pending")"; fi
        put pending ""
    fi
}

# sim_kill <reason>: Android ends the launcher's process; a new one starts on the home screen.
sim_kill() {
    local pid
    pid=$(<"$dev/pid")
    sim_log events "520   539 I am_kill : [0,$pid,$L,0,$1]"
    sim_log events "520  2206 I am_proc_died: [0,$pid,$L,0,2]"
    put pid $((pid + 1))
    put stopped 0
    put kind ""
    put screen home
    put pending ""
    put ask_at ""
    put anr_due ""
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

# Android asks whether to wait for the launcher.
asking() {
    local at
    at=$(<"$dev/ask_at")
    is stopped 1 && [ -n "$at" ] && (($(<"$dev/clock") >= at))
}

# The Home key closes the system's dialogs. Closed so, Android's question ends the app it asks
# about: AppNotRespondingDialog sends FORCE_CLOSE, "user request after error".
sim_home_key() {
    if asking; then
        sim_kill "user request after error"
    elif is stopped 1; then
        put pending home
    else
        put screen home
    fi
}

# The all-apps intent or key: held while the launcher is stopped, carried out after.
sim_request() {
    if is stopped 1; then
        put pending apps
    elif is screen home && opens; then
        put screen apps
    fi
}

# hold_touch: a touch of a stopped window waits for it, as Android's injection does, up to its
# limit or the bound the drill gives the command, whichever is less; it ends once the launcher
# runs again.
hold_touch() {
    local left
    left=$(<"$dev/block")
    if [ -n "${touch_bound:-}" ] && ((touch_bound < left)); then left=$touch_bound; fi
    while ((left > 0)) && is stopped 1; do
        tick 1
        left=$((left - 1))
    done
}

# A swipe up. While Android asks, the question's window takes it. The first touch of a stopped
# launcher waits, and makes Android find it not responding and ask; the touches after it are
# dropped, and none is carried out after.
sim_touch() {
    asking && return 0
    if is stopped 1; then
        if is touched 0; then
            put touched 1
            # Android's log tells of other apps too.
            sim_log events "520   539 I am_kill : [0,998,com.example.other,955,empty #17]"
            sim_log events "520  6377 I am_anr  : [0,999,com.example.busy,1,Input dispatching timed out (busy)]"
            is anr 0 || put anr_due $(($(<"$dev/clock") + $(<"$dev/anr")))
            is ask 0 || put ask_at $(($(<"$dev/clock") + $(<"$dev/ask")))
            hold_touch
        fi
    elif is screen home && opens; then
        put screen apps
    fi
}

# The question's Wait button: the launcher stays stopped, and Android asks again a while later.
sim_tap() {
    if asking && (($1 >= 100 && $1 <= 980 && $2 >= 1420 && $2 <= 1540)); then
        if is waitkills 1; then
            sim_kill "user request after error"
        elif is reask 0; then
            put ask_at ""
        else
            put ask_at $(($(<"$dev/clock") + $(<"$dev/reask")))
        fi
    fi
    return 0
}

# A UI dump waits for the screen to be idle, then asks the window in front, which a stopped
# launcher never answers: it fails after a while, unless the launcher runs again or Android's
# question comes meanwhile.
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
        sim_question
    elif is screen apps; then
        sim_list
    else
        sim_home
    fi
}

# Android's ANR event, stamped at its time.
sim_anr() {
    local due
    due=$(<"$dev/anr_due")
    [ -n "$due" ] && is anr_logged 0 && (($(<"$dev/clock") >= due)) || return 0
    sim_log events "520  6377 I am_anr  : [0,$(<"$dev/pid"),$L,885767749,Input dispatching timed out (8e2a1f0 $L/$L.NexusLauncherActivity is not responding. Waited 5004ms for MotionEvent(deviceId=-1, action=DOWN, pointers=[0: (540.0, 1320.0)]), policyFlags=0x6b000000)]" "$due"
    put anr_logged 1
}

# Events that come with the clock: the emulator's timers, Android's ANR event, the end of a trace
# or of a hang after boot, the launcher's process dying, or the drill being stopped. The part of
# the drill that sends a signal here then waits, as a step on the device would, until the drill
# stops it: it writes its process number to $dev/sender.
sim_events() {
    local clock name n s third others
    clock=$(<"$dev/clock")
    timers_until "$clock"
    sim_anr
    if is kind traced && ((clock >= $(<"$dev/traced_until"))); then sim_run; fi
    if is kind boot && ((clock >= $(<"$dev/boothang"))); then
        put stopped 0
        put kind ""
        put ask_at ""
        if [ -s "$dev/pending" ]; then
            put screen "$(<"$dev/pending")"
            put pending ""
        fi
    fi
    for name in die term int hup kill cancel; do
        [ -s "$dev/$name" ] || continue
        n=$(cut -d: -f1 <"$dev/$name")
        s=$(cut -d: -f2 <"$dev/$name")
        third=$(cut -s -d: -f3 <"$dev/$name")
        [ "$(<"$dev/freezes")" = "$n" ] && [ -n "$(<"$dev/frozen_at")" ] || continue
        ((clock >= $(<"$dev/frozen_at") + s)) || continue
        put "$name" ""
        case $name in
        die) sim_kill stop ;;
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
        cancel)
            touch "$dev/cancelled"
            kill "$(<"$dev/reader_pid")" 2>/dev/null
            if [ "$third" = stuck ]; then
                # Every process of the drill stops, this one last.
                others=$(tree_pids "$(<"$dev/drill_pid")" | grep -vx "$BASHPID" | paste -sd' ' -)
                echo "$others $BASHPID" >"$dev/stuck_pids"
                # shellcheck disable=SC2086 # one word per process
                kill -STOP $others 2>/dev/null
                kill -STOP "$BASHPID"
            fi
            ;;
        esac
    done
}

# A timer left on the emulator: when it is due, what it checks and what it does, as the drill
# wrote it.
sim_arm() {
    local job s m action
    is backstop fails && return 0
    job=${1#*setsid sh -c \'}
    job=${job%%\'*}
    s=$(sed -n 's/^sleep \([0-9]*\);.*/\1/p' <<<"$job")
    m=$(sed -n 's/.*\[ -e \([^ ]*\) \].*/\1/p' <<<"$job")
    action=$(sed -n 's/.*\] && \(.*\); rm -f .*/\1/p' <<<"$job")
    printf '%s\t%s\t%s\t%s\n' $(($(<"$dev/clock") + s + $(<"$dev/backstoplag"))) "${m##*/}" "$action" "$2" >>"$dev/timers"
    echo "sh -c $job" >>"$dev/timers.ps"
}

# timers_until <s>: the emulator's timers that are due by then and still armed go off, and say so
# in $dev/fired.
timers_until() {
    local due m action uid
    is backstop dead && return 0
    while IFS=$'\t' read -r due m action uid; do
        ((due <= $1)) && [ -e "$dev/markers/$m" ] || continue
        case $action in
        "kill -CONT "*) ((uid != 0)) || sim_signal "${action#kill -}" ;;
        "am unfreeze --sticky $L") sim_unfreeze >/dev/null ;;
        esac
        rm -f "$dev/markers/$m"
        echo "$1 $m" >>"$dev/fired"
    done <"$dev/timers"
}

# at_clock <s>: the clock is then, for the cases that go on after the drill has ended.
at_clock() {
    put clock "$1"
    sim_events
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

# A rehearsal's drill (drill.sh's hold_child runs this script with --hold): drill.sh --hold, on
# the stand-in emulator of the case that started it. Its own timer waits on the real clock, so
# that the drill that started it ends it first.
if [ "${1:-}" = --hold ]; then
    dev=${DRILL_TEST_DEV:?}
    shift
    schedule_thaw() {
        command sleep 600 &
        thaw_job=$!
    }
    await_thaw() {
        [ -z "$thaw_job" ] || wait "$thaw_job"
        thaw_job=
    }
    drill_hold "$@"
    exit $?
fi

# The workflow's step after a cancel (drill.sh --after-cancel), on the stand-in emulator of the
# case that runs it.
if [ "${1:-}" = --after-cancel ]; then
    dev=${DRILL_TEST_DEV:?}
    shift
    eval "real_$(declare -f drill_left)"
    kill() {
        [ "$1" != -KILL ] || printf '%s\n' "${@:2}" >>"$dev/killed"
        builtin kill "$@"
    }
    drill_left() {
        if [ -s "$dev/killed" ] && ! is linger 0; then
            put linger $(($(<"$dev/linger") - 1))
            cat "$dev/killed"
        else
            real_drill_left "$@"
        fi
    }
    drill_after_cancel "$@"
    exit $?
fi

tmp=$(mktemp -d)
# DRILL_TEST_KEEP=1 keeps every case's files, for a look at a failure.
if [ -n "${DRILL_TEST_KEEP:-}" ]; then echo "drill-test: the cases' files are in $tmp"; else trap 'rm -rf "$tmp"' EXIT; fi
bad=0

# --- Cases and what they must show ---

fail() {
    echo "FAIL $*"
    bad=$((bad + 1))
}

# as_runner: the environment of the case's runner, for the subshell that calls it.
as_runner() {
    case $(<"$dev/runner") in
    hosted) export GITHUB_ACTIONS=true RUNNER_ENVIRONMENT=github-hosted CI=true ;;
    selfhosted) export GITHUB_ACTIONS=true RUNNER_ENVIRONMENT=self-hosted CI=true ;;
    local) unset GITHUB_ACTIONS RUNNER_ENVIRONMENT CI ;;
    esac
    unset ANDROID_SERIAL
    export DRILL_TEST_DEV=$dev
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
        as_runner
        child_bound=10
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
        echo "timers that went off: $(paste -sd' ' "$dev/fired")"
        echo "the drill's timer:"
        cat "$dev/timer.log"
        echo "the emulator's log:"
        cat "$dev/actions"
    } >>"$tmp/$name"
    echo "$rc" >"$tmp/$name.rc"
}

# run_after <case>: the workflow's step after a cancel, drill.sh --after-cancel, as the runner
# starts it: a process of its own, on the case's runner, with the drill's out-dir.
run_after() {
    local name=$1
    (
        as_runner
        exec bash "$hold_script" --after-cancel "$dev/out"
    ) >"$tmp/$name.after" 2>&1
    echo "$?" >"$tmp/$name.after.rc"
    {
        echo "launcher: pid $(<"$dev/pid"), stopped $(<"$dev/stopped"), screen $(<"$dev/screen")"
        echo "timers armed: $(find "$dev/markers" -type f -printf '%f ' | sort)"
    } >>"$tmp/$name.after"
}

# run_cancel_case <case> <emulator settings with cancel=>: the drill as CI runs it, its output
# read by another process, the emulator action's, until the run is cancelled: that process exits
# and the drill is not told. The drill dies on a line it cannot write, or, stuck, goes no further.
# Then the step after a cancel.
run_cancel_case() {
    local name=$1 n=0 reader
    shift
    emulator "$@" || {
        fail "$name: the emulator cannot be played"
        return
    }
    (
        as_runner
        child_bound=10
        echo "$BASHPID" >"$dev/drill_pid"
        until [ -s "$dev/reader_pid" ]; do command sleep 0.05; done
        drill_main "$dev/out"
    ) 2>&1 | cat >"$tmp/$name" &
    reader=$!
    echo "$reader" >"$dev/reader_pid"
    until [ -e "$dev/cancelled" ] || ((n >= 600)); do
        command sleep 0.1
        n=$((n + 1))
    done
    [ -e "$dev/cancelled" ] || fail "$name: the run was never cancelled"
    # A drill that is not stuck dies on its next line; give it 10 s.
    n=0
    while kill -0 "$(<"$dev/drill_pid")" 2>/dev/null && [ ! -s "$dev/stuck_pids" ] && ((n < 100)); do
        command sleep 0.1
        n=$((n + 1))
    done
    run_after "$name"
    n=0
    while kill -0 "$(<"$dev/drill_pid")" 2>/dev/null && ((n < 50)); do
        command sleep 0.1
        n=$((n + 1))
    done
    if kill -0 "$(<"$dev/drill_pid")" 2>/dev/null; then
        echo "the drill still ran after the step" >>"$tmp/$name.after"
        # shellcheck disable=SC2046 # one word per process
        kill -KILL $(tree_pids "$(<"$dev/drill_pid")") 2>/dev/null
    fi
    { wait "$reader"; } 2>/dev/null
    { wait; } 2>/dev/null
}

# after_case <case> <record, its lines joined with |, or none> <emulator settings>: the step after
# a cancel alone, with that record of the drill's.
after_case() {
    local name=$1 state=$2
    shift 2
    emulator "$@" || {
        fail "$name: the emulator cannot be played"
        return
    }
    mkdir -p "$dev/out"
    : >"$dev/out/results.tsv"
    [ "$state" = none ] || tr '|' '\n' <<<"$state" >"$dev/out/state"
    run_after "$name"
}

after_exits() { [ "$(<"$tmp/$1.after.rc")" = "$2" ] || fail "$1: the step after the cancel exits $(<"$tmp/$1.after.rc"), not $2"; }

after_says() {
    local name=$1 text
    shift
    for text in "$@"; do
        grep -qF -- "$text" "$tmp/$name.after" || fail "$name: the step after the cancel does not say: $text"
    done
}

# gone_all <case> <pid>...: none of these processes runs any more.
gone_all() {
    local name=$1 p st
    shift
    for p in "$@"; do
        st=$(cat "/proc/$p/stat" 2>/dev/null) || continue
        st=${st##*) }
        [ "${st%% *}" = Z ] || fail "$name: process $p of the drill still runs (${st%% *})"
    done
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

# failed_only <case> <scenario · check>...: the checks that failed are these and no others.
failed_only() {
    local name=$1 got want
    shift
    got=$(awk -F'\t' '$5 != "ok" { print $1 " · " $2 }' "$dev/out/results.tsv" | sort)
    want=$(printf '%s\n' "$@" | sort)
    [ "$got" = "$want" ] || fail "$name: failed [$(paste -sd'|' <<<"$got")], not [$(paste -sd'|' <<<"$want")]"
}

# fact_is <case> <dir> <key> <value>: what the judges read of a call or a freeze.
fact_is() {
    local got
    got=$(fact "$dev/out/$2" "$3")
    [ "$got" = "$4" ] || fail "$1: $2's $3 is [$got], not [$4]"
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

# fired_only <case> [<marker>...]: the emulator's timers that went off are these and no others.
fired_only() {
    local name=$1 got want
    shift
    got=$(cut -d' ' -f2 "$dev/fired" | sort | paste -sd' ' -)
    want=$(printf '%s\n' "$@" | sed '/^$/d' | sort | paste -sd' ' -)
    [ "$got" = "$want" ] || fail "$name: the emulator's timers that went off: [$got], not [$want]"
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

# The main story: su, the probe, S40 and S150 against the check's own function, the controls,
# and the rehearsals. In S40 the drill thaws the launcher 4 s after the check pressed Wait,
# before Android asks again; in S150 Android asks again 5 s after Wait, and the check's next
# Home key closes the question, which ends the launcher.
run_case su
exits su 0
all_ok su
running su
disarmed su
result su where "a way to freeze the launcher" ok "root: su 0 runs as uid 0"
result su where "the launcher to freeze" ok "$L/.NexusLauncherActivity, a home app, process 4321"
never_sent su "kill -(STOP|CONT) 1766"
result su where "the check's limit, as check.sh writes it and as it runs" ok "120 s and 120 s"
result su probe "asked for its list while frozen, the launcher does not show it" ok "no list: the UI dump failed"
result su probe "that UI dump ended before the thaw" ok "19.0 s"
result su probe "it runs again after the thaw" ok "S, 1.0 s after the thaw; first read: t"
result su S40 "nothing frozen before is held, and no earlier timer is armed" ok "4321: S; markers: none"
result su S40 "the launcher is held once frozen" ok T
result su S40 "it is still held when its time is up" ok T
result su S40 "the drill thaws it after" ok "40.0 s"
result su S40 "it runs again after the thaw" ok "S, 1.0 s after the thaw; first read: t"
result su S40 "it is the same process throughout" ok 4321
result su S40 "the check's wait engaged" ok "yes: 2 tries, Wait pressed 1 times"
result su S40 "seconds from the freeze to the open list" ok "47.0"
result su S150 "nothing frozen before is held, and no earlier timer is armed" ok "4321: S; markers: none"
result su S150 "Android finds it not responding" ok 1
result su S150 "the system asks, and the check presses Wait" ok "1 times, 1 in its log"
result su S150 "Android ends the frozen launcher" ok "user request after error"
result su S150 "the end comes with one of the check's Home keys" ok "ended at 41.0 s, the check's Home key at 41.0 s, 5.0 s after its Wait"
result su S150 "a new launcher process opens the list" ok "status 0, said yes, process 4322"
result su S150 "seconds from the freeze to the open list" ok "47.0"
result su S150 "the drill's timer comes after" ok "150.0 s"
result su S150 "nothing is left of the frozen process by then" ok gone
result su S150-after "the launcher opens its list at once" ok yes
result su control "the baseline, with no freeze, judged as S40" ok rejected
result su control "S40, judged as S150" ok rejected
result su control "S150, judged as S40" ok rejected
result su abort-int "the drill that holds it frozen ends with its status" ok 130
result su abort-int "its exit trap thaws the launcher, and says so" ok yes
result su abort-int "the launcher runs again" ok "4322: S"
result su abort-int "no timer is left on the emulator" ok none
result su abort-term "the drill that holds it frozen ends with its status" ok 143
result su abort-error "the drill that holds it frozen ends with its status" ok 1
result su abort-error "its exit trap thaws the launcher, and says so" ok yes
result su abort-kill "the drill that holds it frozen ends with its status" ok 137
result su abort-kill "nothing thaws it in the drill's place" ok T
result su abort-kill "the emulator's own timer thaws it" ok "running at 40.0 s"
awk -F'\t' '$1 == "abort-kill" && $2 == "the emulator'"'"'s own timer thaws it" && $4 != "running at 40.0 s" { exit 1 }' "$dev/out/results.tsv" ||
    fail "su: abort-kill's timer row says more than when the launcher ran"
result su abort-kill "no timer is left on the emulator" ok none
result su abort-kill-after "the launcher opens its list at once" ok yes
result su end "nothing the drill froze is held, and the launcher runs" ok "4321 4322: gone S; the launcher, 4322: S"
fact_is su S150 kill_ms 41000
printf '%s\n' "     8.0 s  am_anr: 4321 does not respond" "    41.0 s  am_kill: 4321 ended: user request after error" \
    "    41.0 s  am_proc_died: 4321" | cmp -s - "$dev/out/S150/android.txt" ||
    fail "su: S150's events from Android are not these three: $(paste -sd'|' "$dev/out/S150/android.txt")"
fact_is su S150 homes "0-0,41000-41000"
fact_is su S40 limit_said no
fact_is su S150 limit_said no
fact_is su S150 offset_ms 1766000000000
says su "(Pixel Launcher isn't responding|Close app|Wait): Wait pressed" \
    "am_anr: 4321 does not respond" "am_kill: 4321 ended: user request after error" \
    "probe: what it was asked while frozen, 3 s after the thaw: " "stopped by SIGINT" "stopped by SIGTERM" \
    "the rehearsal fails here on purpose" "cleanup: nothing the drill froze is held (4321 4322: gone S); the emulator's timers are disarmed"
never_says su "Close app pressed" "did not open within" "not confirmed"
grep -qE '  am_kill: 4321 ended: user request after error$' "$tmp/su" || fail "su: Android's reason is not told as Android gives it"
grep -qE '^\[drill\] stopped by SIG' "$tmp/su" && fail "su: the drill itself was stopped"
# Every freeze has its timer on the emulator, armed before it and 30 s after its time; only the
# one of the rehearsal that kills its drill goes off.
for timer in "sleep 90; [ -e /data/local/tmp/zumros-drill-probe ] && kill -CONT 4321" \
    "sleep 70; [ -e /data/local/tmp/zumros-drill-S40 ] && kill -CONT 4321" \
    "sleep 180; [ -e /data/local/tmp/zumros-drill-S150 ] && kill -CONT 4321" \
    "sleep 90; [ -e /data/local/tmp/zumros-drill-abort-int ] && kill -CONT 4322" \
    "sleep 40; [ -e /data/local/tmp/zumros-drill-abort-kill ] && kill -CONT 4322"; do
    grep -qF "$timer" "$dev/timers.ps" || fail "su: no timer: $timer"
done
fired_only su zumros-drill-abort-kill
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
run_case su-again
run_case su-slow slow=1
for name in su-again su-slow; do
    cmp -s "$tmp/su" "$tmp/$name" || {
        fail "$name: told differently"
        diff "$tmp/su" "$tmp/$name" | head -20
    }
done

# The check's limit, which the real emulator does not reach: an Android that asks again 6 s after
# Wait, after the check's next Home key, never has its question closed, and the launcher stays
# frozen. The check gives up at its limit, keeps the screen, and says why; S150, which expects
# Android to end the launcher, fails.
run_case limit reask=6
exits limit 1
fact_is limit S150 rc 1
fact_is limit S150 why "the list did not open within 120 s"
fact_is limit S150 limit_said yes
fact_is limit S150 kept 1
fact_is limit S150 kept_good 1
ms=$(fact "$dev/out/S150" ms)
last=$(fact "$dev/out/S150" last_try_ms)
((ms >= 120000 && ms < 150000)) || fail "limit: the check gave up $ms ms after the freeze"
((last < 120000)) || fail "limit: a try began $last ms after the call's start, past the limit"
result limit S150 "Android ends the frozen launcher" FAILED "not ended"
says limit "did not open within 120 s:" "phone-list-not-opened-1.png"
failed_only limit "S150 · Android ends the frozen launcher" "S150 · the end comes with one of the check's Home keys" \
    "S150 · a new launcher process opens the list" "S150 · seconds from the freeze to the open list" \
    "S150 · nothing is left of the frozen process by then"
running limit
disarmed limit

# The same with Home keys that take a second, as each takes some time on the emulator: the check's
# last try began when its Home key began, not when it ended.
run_case slowhome reask=6 homekey=1
exits slowhome 1
fact_is slowhome S150 limit_said yes
trace=$dev/out/S150/trace.tsv
last_home=$(grep -sE $'\tshell input keyevent KEYCODE_HOME$' "$trace" | tail -1 | cut -f1)
trace_start=$(head -1 "$trace" 2>/dev/null | cut -f1)
if [[ ! $last_home =~ ^[0-9]+$ || ! $trace_start =~ ^[0-9]+$ ]]; then
    fail "slowhome: S150's trace has no Home key"
else
    awk -F'\t' '$4 == "shell input keyevent KEYCODE_HOME" && $2 > $1 { found = 1 } END { exit !found }' "$trace" ||
        fail "slowhome: no Home key took time"
    want=$((last_home - trace_start))
    fact_is slowhome S150 last_try_ms "$want"
    ((want < 120000)) || fail "slowhome: a try began $want ms after the call's start, past the limit"
fi

# The same where Android never asks again, and the check's UI dumps fail instead.
run_case noreask reask=0
exits noreask 1
fact_is noreask S150 rc 1
fact_is noreask S150 limit_said yes
fact_is noreask S150 kept_good "$(fact "$dev/out/S150" kept)"
ms=$(fact "$dev/out/S150" ms)
((ms >= 120000 && ms < 150000)) || fail "noreask: the check gave up $ms ms after the freeze"
says noreask "UI dump failed" "did not open within 120 s:" "trying again in 5 s"

# Screens that are not pictures of the display are not kept screens.
run_case screens reask=6 screens=broken
exits screens 1
fact_is screens S150 kept 1
fact_is screens S150 kept_good 0

# A Wait that ends the launcher by itself: the end does not come with a Home key of the check.
run_case waitkills waitkills=1
exits waitkills 1
result waitkills S150 "Android ends the frozen launcher" ok
result waitkills S150 "the end comes with one of the check's Home keys" FAILED "ended at 36.0 s; the check's Home keys at: 0.0 s 41.0 s"

# A device clock 7 s ahead of the runner's: Android's times are put on the drill's clock.
run_case skew skew=7
exits skew 0
all_ok skew
fact_is skew S150 kill_ms 41000

# A launcher still traced 10 s after S40's thaw: S40 cannot show it running again and leaves its
# timer on the emulator armed, which would go off 5 s into S150. The drill removes it before
# S150 freezes anything, and S150 is told as in the main story.
run_case traced traced=1,11
exits traced 1
failed_only traced "S40 · it runs again after the thaw"
result traced S40 "it runs again after the thaw" FAILED "t, 10.0 s after the thaw"
result traced S150 "nothing frozen before is held, and no earlier timer is armed" ok "markers: none"
fired_only traced zumros-drill-abort-kill
running traced

# An emulator that does not list the drill's markers cannot show that no timer is left: nothing
# more is frozen.
run_case unlisted listing=fails
exits unlisted 1
result unlisted S40 "nothing frozen before is held, and no earlier timer is armed" FAILED "markers: unreadable"
never_says unlisted "S40 · the launcher is held once frozen"
says unlisted "timers not seen disarmed: unreadable"
running unlisted

# A timer the emulator lists but never runs: the rehearsal that kills its drill finds the
# launcher still frozen, and the drill thaws it at its end.
run_case deadtimer backstop=dead
exits deadtimer 1
failed_only deadtimer "abort-kill · the emulator's own timer thaws it" "abort-kill · no timer is left on the emulator"
result deadtimer abort-kill "the emulator's own timer thaws it" FAILED "still T at 50.0 s"
result deadtimer end "nothing the drill froze is held, and the launcher runs" ok
running deadtimer

# The emulator's timer, 6 s late or 12 s early: after its drill is killed, the launcher runs again
# outside the window the timer allows, and the rehearsal says so.
run_case latetimer backstoplag=6
exits latetimer 1
failed_only latetimer "abort-kill · the emulator's own timer thaws it"
result latetimer abort-kill "the emulator's own timer thaws it" FAILED "running at 46.0 s"
running latetimer
disarmed latetimer
run_case earlytimer backstoplag=-12
exits earlytimer 1
failed_only earlytimer "abort-kill · the emulator's own timer thaws it"
result earlytimer abort-kill "the emulator's own timer thaws it" FAILED "running at 28.0 s"
result earlytimer abort-kill "nothing thaws it in the drill's place" ok
running earlytimer
disarmed earlytimer

# A launcher that does not answer after the emulator's boot, as the one PR #9 waits for: the
# check's first call waits for it, so that call is no baseline; the next opens at once.
run_case boothang boothang=45
exits boothang 0
all_ok boothang
result boothang S0 "the launcher opens its list at once" ok "call 2: status 0"
grep -qF ': Wait pressed' "$dev/out/S0-1/check.log" 2>/dev/null || fail "boothang: the first call did not wait for the launcher"

# A launcher that never answers, and that Android never ends: there is no baseline, and nothing
# is frozen.
run_case nohome boothang=100000 reask=0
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

# Without root, Android's freezer, once the probe has shown that it holds the launcher. A process
# that Android ended is gone, though the shell cannot read its state.
run_case freezer su=no adbroot=no freezer=yes
exits freezer 0
all_ok freezer
result freezer where "a way to freeze the launcher" ok "Android's freezer, am freeze --sticky"
result freezer S40 "the launcher is held once frozen" ok "freezer=1"
result freezer S40 "it runs again after the thaw" ok "freezer=0"
result freezer S150 "nothing is left of the frozen process by then" ok gone
result freezer abort-kill "the emulator's own timer thaws it" ok "running at 40.0 s"
running freezer
disarmed freezer

# A freezer whose flag the shell cannot read holds the launcher, but cannot be seen to: the probe
# fails on that, and the drill stops. The drill leaves the probe's timer on the emulator armed,
# for the launcher is not seen running again, and the timer goes off in its time.
run_case unseen su=no adbroot=no freezer=yes cgroup=unreadable
exits unseen 3
result unseen probe "the launcher is held once frozen" FAILED "freezer=unreadable"
result unseen probe "it runs again after the thaw" FAILED "freezer=unreadable"
says unseen "cleanup: the thaw is not confirmed (4321: freezer=unreadable); the emulator's own timer thaws it"
never_says unseen "S40 ·" "(4321: gone)"
never_sent unseen '^shell rm -f /data/local/tmp/zumros-drill-'
fired_only unseen zumros-drill-probe
running unseen

# The same with root, when the process's state cannot be read: never taken for gone.
run_case unread proc=unreadable
exits unread 3
result unread probe "the launcher is held once frozen" FAILED unreadable
says unread "cleanup: the thaw is not confirmed (4321: unreadable)"
never_says unread "S40 ·" "(4321: gone)"
never_sent unread '^shell (su 0 )?rm -f /data/local/tmp/zumros-drill-'
fired_only unread zumros-drill-probe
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
result died S150 "a new launcher process opens the list" ok "process 4323"
running died

# Android need not ask about a launcher that does not answer. Then the UI dumps fail until the
# thaw, and the all-apps intent sent at the second try opens the list after it, as the check
# before its wait could have: the list opens in time, but the wait did not engage, and S40 fails.
run_case noquestion ask=0
exits noquestion 1
result noquestion S40 "the list opened" ok 0
result noquestion S40 "the check's wait engaged" FAILED "no: 2 tries"
result noquestion S150 "the system asks, and the check presses Wait" FAILED "0 times"
never_says noquestion "): Wait pressed"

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
held_ok_facts=(pids=4321 held=T after_pids=4321 thaw_ms=40000 before=T after=t settled=S settled_ms=1000)
judged 0 judge_held "$d" 40 -- "${held_ok_facts[@]}"
judged 0 judge_held "$d" 40 -- "${held_ok_facts[@]}" thaw_ms=38000
judged 1 judge_held "$d" 40 -- "${held_ok_facts[@]}" thaw_ms=37999
judged 0 judge_held "$d" 40 -- "${held_ok_facts[@]}" thaw_ms=42000
judged 1 judge_held "$d" 40 -- "${held_ok_facts[@]}" thaw_ms=42001
judged 1 judge_held "$d" 40 -- "${held_ok_facts[@]}" thaw_ms=
judged 1 judge_held "$d" 40 -- "${held_ok_facts[@]}" held=S
judged 1 judge_held "$d" 40 -- "${held_ok_facts[@]}" held=unreadable
judged 1 judge_held "$d" 40 -- "${held_ok_facts[@]}" before=gone
judged 1 judge_held "$d" 40 -- "${held_ok_facts[@]}" before=
judged 1 judge_held "$d" 40 -- "${held_ok_facts[@]}" settled=t
judged 1 judge_held "$d" 40 -- "${held_ok_facts[@]}" settled=gone
judged 1 judge_held "$d" 40 -- "${held_ok_facts[@]}" settled=
judged 1 judge_held "$d" 40 -- "${held_ok_facts[@]}" after_pids=4322
judged 1 judge_held "$d" 40 -- "${held_ok_facts[@]}" pids= after_pids=
ended_ok=(pids=4321 held=T anrs=1 waits=1 waits_said=1 "kill=user request after error" kill_ms=41000 "homes=0-50,41000-41050"
    taps=36000 rc=0 opened_said=yes ms=47000 after_pids=4322 thaw_ms=150000 before=gone)
judged 0 judge_ended "$d" 150 -- "${ended_ok[@]}"
judged 1 judge_ended "$d" 150 -- "${ended_ok[@]}" held=S
judged 1 judge_ended "$d" 150 -- "${ended_ok[@]}" anrs=0
judged 1 judge_ended "$d" 150 -- "${ended_ok[@]}" anrs=
judged 1 judge_ended "$d" 150 -- "${ended_ok[@]}" waits=0 waits_said=0
judged 1 judge_ended "$d" 150 -- "${ended_ok[@]}" waits_said=0
judged 1 judge_ended "$d" 150 -- "${ended_ok[@]}" kill=
judged 1 judge_ended "$d" 150 -- "${ended_ok[@]}" kill=stop
judged 0 judge_ended "$d" 150 -- "${ended_ok[@]}" kill_ms=40500
judged 1 judge_ended "$d" 150 -- "${ended_ok[@]}" kill_ms=40499
judged 0 judge_ended "$d" 150 -- "${ended_ok[@]}" kill_ms=43050
judged 1 judge_ended "$d" 150 -- "${ended_ok[@]}" kill_ms=43051
judged 1 judge_ended "$d" 150 -- "${ended_ok[@]}" kill_ms=
judged 1 judge_ended "$d" 150 -- "${ended_ok[@]}" homes=0-50
judged 1 judge_ended "$d" 150 -- "${ended_ok[@]}" homes=
judged 1 judge_ended "$d" 150 -- "${ended_ok[@]}" rc=1
judged 1 judge_ended "$d" 150 -- "${ended_ok[@]}" opened_said=no
judged 1 judge_ended "$d" 150 -- "${ended_ok[@]}" after_pids=4321
judged 1 judge_ended "$d" 150 -- "${ended_ok[@]}" "after_pids=4321 4322"
judged 1 judge_ended "$d" 150 -- "${ended_ok[@]}" after_pids=
judged 1 judge_ended "$d" 150 -- "${ended_ok[@]}" ms=41000
judged 0 judge_ended "$d" 150 -- "${ended_ok[@]}" ms=41001
judged 0 judge_ended "$d" 150 -- "${ended_ok[@]}" ms=119999
judged 1 judge_ended "$d" 150 -- "${ended_ok[@]}" ms=120000
judged 0 judge_ended "$d" 150 -- "${ended_ok[@]}" thaw_ms=148000
judged 1 judge_ended "$d" 150 -- "${ended_ok[@]}" thaw_ms=147999
judged 0 judge_ended "$d" 150 -- "${ended_ok[@]}" thaw_ms=152000
judged 1 judge_ended "$d" 150 -- "${ended_ok[@]}" thaw_ms=152001
judged 1 judge_ended "$d" 150 -- "${ended_ok[@]}" before=T
judged 1 judge_ended "$d" 150 -- "${ended_ok[@]}" "before=gone S"
judged 1 judge_ended "$d" 150 -- "${ended_ok[@]}" before=

# rule <expected status> <rule> <arguments...>
rule() {
    local want=$1 got
    shift
    if "$@" >/dev/null; then got=0; else got=1; fi
    [ "$got" = "$want" ] || fail "rules: $* : status $got, not $want"
}
for w in T "T T" freezer=1; do rule 0 held_ok "$w"; done
for w in "" S R t gone unreadable freezer=0 freezer=unreadable "T S" "T unreadable"; do rule 1 held_ok "$w"; done
for w in S R D gone freezer=0 "S gone"; do rule 0 released_ok "$w"; done
for w in "" T t unreadable freezer=1 freezer=unreadable Z "S T"; do rule 1 released_ok "$w"; done
for w in S R D freezer=0; do rule 0 running_ok "$w"; done
for w in "" gone t T unreadable freezer=unreadable "S gone"; do rule 1 running_ok "$w"; done
for w in gone "gone gone"; do rule 0 all_gone "$w"; done
for w in "" S "gone S" unreadable; do rule 1 all_gone "$w"; done
rule 0 new_process "4321" "4322"
rule 0 new_process "4321 4400" "4322 4323"
rule 1 new_process "4321" "4321"
rule 1 new_process "4321" "4322 4321"
rule 1 new_process "4321" ""
rule 0 waited 1 1
rule 0 waited 3 3
rule 1 waited 0 0
rule 1 waited 2 1
rule 1 waited "" ""
rule 0 within 5 5 5
rule 1 within 4 5 6
rule 1 within "" 0 9
rule 0 home_at 1500 2000-2100
rule 0 home_at 4100 2000-2100
rule 1 home_at 1499 2000-2100
rule 1 home_at 4101 2000-2100
rule 1 home_at "" 0-10
rule 1 home_at 5000 0-10,2000-2100
[ "$(home_at 2500 0-10,2000-2100)" = 2000 ] || fail "rules: home_at 2500 0-10,2000-2100 does not name the Home key at 2000"
for pair in "1766000123.456|1766000123456" "1766000123.4567|1766000123456" "  1766000123.456|" "1766000123|" "|" "x.123|"; do
    got=$(epoch_ms "${pair%|*}") || got=
    [ "$got" = "${pair#*|}" ] || fail "rules: epoch_ms [${pair%|*}]: [$got], not [${pair#*|}]"
done

# proc_state reads the kernel's letter after the process's name, which may hold ") ".
for pair in "4321 (ps.nexuslauncher) T 591 0|T" "4321 (a) b) S 1 2|S" "4321 (ps.nexuslauncher) t 591 0|t" \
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

# Android's freezer: a process whose flag cannot be read is gone only when the kernel says so.
for pair in "|No such process|gone" "|Operation not permitted|freezer=unreadable" "||freezer=unreadable" \
    "1|No such process|freezer=1" "0||freezer=0"; do
    IFS='|' read -r flag said want <<<"$pair"
    got=$(
        method=am-freeze
        bdev() {
            case $* in
            cat*) [ -z "$flag" ] || echo "$flag" ;;
            "kill -0 4321")
                if [ -n "$said" ]; then
                    echo "kill: 4321: $said" >&2
                    return 1
                fi
                ;;
            esac
        }
        held 4321
    )
    [ "$got" = "$want" ] || fail "rules: held with the freezer on [$flag|$said]: $got, not $want"
done

# A rehearsal's drill takes SIGINT even when the drill was started with SIGINT ignored, as a shell
# starts what it runs in the background: bash's exec gives a child what the drill started with,
# and only hold_child's reset lets the child's trap take SIGINT.
printf '%s\n' "trap 'echo taken; exit 0' INT" 'kill -INT $$' 'echo ignored' >"$tmp/takes-int.sh"
for start in default ignore; do
    # shellcheck disable=SC2016 # expanded by the bash it starts
    got=$(env --"$start"-signal=INT bash -c '. "$1" >/dev/null; hold_script=$2; (hold_child) & wait $!' _ \
        "$here/drill.sh" "$tmp/takes-int.sh" 2>&1)
    [ "$got" = taken ] || fail "rules: a rehearsal's drill, started by a drill with SIGINT at its $start: $got"
done

# Stopped by TERM, INT or HUP: the trap thaws at once and disarms the timers.
run_case term term=3:30
exits term 143
says term "stopped by SIGTERM" "cleanup: nothing the drill froze is held (4321: S); the emulator's timers are disarmed"
never_says term "S150 · Android ends the frozen launcher"
running term
disarmed term
stopped_with_drill term

run_case int int=2:10
exits int 130
says int "stopped by SIGINT" "cleanup: nothing the drill froze is held (4321: S)"
running int
disarmed int
stopped_with_drill int

# SIGHUP while the check's call waits on the frozen launcher, and while the drill itself waits in
# the probe.
run_case hup hup=2:30
exits hup 129
says hup "stopped by SIGHUP" "cleanup: nothing the drill froze is held"
running hup
disarmed hup
stopped_with_drill hup

run_case hup-probe hup=1:5
exits hup-probe 129
says hup-probe "stopped by SIGHUP" "cleanup: nothing the drill froze is held"
never_says hup-probe "probe · "
running hup-probe
disarmed hup-probe

# Stopped while a rehearsal's drill holds the launcher frozen: the drill stops that one first, and
# nothing either froze is held after.
run_case term-rehearsal term=4:2
exits term-rehearsal 143
says term-rehearsal "stopped by SIGTERM" "cleanup: nothing the drill froze is held (4321 4322: gone S); the emulator's timers are disarmed"
running term-rehearsal
disarmed term-rehearsal
rehearsal_pid=$(<"$dev/out/abort-int/waiting")
for _ in 1 2 3 4 5 6 7 8 9 10; do
    kill -0 "$rehearsal_pid" 2>/dev/null || break
    command sleep 0.3
done
! kill -0 "$rehearsal_pid" 2>/dev/null || fail "term-rehearsal: the rehearsal's drill $rehearsal_pid still runs"
grep -qF "cleanup: nothing the drill froze is held (4322: S)" "$dev/out/abort-int/child.log" ||
    fail "term-rehearsal: the rehearsal's drill did not thaw what it froze: $(tail -1 "$dev/out/abort-int/child.log")"

# Before another freeze, a launcher still held keeps the timer the emulator has for it.
emulator
(
    method=su launcher_pkg=$L frozen_all=4321 drill_results=$tmp/letgo.tsv
    : >"$drill_results"
    sim_signal "STOP 4321"
    touch "$dev/markers/zumros-drill-S40"
    ! let_go_before S150 >/dev/null || echo "let go"
) >"$tmp/letgo" 2>&1
[ ! -s "$tmp/letgo" ] || fail "letgo: $(<"$tmp/letgo")"
[ -e "$dev/markers/zumros-drill-S40" ] || fail "letgo: the timer of a launcher still held was disarmed"
grep -qF $'S150\tnothing frozen before is held, and no earlier timer is armed\tnone held; markers: none\t4321: T; markers: kept, for it is still held\tFAILED' "$tmp/letgo.tsv" ||
    fail "letgo: no such verdict: $(<"$tmp/letgo.tsv")"

# A cancelled run, as the runner cancels one: 10 s into S40 the process that reads the drill's
# output exits. The drill dies on a line it cannot write, and its exit trap, which bash runs
# then, thaws the launcher on its way out; the step after the cancel finds nothing of it
# running, reads what the trap did, and checks it on the emulator.
run_cancel_case cancel cancel=2:10
after_exits cancel 0
after_says cancel "after the cancel: nothing of the drill runs any more" \
    "after the cancel: the drill's own cleanup: nothing held (4321: S); timers left: none" \
    "cleanup: nothing the drill froze is held (4321: S); the emulator's timers are disarmed" \
    "after-cancel · nothing the drill froze is held, and no timer is left: ok"
running cancel
disarmed cancel
! grep -qF "the drill still ran after the step" "$tmp/cancel.after" || fail "cancel: the drill outlived the step"
! grep -q "S40 · the list opened" "$tmp/cancel" || fail "cancel: the drill's output went on after the cancel"
result cancel after-cancel "nothing the drill froze is held, and no timer is left" ok "4321: S; markers: none"

# Cancelled 20 s into S150, with the drill stuck: the step stops every process of it, then thaws
# the launcher, which nothing else would have done before the drill's own time.
run_cancel_case cancel-stuck cancel=3:20:stuck
after_exits cancel-stuck 0
after_says cancel-stuck "after the cancel: stopped what was left of the drill: " \
    "after the cancel: the drill's own cleanup: not done" \
    "cleanup: nothing the drill froze is held (4321: S); the emulator's timers are disarmed" \
    "after-cancel · nothing the drill froze is held, and no timer is left: ok"
! grep -qE "still there|the drill still ran after the step" "$tmp/cancel-stuck.after" || fail "cancel-stuck: a process of the drill outlived the step"
running cancel-stuck
disarmed cancel-stuck
# shellcheck disable=SC2046 # one word per process
gone_all cancel-stuck $(<"$dev/stuck_pids")

# Cancelled while a rehearsal's drill holds the launcher frozen and the drill waits for it: the
# step stops both, and thaws what either froze.
run_cancel_case cancel-rehearsal cancel=4:1:stuck
after_exits cancel-rehearsal 0
after_says cancel-rehearsal "after the cancel: stopped what was left of the drill: " \
    "after the cancel: the drill's own cleanup: not done" \
    "cleanup: nothing the drill froze is held (4321 4322: gone S); the emulator's timers are disarmed" \
    "after-cancel · nothing the drill froze is held, and no timer is left: ok"
! grep -qE "still there|the drill still ran after the step" "$tmp/cancel-rehearsal.after" || fail "cancel-rehearsal: a process of the drill outlived the step"
running cancel-rehearsal
disarmed cancel-rehearsal
# shellcheck disable=SC2046 # one word per process
gone_all cancel-rehearsal $(<"$dev/stuck_pids") "$(<"$dev/out/abort-int/waiting")"

# The step alone: no record, nothing frozen, no device left, a runner of one's own, a record it
# cannot read.
after_case after-none none
after_exits after-none 0
after_says after-none "after the cancel: the drill left no record, so it had frozen nothing"
sent_nothing after-none

after_case after-unfrozen "pid=|method=su|launcher=$L|frozen_all=|frozen_ever=0|cleanup="
after_exits after-unfrozen 0
after_says after-unfrozen "after the cancel: nothing of the drill runs any more" "after the cancel: the drill had frozen nothing"
sent_nothing after-unfrozen

after_case after-gone "pid=|method=su|launcher=$L|frozen_all=4321|frozen_ever=1|cleanup=" devices=
after_exits after-gone 0
after_says after-gone "after the cancel: no device is ready any more; nothing of the emulator outlasts the runner"
sent_only after-gone '^devices$'

after_case after-offline "pid=|method=su|launcher=$L|frozen_all=4321|frozen_ever=1|cleanup=" "devices=emulator-5554 offline"
after_exits after-offline 0
after_says after-offline "after the cancel: no device is ready any more; nothing of the emulator outlasts the runner"
sent_only after-offline '^devices$'

after_case after-local "pid=|method=su|launcher=$L|frozen_all=4321|frozen_ever=1|cleanup=" runner=local
after_exits after-local 2
after_says after-local "Refused, nothing was sent to any device: not a GitHub-hosted runner"
sent_nothing after-local

after_case after-stick "pid=|method=su|launcher=$L|frozen_all=4321|frozen_ever=1|cleanup=" "devices=0123456789ABCDEF device"
after_exits after-stick 2
after_says after-stick "Refused, nothing was sent to any device"
sent_only after-stick '^devices$'

after_case after-unread "pid=|method=bogus|launcher=$L|frozen_all=4321|frozen_ever=1|cleanup="
after_exits after-unread 1
after_says after-unread "after-cancel · the drill's record can be read: FAILED (expected: a way to freeze, the launcher, the processes; found: bogus, $L, 4321)"
never_sent after-unread 'kill|rm -f'

# The record names a process that is not the drill (it ended, and its number went to another):
# the step leaves it alone.
emulator
(command sleep 30) &
other=$!
mkdir -p "$dev/out"
: >"$dev/out/results.tsv"
printf 'pid=%s\nmethod=su\nlauncher=%s\nfrozen_all=4321\nfrozen_ever=1\ncleanup=\n' "$other" "$L" >"$dev/out/state"
run_after after-other
after_exits after-other 0
after_says after-other "after the cancel: nothing of the drill runs any more"
kill -0 "$other" 2>/dev/null || fail "after-other: a process that is not the drill's was stopped"
kill "$other" 2>/dev/null
{ wait "$other"; } 2>/dev/null

# Timers it cannot list are not taken for none.
after_case after-unlisted "pid=|method=su|launcher=$L|frozen_all=4321|frozen_ever=1|cleanup=" listing=fails
after_exits after-unlisted 1
after_says after-unlisted "after-cancel · nothing the drill froze is held, and no timer is left: FAILED (expected: none held; markers: none; found: 4321: S; markers: unreadable)"

# A drill that still runs, its pid in the record: the step stops it, and only it.
emulator
(exec -a "bash drill.sh launcher-drill" bash -c 'command sleep 30; command sleep 30') &
fake=$!
(command sleep 30) &
bystander=$!
mkdir -p "$dev/out"
: >"$dev/out/results.tsv"
printf 'pid=%s\nmethod=su\nlauncher=%s\nfrozen_all=4321\nfrozen_ever=1\ncleanup=\n' "$fake" "$L" >"$dev/out/state"
sim_signal "STOP 4321"
{
    run_after after-alive
    wait "$fake"
} 2>/dev/null
after_exits after-alive 0
after_says after-alive "after the cancel: stopped what was left of the drill: $fake" \
    "cleanup: nothing the drill froze is held (4321: S); the emulator's timers are disarmed"
kill -0 "$bystander" 2>/dev/null || fail "after-alive: a process that is not the drill's was stopped"
kill "$bystander" 2>/dev/null
{ wait "$bystander"; } 2>/dev/null
running after-alive

# The same, where what the step kills is still listed for a moment: the step waits for it to go,
# up to 5 s, and says what it could not stop.
for pair in "after-lingering|3|" "after-undying|100|; still there: "; do
    IFS='|' read -r name linger still <<<"$pair"
    emulator "linger=$linger"
    (exec -a "bash drill.sh launcher-drill" bash -c 'command sleep 30; command sleep 30') &
    fake=$!
    mkdir -p "$dev/out"
    : >"$dev/out/results.tsv"
    printf 'pid=%s\nmethod=su\nlauncher=%s\nfrozen_all=4321\nfrozen_ever=1\ncleanup=\n' "$fake" "$L" >"$dev/out/state"
    sim_signal "STOP 4321"
    {
        run_after "$name"
        wait "$fake"
    } 2>/dev/null
    after_exits "$name" 0
    killed=$(paste -sd' ' "$dev/killed")
    grep -qxF -- "[drill] after the cancel: stopped what was left of the drill: $killed$still${still:+$killed}" \
        "$tmp/$name.after" || fail "$name: the step does not say that it stopped $killed${still:+, and that they are still there}"
    after_says "$name" "cleanup: nothing the drill froze is held (4321: S); the emulator's timers are disarmed"
    running "$name"
done

# Killed outright during S150: no trap runs and the launcher stays stopped, until the emulator's
# own timer goes off, 30 s after the freeze's time; then, traced for a second, it runs.
run_case killed kill=3:30
exits killed 137
is stopped 1 || fail "killed: the launcher was thawed although nothing could"
frozen_at=$(<"$dev/frozen_at")
at_clock $((frozen_at + 179))
is stopped 1 || fail "killed: the emulator's timer went off early"
at_clock $((frozen_at + 180))
fired_only killed zumros-drill-S150
at_clock $((frozen_at + 181))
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
    method=su launcher_pkg=$L frozen_pids=4321 frozen_all=4321 frozen_ever=1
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
says waiting "stopped by SIGTERM" "cleanup: nothing the drill froze is held (4321: S)"

if ((bad)); then
    echo "drill-test: $bad failed. The main story:"
    show su
    exit 1
fi
echo "drill-test: every case passed; the main story told three times alike"
