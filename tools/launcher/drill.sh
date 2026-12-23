#!/usr/bin/env bash
# A drill for the phone launcher check's wait for a launcher that does not answer (check.sh,
# phone_open_drawer): on a throwaway phone emulator in CI it freezes Google's launcher for a set
# time and runs the check's own function against it, with the check's real 120 s limit and the
# real clock. Nothing in check.sh is changed, replaced or shortened.
#
#   tools/launcher/drill.sh <out-dir>
#   tools/launcher/drill.sh --after-cancel <out-dir>
#
# Where: only on a runner that GitHub hosts for one job, against its one emulator. Anything else
# is refused before a device is sent a command (exit 2): a real phone, a TV, the Mi Stick, a
# second device, a computer or a runner of one's own. Only a device whose serial is an
# emulator's is first asked, with getprop, whether it is one.
#
# How, root first: with su, or else with adbd as root, the launcher's process is stopped with
# SIGSTOP and continued with SIGCONT, as a launcher that hangs. Without root it tries Android's
# own freezer (am freeze --sticky), and keeps it only if the probe below shows that it holds the
# launcher as a stop does. With neither it freezes nothing and stops (exit 3).
#
# What, each time after the launcher has shown that it opens its list at once:
#   probe  60 s   asked for its list while frozen, the launcher does not show it; once thawed it
#                 runs again, as the same process. A probe that fails stops the drill (exit 3).
#   S40    40 s   the check waits for the launcher, and the same process opens the list 40 to
#                 120 s after the freeze.
#   S150  150 s   what Android 14 does with a launcher that stays frozen: it finds it not
#                 responding and asks whether to wait; the check presses Wait. Android asks again
#                 about 5 s after a Wait, and the check's next try begins with a Home key about
#                 5 s after it: when the question is back first, the Home key closes it, which
#                 ends the frozen process (AOSP: AppNotRespondingDialog, BaseErrorDialog); when
#                 not, the check presses Wait again. A new launcher process then opens the list,
#                 before the check's limit. The limit itself is tested against the stand-in only
#                 (drill-test.sh), where Android can be made to leave the launcher frozen.
# Then controls: the baseline judged as S40, S40 judged as S150 and S150 judged as S40 must all
# be rejected. Then the ways a drill can end are rehearsed on the emulator: a drill of its own
# that froze the launcher is stopped by SIGINT, by SIGTERM, by an error, and killed outright; its
# trap must thaw the launcher at once, and after the kill the emulator's own timer must.
#
# Each freeze is ended at its time by the drill's own timer; at once by the drill's exit trap,
# after an error, INT, TERM or HUP; and, if the drill is killed outright, by a timer left on the
# emulator, 30 s after its time. Before each freeze, nothing frozen earlier may still be held and
# no earlier freeze's timer may still be armed: one left armed thawed the launcher 9 s into S150
# (run 50657018831). The emulator is started without a snapshot and goes with the runner.
#
# A cancelled run is another matter: the runner sends its SIGINT to the step's own process
# alone, here the emulator action's, which exits on it (actions/runner, ProcessInvoker; the action
# sets no handler). The drill is not told: it runs on without its output, the launcher perhaps
# frozen, until it dies on a line it cannot write, or the job's end kills it. So the workflow
# then runs --after-cancel: from the record the drill keeps of what it froze (<out-dir>/state), it
# stops what is left of the drill, thaws what it froze, disarms its timers on the emulator, as
# the exit trap does, and checks that nothing is held. Exit status 0 when nothing is held and no
# timer is left, or when nothing was frozen or no emulator is left; 1 when that cannot be shown;
# 2 when it may not run here.
#
# <out-dir>/results.tsv: scenario, check, expected, found, "ok" or "FAILED". Beside it every adb
# command the check sent, with its times (adb-trace.tsv), and per call of the check its log, the
# account of its steps (story.txt), the kept screens and UI dumps, the thaw's record, Android's
# events about the launcher on the device's clock (events.txt) and on the drill's (android.txt),
# an excerpt of Android's log (logcat.txt), and what the judges read (facts). Exit status 0 when
# every check passed, 1 when one failed, 2 when the drill refused to run, 3 when no freeze could
# be used. drill-test.sh tests this logic against a stand-in adb.
set -uo pipefail

here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=tools/launcher/check.sh
. "$here/check.sh"

form=phone
method=
launcher_pkg=
frozen_pids=
frozen_all=
frozen_ever=0
check_job=
thaw_job=
hold_job=
cleaned=0
cleanup_said=
drill_pid=
drill_stdout=1
drill_stderr=2
adb_bound=30
child_bound=30
adb_trace=
drill_out=
drill_results=
drill_failures=0
display=
ready_dir=
baseline_dir=
freeze_t0=0

dlog() { echo "[drill] $*"; }

# --- Clock and adb ---

# Milliseconds on the real clock. drill-test.sh plays its own.
drill_now() {
    local t=${EPOCHREALTIME//[!0-9]/}
    echo $((10#$t / 1000))
}

# secs <ms>: seconds with one decimal.
secs() {
    local v=${1:-0} sign=
    if ((v < 0)); then
        sign=-
        v=$((-v))
    fi
    printf '%s%d.%d' "$sign" $((v / 1000)) $(((v % 1000) / 100))
}

# between <ms> <from s> <to s>: 0 when <from> <= ms < <to>.
between() { (($1 >= $2 * 1000 && $1 < $3 * 1000)); }

# within <ms> <from ms> <to ms>: 0 when all three are given and from <= ms <= to.
within() { [ -n "$1" ] && [ -n "$2" ] && [ -n "$3" ] && (($1 >= $2 && $1 <= $3)); }

# epoch_ms <seconds.millis>: a time as Android's log gives it with -v epoch, in ms.
epoch_ms() {
    [[ ${1:-} =~ ^([0-9]+)\.([0-9]{3})[0-9]*$ ]] || return 1
    echo $((10#${BASH_REMATCH[1]} * 1000 + 10#${BASH_REMATCH[2]}))
}

# words <word>...: each word once, in the order first given.
words() { printf '%s\n' "$@" | awk 'NF && !seen[$0]++' | paste -sd' ' -; }

adb_real() { command adb "$@"; }

# Every adb command of the check's functions, with its start, end and status: the account of
# what the check did against the frozen launcher, and how long each step took.
adb() {
    local start rc
    start=$(drill_now)
    adb_real "$@"
    rc=$?
    [ -z "$adb_trace" ] || printf '%s\t%s\t%s\t%s\n' "$start" "$(drill_now)" "$rc" "$*" >>"$adb_trace"
    return "$rc"
}

# The drill's own commands. timeout runs the adb program, not the function above, so they stay
# out of the check's account, and each ends after $adb_bound s whatever the device does.
badb() { timeout "$adb_bound" adb "$@"; }
bdev() { badb shell "$@"; }

as_root() {
    if [ "$method" = su ]; then bdev su 0 "$@"; else bdev "$@"; fi
}

# verdict <scenario> <check> <expected> <found> <0 when it held>
verdict() {
    local status=ok
    if [ "$5" != 0 ]; then
        status=FAILED
        drill_failures=$((drill_failures + 1))
    fi
    printf '%s\t%s\t%s\t%s\t%s\n' "$1" "$2" "$3" "$4" "$status" >>"$drill_results"
    dlog "$1 · $2: $status (expected: $3; found: $4)"
}

# The status of a test, for verdict: held <test...>.
held_by() { "$@" >/dev/null 2>&1 && echo 0 || echo 1; }

# --- Where the drill may run. Until both gates pass, a device is sent nothing but getprop, and
# only one whose serial is an emulator's. ---

refuse() {
    verdict where "the drill may run here" "a GitHub-hosted runner and its one emulator" "$1" 1
    echo "::error title=Launcher drill::Refused, nothing was sent to any device: $1"
}

gate_runner() {
    if [ "${GITHUB_ACTIONS:-}" = true ] && [ "${RUNNER_ENVIRONMENT:-}" = github-hosted ] && [ "${CI:-}" = true ]; then
        return 0
    fi
    refuse "not a GitHub-hosted runner (GITHUB_ACTIONS=${GITHUB_ACTIONS:-unset}, RUNNER_ENVIRONMENT=${RUNNER_ENVIRONMENT:-unset}, CI=${CI:-unset})"
    return 1
}

# Exactly one device, an emulator by its serial, then by what it says of itself.
gate_device() {
    local list n serial state qemu hw
    list=$(badb devices 2>/dev/null | tr -d '\r' | awk -F'\t' 'NF >= 2 && $1 != "" { print $1 " " $2 }')
    n=$(grep -c . <<<"$list")
    if [ "$n" != 1 ]; then
        refuse "$n devices attached, not one${list:+: $(paste -sd, - <<<"$list")}"
        return 1
    fi
    serial=${list%% *}
    state=${list#* }
    if ! [[ $serial =~ ^emulator-[0-9]+$ ]] || [ "$state" != device ]; then
        refuse "the one device is not an emulator that is ready: $serial ($state)"
        return 1
    fi
    export ANDROID_SERIAL=$serial
    qemu=$(bdev getprop ro.boot.qemu | tr -d '\r')
    [ "$qemu" = 1 ] || qemu=$(bdev getprop ro.kernel.qemu | tr -d '\r')
    hw=$(bdev getprop ro.hardware | tr -d '\r')
    if [ "$qemu" != 1 ] || ! [[ $hw =~ ^(ranchu|goldfish)$ ]]; then
        refuse "$serial does not say that it is an emulator (qemu: ${qemu:-none}, hardware: ${hw:-none})"
        return 1
    fi
    verdict where "the drill may run here" "a GitHub-hosted runner and its one emulator" "$serial, hardware $hw" 0
    dlog "device: $(bdev getprop ro.product.model | tr -d '\r'), API $(bdev getprop ro.build.version.sdk | tr -d '\r'), $(bdev getprop ro.build.type | tr -d '\r') build"
}

# The check's limit as check.sh writes it and as it is when the drill runs: the drill never
# changes it.
gate_limit() {
    local written ok
    written=$(sed -n 's/^drawer_wait=\([0-9][0-9]*\)$/\1/p' "$here/check.sh")
    ok=$(held_by test "$written" = 120 -a "${drawer_wait:-}" = 120)
    verdict where "the check's limit, as check.sh writes it and as it runs" "120 s and 120 s" \
        "${written:-none} s and ${drawer_wait:-none} s" "$ok"
    [ "$ok" = 0 ]
}

# --- The launcher and the freeze ---

# The launcher is the app in front on the home screen, the one the check talks to, and it must be
# a home app. What the HOME intent resolves to is not enough: on the emulator it is Google's
# setup app, a cached process that a stop does not hold (run 50655492635).
find_launcher() {
    local front homes pkg pids found c home=no ok=1
    go_home
    front=$(bdev dumpsys activity activities | tr -d '\r' | grep -m1 -F 'topResumedActivity=' |
        grep -oE '[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+' | head -1)
    homes=$(bdev cmd package query-activities --components -a android.intent.action.MAIN -c android.intent.category.HOME |
        tr -d '\r' | grep -E '^[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+$' | paste -sd' ' -)
    pkg=${front%%/*}
    for c in $homes; do [ "${c%%/*}" != "$pkg" ] || home=yes; done
    if [ -z "$front" ]; then
        found="none in front (home apps: ${homes:-none})"
    elif [ "$home" != yes ]; then
        found="$front, not a home app (home apps: ${homes:-none})"
    else
        launcher_pkg=$pkg
        pids=$(launcher_pids)
        found="$front, a home app, process ${pids:-none}"
        [ -z "$pids" ] || ok=0
    fi
    verdict where "the launcher to freeze" "the app in front on the home screen, a home app, running" "$found" "$ok"
    [ "$ok" = 0 ] || launcher_pkg=
    [ "$ok" = 0 ]
}

launcher_pids() {
    [ -n "$launcher_pkg" ] || return 0
    bdev pidof "$launcher_pkg" 2>/dev/null | tr -d '\r' | grep -oE '[0-9]+' | paste -sd' ' -
}

# Root first: su, then adbd as root. Without either, Android's own freezer when this Android has
# it, for the probe to judge. Sets $method: su, adb-root, am-freeze or none.
pick_method() {
    local uid said help _
    uid=$(bdev su 0 id -u 2>/dev/null | tr -d '\r')
    if [ "$uid" = 0 ]; then
        method=su
        verdict where "a way to freeze the launcher" "root, else a freezer the probe confirms" "root: su 0 runs as uid 0; SIGSTOP and SIGCONT" 0
        return
    fi
    dlog "su 0 id -u: ${uid:-no answer}; asking adbd to run as root"
    said=$(badb root 2>&1 | tr -d '\r' | paste -sd' ' -)
    sleep 3
    badb wait-for-device
    for _ in 1 2 3; do
        uid=$(bdev id -u 2>/dev/null | tr -d '\r')
        [ "$uid" = 0 ] && break
        sleep 2
    done
    if [ "$uid" = 0 ]; then
        method=adb-root
        verdict where "a way to freeze the launcher" "root, else a freezer the probe confirms" "root: adbd runs as uid 0 ($said); SIGSTOP and SIGCONT" 0
        return
    fi
    # Read whole before it is searched: with pipefail, grep -q stopping early, or am's own status,
    # would fail the pipeline whatever it printed.
    help=$(bdev am help 2>/dev/null | tr -d '\r')
    if grep -qE '^ *freeze( |$)' <<<"$help"; then
        method=am-freeze
        verdict where "a way to freeze the launcher" "root, else a freezer the probe confirms" "no root (adb root: ${said:-no answer}); Android's freezer, am freeze --sticky, for the probe to judge" 0
        return
    fi
    method=none
    verdict where "a way to freeze the launcher" "root, else a freezer the probe confirms" "none: no su, adb root: ${said:-no answer}, no am freeze" 1
}

freeze_launcher() { # freeze_launcher <pid>...: what the freeze said
    case $method in
    su | adb-root) as_root kill -STOP "$@" ;;
    am-freeze) bdev am freeze --sticky "$launcher_pkg" ;;
    esac
}

continue_launcher() { # continue_launcher <pid>...
    case $method in
    su | adb-root) as_root kill -CONT "$@" ;;
    am-freeze) bdev am unfreeze --sticky "$launcher_pkg" ;;
    esac
}

# proc_state <pid>: the kernel's letter for the process (T when it is stopped); gone when the
# device says that it has no such process; unreadable when the device does not answer, which
# never counts as held, running or gone.
proc_state() {
    local stat
    if [ "$method" = am-freeze ]; then stat=$(bdev cat "/proc/$1/stat" 2>&1); else stat=$(as_root cat "/proc/$1/stat" 2>&1); fi
    stat=$(tr -d '\r' <<<"$stat")
    case $stat in
    *") "*)
        stat=${stat##*) }
        echo "${stat%% *}"
        ;;
    *"No such file or directory"*) echo gone ;;
    *) echo unreadable ;;
    esac
}

# held <pid>...: how each process is held, as the device shows it: its kernel state with root;
# with Android's freezer, its cgroup's freeze flag, gone when the kernel has no such process,
# else unreadable.
held() {
    local pid f out=
    for pid in "$@"; do
        if [ "$method" = am-freeze ]; then
            f=$(bdev "cat /sys/fs/cgroup/uid_*/pid_$pid/cgroup.freeze 2>/dev/null" | tr -d '\r')
            if [ -n "$f" ]; then
                out="$out freezer=$f"
            elif grep -qF 'No such process' <<<"$(bdev kill -0 "$pid" 2>&1 | tr -d '\r')"; then
                out="$out gone"
            else
                out="$out freezer=unreadable"
            fi
        else
            out="$out $(proc_state "$pid")"
        fi
    done
    echo "${out# }"
}

# held_ok <states>: every process is seen held. A state that cannot be read is not.
held_ok() {
    local w
    [ -n "$1" ] || return 1
    for w in $1; do
        case $w in T | freezer=1) ;; *) return 1 ;; esac
    done
}

# released_ok <states>: no process is seen held: each runs again or is gone. A process that a
# debugger traces (t) is not yet let go.
released_ok() {
    local w
    [ -n "$1" ] || return 1
    for w in $1; do
        case $w in R | S | D | gone | freezer=0) ;; *) return 1 ;; esac
    done
}

# running_ok <states>: every process is seen running again.
running_ok() {
    local w
    [ -n "$1" ] || return 1
    for w in $1; do
        case $w in R | S | D | freezer=0) ;; *) return 1 ;; esac
    done
}

# all_gone <states>: every process is gone.
all_gone() {
    local w
    [ -n "$1" ] || return 1
    for w in $1; do [ "$w" = gone ] || return 1; done
}

# settle <pid>...: the processes' states once let go, read each second for up to 10 s until none
# is held. Continued after Android found it not responding, the launcher is traced by Android's
# debugger for a moment (t), as S40 found right after its thaw (run 50657018831).
settle() {
    local states n=0
    states=$(held "$@")
    while ! released_ok "$states" && ((n < 10)); do
        sleep 1
        n=$((n + 1))
        states=$(held "$@")
    done
    echo "$states"
}

marker_of() { echo "/data/local/tmp/zumros-drill-$1"; }

# markers_left: the markers of the drill's timers still on the emulator, by name; 1 when the
# emulator does not say. Its list must end with a word of the drill's own, so that an error or a
# listing in columns is never taken for no marker.
markers_left() {
    local said
    # shellcheck disable=SC2016 # the device's shell expands it
    said=$(bdev 'for f in /data/local/tmp/zumros-drill-*; do [ -e "$f" ] && echo "${f##*/}"; done; echo listed' 2>/dev/null | tr -d '\r')
    [ "$(tail -1 <<<"$said")" = listed ] || return 1
    awk '$0 != "listed"' <<<"$said" | paste -sd' ' -
}

# arm_backstop <id> <seconds> <pid>...: the emulator's own timer, for a drill killed before it
# could thaw: <seconds> from now it thaws the launcher unless the drill has removed the freeze's
# marker by then. 0 once the emulator runs it.
arm_backstop() {
    local id=$1 s=$2 m action job _
    shift 2
    m=$(marker_of "$id")
    case $method in
    am-freeze) action="am unfreeze --sticky $launcher_pkg" ;;
    *) action="kill -CONT $*" ;;
    esac
    job="sleep $s; [ -e $m ] && $action; rm -f $m"
    bdev touch "$m" || return 1
    if [ "$method" = su ]; then
        bdev "su 0 setsid sh -c '$job' </dev/null >/dev/null 2>&1 &"
    else
        bdev "setsid sh -c '$job' </dev/null >/dev/null 2>&1 &"
    fi
    for _ in 1 2 3; do
        grep -qF "$m" <<<"$(bdev "ps -A -o ARGS 2>/dev/null || ps -A -f" 2>/dev/null | tr -d '\r')" && return 0
        sleep 1
    done
    return 1
}

disarm() { bdev rm -f "$(marker_of "$1")"; }

# let_go_before <id>: before another freeze, nothing the drill froze is still held, and no
# earlier freeze's timer is still armed: their markers are removed and seen gone. A timer left
# armed goes off during a later freeze: S40's thawed the launcher 9 s into S150 (run
# 50657018831), for S40's thaw had read t and kept it. 1 when this cannot be shown, and then
# nothing more is frozen.
let_go_before() {
    local id=$1 pids states left=
    [ -n "$frozen_all" ] || return 0
    read -ra pids <<<"$frozen_all"
    states=$(settle "${pids[@]}")
    if released_ok "$states"; then
        bdev "rm -f /data/local/tmp/zumros-drill-*" >/dev/null 2>&1
        left=$(markers_left) || left=unreadable
    else
        left="kept, for it is still held"
    fi
    verdict "$id" "nothing frozen before is held, and no earlier timer is armed" "none held; markers: none" \
        "$frozen_all: ${states:-no answer}; markers: ${left:-none}" "$(held_by test -z "$left")"
    [ -z "$left" ]
}

# thaw_on_time <dir> <id> <freeze ms>: the drill's own timer ends the freeze, and records how the
# launcher was just before (still held?), just after, and once it settled, and when. The
# emulator's own timer stays armed unless the launcher is seen let go.
thaw_on_time() {
    local dir=$1 id=$2 t0=$3 before after settled at c0 pids
    read -ra pids <<<"$frozen_pids"
    before=$(held "${pids[@]}")
    continue_launcher "${pids[@]}" >/dev/null 2>&1
    c0=$(drill_now)
    at=$((c0 - t0))
    after=$(held "${pids[@]}")
    settled=$after
    released_ok "$settled" || settled=$(settle "${pids[@]}")
    if released_ok "$settled"; then disarm "$id" >/dev/null 2>&1; fi
    printf 'at_ms=%s\nbefore=%s\nafter=%s\nsettled=%s\nsettled_ms=%s\n' "$at" "$before" "$after" "$settled" \
        $(($(drill_now) - c0)) >"$dir/thaw"
    dlog "$id: thawed $(secs "$at") s after the freeze (before: $before; after: $after; then: $settled)"
}

# schedule_thaw <dir> <id> <freeze ms> <seconds>: thaws <seconds> after the freeze, whatever the
# check is doing then.
schedule_thaw() {
    (
        sleep_until $(($3 + $4 * 1000))
        thaw_on_time "$1" "$2" "$3"
    ) &
    thaw_job=$!
}

await_thaw() {
    [ -z "$thaw_job" ] || wait "$thaw_job"
    thaw_job=
}

# --- The check's own call, and what it and Android did ---

# run_check_call <dir>: phone_open_drawer, as check.sh's run() calls it. It runs in the
# background and is waited for, so that a signal reaches the drill's trap at once.
run_check_call() {
    local dir=$1
    out=$dir
    mkdir -p "$dir/ui"
    (
        { phone_open_drawer; printf 'rc=%s\nwhy=%s\n' "$?" "$why" >"$dir/opened"; } 2>&1 | tee -a "$dir/check.log"
    ) &
    check_job=$!
    wait "$check_job"
    check_job=
}

# png_size <file>: WxH from the PNG's header, or "not a PNG".
png_size() {
    local hex
    hex=$(od -An -v -tx1 -N24 "$1" 2>/dev/null | tr -d ' \n')
    if [ "${hex:0:16}" != 89504e470d0a1a0a ] || [ "${hex:24:8}" != 49484452 ]; then
        echo "not a PNG"
        return 1
    fi
    echo "$((16#${hex:32:8}))x$((16#${hex:40:8}))"
}

# facts <dir> <from ms> <to ms> <first trace line>: what the call did, from its result, its log
# and the adb commands it sent, one key=value to a line in <dir>/facts.
facts() {
    local dir=$1 from=$4 f kept=0 good=0 tries waits first last_home
    tail -n +"$from" "$adb_trace" >"$dir/trace.tsv"
    tries=$(grep -cE $'\tshell (input swipe |am start -a android.intent.action.ALL_APPS$|input keyevent KEYCODE_ALL_APPS$)' "$dir/trace.tsv")
    waits=$(grep -cE $'\tshell input tap ' "$dir/trace.tsv")
    # Each try begins with the Home key: the last one's time, from the call's first command.
    first=$(head -1 "$dir/trace.tsv" | cut -f1)
    last_home=$(grep -E $'\tshell input keyevent KEYCODE_HOME$' "$dir/trace.tsv" | tail -1 | cut -f1)
    for f in "$dir"/phone-list-not-opened-*.png; do
        [ -e "$f" ] || continue
        kept=$((kept + 1))
        if [ "$(png_size "$f")" = "$display" ] && [ -e "$dir/ui/$(basename "$f" .png).xml" ]; then
            good=$((good + 1))
        fi
    done
    {
        echo "rc=$(sed -n 's/^rc=//p' "$dir/opened" 2>/dev/null)"
        echo "why=$(sed -n 's/^why=//p' "$dir/opened" 2>/dev/null)"
        echo "ms=$(($3 - $2))"
        echo "tries=$tries"
        echo "last_try_ms=$([ -n "$first" ] && [ -n "$last_home" ] && echo $((last_home - first)))"
        echo "waits=$waits"
        echo "waits_said=$(grep -c ': Wait pressed$' "$dir/check.log")"
        echo "dumpfails=$(grep -c 'UI dump failed' "$dir/check.log")"
        echo "rounds=$(grep -c 'trying again in 5 s' "$dir/check.log")"
        echo "opened_said=$(grep -qF 'the list of all apps opened with:' "$dir/check.log" && echo yes || echo no)"
        echo "answered_said=$(grep -qF 'the launcher answered after' "$dir/check.log" && echo yes || echo no)"
        echo "limit_said=$(grep -qF "did not open within $drawer_wait s:" "$dir/check.log" && echo yes || echo no)"
        echo "kept=$kept"
        echo "kept_good=$good"
    } >"$dir/facts"
}

fact() { sed -n "s/^$2=//p" "$1/facts" 2>/dev/null | tail -1; }

# story <dir> <from ms>: the check's steps, timed from the freeze (or the call's start).
story() {
    awk -F'\t' -v t0="$2" '{
        what = $4
        if (what ~ /uiautomator dump/) what = "UI dump"
        sub(/^shell /, "", what)
        printf "%8.1f s  took %5.1f s  %s%s\n", ($1 - t0) / 1000, ($2 - $1) / 1000, what, ($3 == 0 ? "" : "  (status " $3 ")")
    }' "$1/trace.tsv" >"$1/story.txt"
}

clear_logs() { badb logcat -b main -b system -b crash -b events -c >/dev/null 2>&1; }

# clock_offset <dir> <id>: how far the device's clock is ahead of the drill's, in ms, into
# <dir>/offset: a line the drill logs on the device, against the middle of the drill's times
# around it. Empty when the device's log does not show the line: then Android's times cannot be
# put on the drill's clock.
clock_offset() {
    local dir=$1 mark r0 r1 line stamp d
    r0=$(drill_now)
    mark="mark-$2-$r0"
    bdev log -t zumros-drill "$mark" >/dev/null 2>&1
    r1=$(drill_now)
    line=$(badb logcat -d -v epoch -s zumros-drill 2>/dev/null | tr -d '\r' | grep -F -m1 -- "$mark")
    read -r stamp _ <<<"$line"
    if d=$(epoch_ms "${stamp:-}"); then echo $((d - (r0 + r1) / 2)) >"$dir/offset"; else : >"$dir/offset"; fi
}

# events <dir>: Android's events about apps that do not respond and processes that end, on the
# device's clock, and an excerpt of its log about them, which no judge reads.
events() {
    badb logcat -d -v epoch -b events 2>/dev/null | tr -d '\r' | grep -E ' (am_anr|am_kill|am_proc_died) *: ' >"$1/events.txt"
    badb logcat -d -v epoch -b main -b system -b crash 2>/dev/null | tr -d '\r' |
        grep -E 'ANR|not responding|InputDispatcher|crash_dump|tombstoned|debuggerd|Killing|zumros-drill' |
        head -400 >"$1/logcat.txt"
}

# freeze_facts <dir>: the freeze, the thaw, and Android's events about the frozen process, for the
# judges, added to <dir>/facts. Android's times are put on the drill's clock by the measured
# offset and counted from the freeze, as are the call's Home keys and taps. Also <dir>/android.txt.
freeze_facts() {
    local dir=$1 t0 pids off re line stamp tag pid ms rel reason anrs=0 kill='' kill_ms='' homes='' taps='' thaw
    t0=$(sed -n 's/^t0=//p' "$dir/froze")
    pids=$(sed -n 's/^pids=//p' "$dir/froze")
    off=$(cat "$dir/offset" 2>/dev/null)
    thaw=$dir/thaw
    : >"$dir/android.txt"
    [ -n "$off" ] || echo "    the device's clock against the drill's is not known: no time below" >>"$dir/android.txt"
    re='^ *([0-9]+\.[0-9]+) .* (am_anr|am_kill|am_proc_died) *: \[[0-9]+,([0-9]+),'
    while IFS= read -r line; do
        [[ $line =~ $re ]] || continue
        stamp=${BASH_REMATCH[1]}
        tag=${BASH_REMATCH[2]}
        pid=${BASH_REMATCH[3]}
        [[ " $pids " == *" $pid "* ]] || continue
        rel=
        if [ -n "$off" ] && ms=$(epoch_ms "$stamp"); then rel=$((ms - off - t0)); fi
        case $tag in
        am_anr)
            anrs=$((anrs + 1))
            echo "$([ -n "$rel" ] && printf '%8s s' "$(secs "$rel")")  am_anr: $pid does not respond" >>"$dir/android.txt"
            ;;
        am_kill)
            reason=${line##*,}
            reason=${reason%]}
            if [ -z "$kill" ]; then
                kill=$reason
                kill_ms=$rel
            fi
            echo "$([ -n "$rel" ] && printf '%8s s' "$(secs "$rel")")  am_kill: $pid ended: $reason" >>"$dir/android.txt"
            ;;
        am_proc_died) echo "$([ -n "$rel" ] && printf '%8s s' "$(secs "$rel")")  am_proc_died: $pid" >>"$dir/android.txt" ;;
        esac
    done <"$dir/events.txt"
    [ "$anrs$kill" != 0 ] || echo "    no event about $pids" >>"$dir/android.txt"
    if [ -e "$dir/trace.tsv" ]; then
        homes=$(awk -F'\t' -v t0="$t0" '$4 == "shell input keyevent KEYCODE_HOME" { printf "%s%d-%d", (n++ ? "," : ""), $1 - t0, $2 - t0 }' "$dir/trace.tsv")
        taps=$(awk -F'\t' -v t0="$t0" '$4 ~ /^shell input tap / { printf "%s%d", (n++ ? "," : ""), $1 - t0 }' "$dir/trace.tsv")
    fi
    {
        echo "pids=$pids"
        echo "held=$(sed -n 's/^held=//p' "$dir/froze")"
        echo "after_pids=$(sed -n 's/^after_pids=//p' "$dir/froze")"
        echo "thaw_ms=$(sed -n 's/^at_ms=//p' "$thaw" 2>/dev/null)"
        echo "before=$(sed -n 's/^before=//p' "$thaw" 2>/dev/null)"
        echo "after=$(sed -n 's/^after=//p' "$thaw" 2>/dev/null)"
        echo "settled=$(sed -n 's/^settled=//p' "$thaw" 2>/dev/null)"
        echo "settled_ms=$(sed -n 's/^settled_ms=//p' "$thaw" 2>/dev/null)"
        echo "offset_ms=$off"
        echo "anrs=$anrs"
        echo "kill=$kill"
        echo "kill_ms=$kill_ms"
        echo "homes=$homes"
        echo "taps=$taps"
    } >>"$dir/facts"
}

# --- Judging a call: the same rules judge the scenarios and the controls ---

# jv <scenario> <check> <expected> <found> <0 when it held>: a verdict, unless $quiet; the status.
jv() {
    [ -n "${quiet:-}" ] || verdict "$@"
    return "$5"
}

# judge_open <dir> <scenario> <from s> <to s> [quiet]: the check's wait engaged, as the check
# before it never could (it pressed Wait for the launcher, tried the three ways again, or tried
# more than three times), the list opened between <from> and <to> s, and the check's log says so.
judge_open() {
    local d=$1 s=$2 quiet=${5:-} all=0 engaged=no logs=yes ms tries waits rounds
    ms=$(fact "$d" ms)
    tries=$(fact "$d" tries)
    waits=$(fact "$d" waits)
    rounds=$(fact "$d" rounds)
    if ((waits > 0 || rounds > 0 || tries > 3)); then engaged=yes; fi
    jv "$s" "the check's wait engaged" "yes: Wait pressed, the three ways tried again, or more than 3 tries" \
        "$engaged: $tries tries, Wait pressed $waits times, the three ways tried again $rounds times, $(fact "$d" dumpfails) UI dumps failed" \
        "$(held_by test "$engaged" = yes)" || all=1
    jv "$s" "the list opened" "0 (opened)" "$(fact "$d" rc)" "$(held_by test "$(fact "$d" rc)" = 0)" || all=1
    jv "$s" "seconds from the freeze to the open list" "$3 to $4" "$(secs "${ms:-0}")" "$(held_by between "${ms:-0}" "$3" "$4")" || all=1
    [ "$(fact "$d" opened_said)" = yes ] || logs=no
    [ "$(fact "$d" waits_said)" = "$waits" ] || logs=no
    if ((tries > 3)) && [ "$(fact "$d" answered_said)" != yes ]; then logs=no; fi
    jv "$s" "the check's log says so" "yes: the list opened, each Wait pressed, and after more than 3 tries when the launcher answered" \
        "$logs: opened $(fact "$d" opened_said), Wait pressed $(fact "$d" waits_said) of $waits, answered after: $(fact "$d" answered_said)" \
        "$(held_by test "$logs" = yes)" || all=1
    return "$all"
}

# same_process <pids> <pids after>: the same processes, and some.
same_process() { [ -n "$1" ] && [ "$1" = "$2" ]; }

# judge_held <dir> <scenario> <seconds> [quiet]: the launcher was held from the freeze to its
# time, thawed then, ran again within 10 s, and is the same process after it.
judge_held() {
    local d=$1 s=$2 quiet=${4:-} all=0 at held before settled pids after_pids
    held=$(fact "$d" held)
    before=$(fact "$d" before)
    at=$(fact "$d" thaw_ms)
    settled=$(fact "$d" settled)
    pids=$(fact "$d" pids)
    after_pids=$(fact "$d" after_pids)
    jv "$s" "the launcher is held once frozen" "held (T: stopped)" "${held:-none}" "$(held_by held_ok "$held")" || all=1
    jv "$s" "it is still held when its time is up" "held (T: stopped)" "${before:-none}" "$(held_by held_ok "$before")" || all=1
    jv "$s" "the drill thaws it after" "$3.0 s, give or take 2 s" "$(secs "${at:-0}") s" \
        "$(held_by within "$at" $(($3 * 1000 - 2000)) $(($3 * 1000 + 2000)))" || all=1
    jv "$s" "it runs again after the thaw" "running, within 10 s" \
        "${settled:-none}, $(secs "$(fact "$d" settled_ms)") s after the thaw; first read: $(fact "$d" after)" \
        "$(held_by running_ok "$settled")" || all=1
    jv "$s" "it is the same process throughout" "${pids:-a process}" "${after_pids:-none}" "$(held_by same_process "$pids" "$after_pids")" || all=1
    return "$all"
}

# home_at <end ms> <homes>: the start of the Home key ("start-end,...", ms from the freeze) that
# the end of the process came with: from 0.5 s before the key began to 2 s after it ended.
home_at() {
    local h
    [ -n "${1:-}" ] || return 1
    for h in ${2//,/ }; do
        [[ $h =~ ^(-?[0-9]+)-(-?[0-9]+)$ ]] || continue
        if (($1 >= BASH_REMATCH[1] - 500 && $1 <= BASH_REMATCH[2] + 2000)); then
            echo "${BASH_REMATCH[1]}"
            return 0
        fi
    done
    return 1
}

# home_starts <homes>: when each Home key began, in seconds from the freeze.
home_starts() {
    local h out=
    for h in ${1//,/ }; do out="$out $(secs "${h%%-*}") s"; done
    echo "${out# }"
}

# new_process <frozen pids> <pids after>: a launcher process runs after, and none was frozen.
new_process() {
    local p
    [ -n "${2:-}" ] || return 1
    for p in $2; do [[ " $1 " != *" $p "* ]] || return 1; done
}

# opened_by_new <status> <said> <frozen pids> <pids after>: the list opened, the check said so,
# and the launcher that opened it is a process that was not frozen.
opened_by_new() { [ "$1" = 0 ] && [ "$2" = yes ] && new_process "$3" "$4"; }

# waited <presses> <said>: the check pressed Wait, and its log says so for each press.
waited() { [[ ${1:-} =~ ^[0-9]+$ ]] && (($1 >= 1)) && [ "${2:-}" = "$1" ]; }

# after_end <ms> <end ms>: the list opened after the end and before the check's limit.
after_end() { [ -n "${2:-}" ] && within "${1:-}" $(($2 + 1)) $((drawer_wait * 1000 - 1)); }

# judge_ended <dir> <scenario> <seconds> [quiet]: what Android 14 does with a launcher that stays
# frozen. It finds it not responding and asks whether to wait; the check presses Wait; Android
# asks again about 5 s later, and one of the check's Home keys closes the question, which ends
# the process ("user request after error"); a new launcher process opens the list after that and
# before the check's limit. Nothing let the frozen process go before: when the drill's timer
# comes, it is gone.
judge_ended() {
    local d=$1 s=$2 quiet=${4:-} all=0 held pids anrs waits said kill kill_ms homes home t tap='' rc said_open ms after_pids at before found
    held=$(fact "$d" held)
    pids=$(fact "$d" pids)
    anrs=$(fact "$d" anrs)
    waits=$(fact "$d" waits)
    said=$(fact "$d" waits_said)
    kill=$(fact "$d" kill)
    kill_ms=$(fact "$d" kill_ms)
    homes=$(fact "$d" homes)
    rc=$(fact "$d" rc)
    said_open=$(fact "$d" opened_said)
    ms=$(fact "$d" ms)
    after_pids=$(fact "$d" after_pids)
    at=$(fact "$d" thaw_ms)
    before=$(fact "$d" before)
    jv "$s" "the launcher is held once frozen" "held (T: stopped)" "${held:-none}" "$(held_by held_ok "$held")" || all=1
    jv "$s" "Android finds it not responding" "an ANR event for ${pids:-it}" "${anrs:-0}" \
        "$(held_by test "${anrs:-0}" -ge 1)" || all=1
    jv "$s" "the system asks, and the check presses Wait" "1 or more times, each in its log" \
        "${waits:-0} times, ${said:-0} in its log" "$(held_by waited "$waits" "$said")" || all=1
    jv "$s" "Android ends the frozen launcher" "ended: user request after error" "${kill:-not ended}" \
        "$(held_by test "$kill" = "user request after error")" || all=1
    if home=$(home_at "$kill_ms" "$homes"); then
        for t in $(fact "$d" taps | tr ',' ' '); do ((t < home)) && tap=$t; done
        found="ended at $(secs "$kill_ms") s, the check's Home key at $(secs "$home") s${tap:+, $(secs $((home - tap))) s after its Wait}"
    elif [ -n "$kill_ms" ]; then
        found="ended at $(secs "$kill_ms") s; the check's Home keys at: $(home_starts "$homes")"
    else
        found="no end on the drill's clock"
    fi
    jv "$s" "the end comes with one of the check's Home keys" "from 0.5 s before a Home key to 2 s after it" "$found" \
        "$(held_by home_at "$kill_ms" "$homes")" || all=1
    jv "$s" "a new launcher process opens the list" "status 0, said, a process other than ${pids:-the frozen one}" \
        "status ${rc:-none}, said ${said_open:-no}, process ${after_pids:-none}" \
        "$(held_by opened_by_new "$rc" "$said_open" "$pids" "$after_pids")" || all=1
    jv "$s" "seconds from the freeze to the open list" "after the end, before $drawer_wait.0" "$(secs "${ms:-0}")" \
        "$(held_by after_end "$ms" "$kill_ms")" || all=1
    jv "$s" "the drill's timer comes after" "$3.0 s, give or take 2 s" "$(secs "${at:-0}") s" \
        "$(held_by within "$at" $(($3 * 1000 - 2000)) $(($3 * 1000 + 2000)))" || all=1
    jv "$s" "nothing is left of the frozen process by then" gone "${before:-none}" "$(held_by all_gone "$before")" || all=1
    return "$all"
}

# --- Steps ---

setup_device() {
    bdev settings put secure screensaver_enabled 0 >/dev/null 2>&1
    bdev settings put system screen_off_timeout 2147483647 >/dev/null 2>&1
    bdev svc power stayon true >/dev/null 2>&1
    display=$(display_size)
    dlog "display: $display; freeze: $method"
}

# ready <name>: the launcher opens its list at once, as the check opens it, within three calls:
# the sign that it is ready before a freeze, and that it is back after one. Ends on the home
# screen.
ready() {
    local name=$1 n dir t0 from last=
    for n in 1 2 3; do
        dir=$drill_out/$name-$n
        from=$(($(wc -l <"$adb_trace") + 1))
        t0=$(drill_now)
        run_check_call "$dir"
        facts "$dir" "$t0" "$(drill_now)" "$from"
        story "$dir" "$t0"
        last="call $n: status $(fact "$dir" rc), $(secs "$(fact "$dir" ms)") s, $(fact "$dir" tries) tries, Wait pressed $(fact "$dir" waits) times"
        if [ "$(fact "$dir" rc)" = 0 ] && [ "$(fact "$dir" waits)" = 0 ] && [ "$(fact "$dir" rounds)" = 0 ] &&
            [ "$(fact "$dir" answered_said)" = no ]; then
            ready_dir=$dir
            verdict "$name" "the launcher opens its list at once" yes "yes, $last" 0
            go_home
            return 0
        fi
    done
    verdict "$name" "the launcher opens its list at once" yes "no, in 3 calls; $last" 1
    return 1
}

# dump_once: one UI dump, as check.sh's dump() makes it, without trying again.
dump_once() {
    # shellcheck disable=SC2016 # the device's shell expands it
    badb exec-out 'f=/sdcard/drill-ui.xml; rm -f $f; r=$(uiautomator dump $f 2>&1); cat $f 2>/dev/null || echo "DUMP-FAILED $r"' | tr -d '\r'
}

list_or_not() {
    case $1 in
    "") echo "no list: no UI dump" ;;
    "DUMP-FAILED "*) echo "no list: the UI dump failed (${1#DUMP-FAILED })" ;;
    *) if ui has "$drawer_ids" <<<"$1"; then echo "the list"; else echo "no list: $(texts_of "$1")"; fi ;;
    esac
}

# freeze_now <dir> <id> <seconds>: lets nothing earlier stay held or armed, arms the emulator's
# timer, freezes the launcher and starts the drill's timer; $freeze_t0 is the freeze's time in
# ms. 1 when any of it cannot be done: then nothing is frozen. Not to be called in a command
# substitution, which would keep neither what it sets nor its timer.
freeze_now() {
    local dir=$1 id=$2 s=$3 pids said
    let_go_before "$id" || return 1
    read -ra pids <<<"$(launcher_pids)"
    if [ "${#pids[@]}" = 0 ]; then
        verdict "$id" "the launcher runs before the freeze" "a process" none 1
        return 1
    fi
    if ! arm_backstop "$id" $((s + 30)) "${pids[@]}"; then
        verdict "$id" "the emulator's own timer is armed before the freeze" yes no 1
        return 1
    fi
    frozen_pids="${pids[*]}"
    # shellcheck disable=SC2086 # one word per process
    frozen_all=$(words $frozen_all "${pids[@]}")
    frozen_ever=1
    save_state
    said=$(freeze_launcher "${pids[@]}" 2>&1 | tr -d '\r' | paste -sd' ' -)
    freeze_t0=$(drill_now)
    schedule_thaw "$dir" "$id" "$freeze_t0" "$s"
    printf 'pids=%s\nheld=%s\nsaid=%s\nt0=%s\n' "${pids[*]}" "$(held "${pids[@]}")" "$said" "$freeze_t0" >"$dir/froze"
    dlog "$id: froze $launcher_pkg (${pids[*]}): $(sed -n 's/^held=//p' "$dir/froze")${said:+; $said}; the drill thaws it $s s later, the emulator $((s + 30)) s later"
}

# android_said <dir> <id>: Android's events about the frozen launcher, into the drill's log.
android_said() {
    dlog "$2: Android, on the drill's clock from the freeze:"
    sed 's/^/    /' "$1/android.txt"
}

# The probe: does the freeze hold the launcher in front, and does it come back from it? It asks
# for the list with the check's own swipe, which this launcher answers at once when it runs; a
# touch of a frozen window may be held, so the swipe is given 10 s and the freeze 60 s.
probe() {
    local dir=$drill_out/probe t0 xml d1 shown after w h ok=0
    mkdir -p "$dir/ui"
    out=$dir
    w=${display%x*}
    h=${display#*x}
    go_home
    clear_logs
    clock_offset "$dir" probe
    freeze_now "$dir" probe 60 || return 1
    t0=$freeze_t0
    adb_bound=10 bdev input swipe $((w / 2)) $((h * 55 / 100)) $((w / 2)) $((h * 15 / 100)) 250 >/dev/null 2>&1
    sleep 3
    xml=$(dump_once)
    d1=$(($(drill_now) - t0))
    shown=$(list_or_not "$xml")
    await_thaw
    sleep 3
    after=$(list_or_not "$(dump_once)")
    echo "after_pids=$(launcher_pids)" >>"$dir/froze"
    events "$dir"
    freeze_facts "$dir"
    android_said "$dir" probe
    judge_held "$dir" probe 60
    verdict probe "asked for its list while frozen, the launcher does not show it" "no list" "$shown" \
        "$(held_by test "$shown" != "the list")"
    verdict probe "that UI dump ended before the thaw" "before 60.0 s" "$(secs "$d1") s" "$(held_by test "$d1" -lt 59000)"
    dlog "probe: what it was asked while frozen, 3 s after the thaw: ${after}"
    grep -q $'\tFAILED$' <(grep $'^probe\t' "$drill_results") && ok=1
    ready probe-after || ok=1
    return "$ok"
}

# scenario <name> <seconds>: the launcher frozen for <seconds> from just before the check's call,
# and thawed by the drill's timer then, whatever the check or Android is doing.
scenario() {
    local name=$1 s=$2 dir t0 t1 from
    dir=$drill_out/$name
    mkdir -p "$dir/ui"
    # Android's log of this freeze only.
    clear_logs
    clock_offset "$dir" "$name"
    freeze_now "$dir" "$name" "$s" || return 1
    t0=$freeze_t0
    from=$(($(wc -l <"$adb_trace") + 1))
    run_check_call "$dir"
    t1=$(drill_now)
    await_thaw
    echo "after_pids=$(launcher_pids)" >>"$dir/froze"
    facts "$dir" "$t0" "$t1" "$from"
    story "$dir" "$t0"
    events "$dir"
    freeze_facts "$dir"
    dlog "$name: the check's steps, timed from the freeze; the drill's timer came at $(secs "$(fact "$dir" thaw_ms)") s:"
    sed 's/^/    /' "$dir/story.txt"
    android_said "$dir" "$name"
    dlog "$name: the call ended $(secs $((t1 - t0))) s after the freeze with status $(fact "$dir" rc)"
}

controls() {
    local found
    if judge_open "$baseline_dir" S40 40 "$drawer_wait" quiet; then found=accepted; else found=rejected; fi
    verdict control "the baseline, with no freeze, judged as S40" rejected "$found" "$(held_by test "$found" = rejected)"
    if judge_ended "$drill_out/S40" S150 150 quiet; then found=accepted; else found=rejected; fi
    verdict control "S40, judged as S150" rejected "$found" "$(held_by test "$found" = rejected)"
    if judge_held "$drill_out/S150" S40 40 quiet && judge_open "$drill_out/S150" S40 40 "$drawer_wait" quiet; then
        found=accepted
    else
        found=rejected
    fi
    verdict control "S150, judged as S40" rejected "$found" "$(held_by test "$found" = rejected)"
}

# --- Rehearsals of the ways a drill ends, on the emulator ---

# The drill that a rehearsal stops: this script, as a process of its own. env gives it SIGINT
# back, so that its trap can take it even when the drill itself was started with SIGINT ignored,
# as a shell starts what it runs in the background: exec would pass that on.
hold_script=$here/drill.sh
hold_child() { exec env --default-signal=INT bash "$hold_script" --hold "$@"; }

# drill_hold <dir> <id> <seconds> <how>: the drill that a rehearsal stops (drill.sh --hold). It
# passes the same gates and freezes the launcher as a scenario does, with the emulator's timer,
# the drill's timer and the exit trap, then waits for its timer: the drill that started it stops
# it first with SIGINT or SIGTERM, or kills it; with "error" it fails by itself 3 s after the
# freeze.
drill_hold() {
    local dir=$1 id=$2 s=$3 how=$4
    drill_out=$dir
    mkdir -p "$dir"
    drill_results=$dir/results.tsv
    : >"$drill_results"
    adb_trace=
    drill_pid=$BASHPID
    install_traps
    gate_runner || return 2
    gate_device || return 2
    method=${DRILL_METHOD:-}
    launcher_pkg=${DRILL_LAUNCHER:-}
    if ! [[ $method =~ ^(su|adb-root|am-freeze)$ && $launcher_pkg =~ ^[A-Za-z0-9_.]+$ && $how =~ ^(int|term|error|kill)$ ]]; then
        dlog "a rehearsal's drill needs DRILL_METHOD, DRILL_LAUNCHER and a way to end"
        return 2
    fi
    freeze_now "$dir" "$id" "$s" || return 1
    if [ "$how" = error ]; then
        sleep 3
        # shellcheck disable=SC2154 # never set: the error the rehearsal makes
        : "${drill_no_such_value:?the rehearsal fails here on purpose}"
    fi
    echo "$$" >"$dir/waiting"
    await_thaw
}

# sleep_until <ms>: until then, on the drill's clock.
sleep_until() {
    local left=$(($1 - $(drill_now)))
    ((left > 0)) || return 0
    sleep "$(printf '%d.%03d' $((left / 1000)) $((left % 1000)))"
}

# rehearse <how> <seconds>: a drill of its own freezes the launcher for <seconds>; 2 s later it
# is stopped with SIGINT or SIGTERM, or killed outright (kill), or it fails by itself (error).
# Then what it left: its exit status, what its trap said, the launcher running again, and no
# timer left on the emulator. After a kill nothing but the emulator's own timer can thaw the
# launcher, 30 s after the freeze's time. 1 when a check failed.
rehearse() {
    local how=$1 s=$2 id=abort-$1 dir pids t0='' n=0 job status states first='' want said found left
    dir=$drill_out/$id
    mkdir -p "$dir"
    let_go_before "$id" || return 1
    read -ra pids <<<"$(launcher_pids)"
    if [ "${#pids[@]}" = 0 ]; then
        verdict "$id" "the launcher runs before the freeze" "a process" none 1
        return 1
    fi
    # Should this drill be stopped meanwhile, its cleanup thaws what the other one froze.
    # shellcheck disable=SC2086 # one word per process
    frozen_all=$(words $frozen_all "${pids[@]}")
    frozen_ever=1
    save_state
    (
        export DRILL_METHOD=$method DRILL_LAUNCHER=$launcher_pkg
        hold_child "$dir" "$id" "$s" "$how"
    ) >"$dir/child.log" 2>&1 &
    hold_job=$!
    job=$hold_job
    while ((n < child_bound * 5)); do
        t0=$(sed -n 's/^t0=//p' "$dir/froze" 2>/dev/null)
        if [ -n "$t0" ] && { [ "$how" = error ] || [ -s "$dir/waiting" ]; }; then break; fi
        kill -0 "$job" 2>/dev/null || break
        command sleep 0.2
        n=$((n + 1))
    done
    if [ -z "$t0" ] || { [ "$how" != error ] && [ ! -s "$dir/waiting" ]; }; then
        stop_child
        verdict "$id" "the rehearsal's drill freezes the launcher and waits" "frozen, waiting" \
            "no: $(tail -2 "$dir/child.log" | paste -sd' ' -)" 1
        sed 's/^/    /' "$dir/child.log"
        return 1
    fi
    read -ra pids <<<"$(sed -n 's/^pids=//p' "$dir/froze")"
    # Without its stderr, so that the shell's notice of the killed job, with a process number,
    # stays out of the drill's log.
    {
        case $how in
        int | term)
            sleep 2
            kill -"${how^^}" "$(<"$dir/waiting")"
            ;;
        kill)
            sleep 2
            # shellcheck disable=SC2046 # one word per process
            kill -KILL $(tree_pids "$job")
            ;;
        esac
        n=0
        while kill -0 "$job" && ((n < child_bound * 5)); do
            command sleep 0.2
            n=$((n + 1))
        done
        if kill -0 "$job"; then
            dlog "$id: the rehearsal's drill still ran $child_bound s later: stopped"
            stop_child
        fi
        wait "$job"
        status=$?
    } 2>/dev/null
    hold_job=
    case $how in
    int) want=130 said="stopped by SIGINT" ;;
    term) want=143 said="stopped by SIGTERM" ;;
    error) want=1 said="the rehearsal fails here on purpose" ;;
    kill) want=137 said= ;;
    esac
    verdict "$id" "the drill that holds it frozen ends with its status" "$want" "$status" "$(held_by test "$status" = "$want")"
    if [ -n "$said" ]; then
        if grep -qF -- "$said" "$dir/child.log" && grep -qF "cleanup: nothing the drill froze is held" "$dir/child.log"; then
            found=yes
        else
            found="no: $(tail -2 "$dir/child.log" | paste -sd' ' -)"
        fi
        verdict "$id" "its exit trap thaws the launcher, and says so" "yes: $said; cleanup: nothing the drill froze is held" \
            "$found" "$(held_by test "$found" = yes)"
        states=$(settle "${pids[@]}")
        verdict "$id" "the launcher runs again" "running, within 10 s" "${pids[*]}: ${states:-no answer}" "$(held_by running_ok "$states")"
    else
        sleep_until $((t0 + (s + 3) * 1000))
        states=$(held "${pids[@]}")
        verdict "$id" "nothing thaws it in the drill's place" "held, $((s + 3)) s after the freeze" "${states:-no answer}" \
            "$(held_by held_ok "$states")"
        while :; do
            states=$(held "${pids[@]}")
            if running_ok "$states"; then
                first=$(($(drill_now) - t0))
                break
            fi
            (($(drill_now) - t0 < (s + 40) * 1000)) || break
            sleep 1
        done
        if [ -n "$first" ]; then
            found="running at $(secs "$first") s"
        else
            found="still ${states:-no answer} at $(secs $(($(drill_now) - t0))) s"
        fi
        verdict "$id" "the emulator's own timer thaws it" "running from $((s + 25)) to $((s + 33)) s after the freeze" \
            "$found" "$(held_by within "$first" $(((s + 25) * 1000)) $(((s + 33) * 1000)))"
    fi
    left=$(markers_left) || left=unreadable
    verdict "$id" "no timer is left on the emulator" none "${left:-none}" "$(held_by test -z "$left")"
    dlog "$id: the log of the drill it stopped:"
    sed 's/^/    /' "$dir/child.log"
    ! grep -q $'\tFAILED$' <(grep "^$id"$'\t' "$drill_results")
}

# rehearsals: the ways a drill ends, one after another, each followed by the launcher opening its
# list at once again. They stop at the first that fails.
rehearsals() {
    local how
    for how in int term error kill; do
        if [ "$how" = kill ]; then rehearse kill 10; else rehearse "$how" 60; fi || return 1
        ready "abort-$how-after" || return 1
    done
}

# --- Every way out ---

tree_pids() {
    local c
    echo "$1"
    for c in $(ps -o pid= --ppid "$1" 2>/dev/null); do tree_pids "$c"; done
}

stop_job() {
    [ -n "${1:-}" ] || return 0
    # shellcheck disable=SC2046 # one word per process
    kill -TERM $(tree_pids "$1") 2>/dev/null
    return 0
}

# stop_child: a rehearsal's drill that still runs: SIGTERM, which its trap takes, then SIGKILL
# for all it started, 10 s later.
stop_child() {
    local n=0
    [ -n "$hold_job" ] || return 0
    kill -TERM "$hold_job" 2>/dev/null
    while kill -0 "$hold_job" 2>/dev/null && ((n < 50)); do
        command sleep 0.2
        n=$((n + 1))
    done
    # shellcheck disable=SC2046 # one word per process
    kill -KILL $(tree_pids "$hold_job") 2>/dev/null
    hold_job=
}

# On every way out: stops the check's call, the drill's timer and a rehearsal's drill, thaws all
# that the drill froze and the launcher's current processes, and checks that nothing is still
# held. Sends nothing to the device unless the drill froze something.
cleanup() {
    local pids states left
    ((cleaned)) && return 0
    cleaned=1
    stop_job "$check_job"
    stop_job "$thaw_job"
    stop_child
    check_job=
    thaw_job=
    ((frozen_ever)) || return 0
    adb_bound=10
    read -ra pids <<<"$frozen_all $(launcher_pids)"
    continue_launcher "${pids[@]}" >/dev/null 2>&1
    read -ra pids <<<"$frozen_all"
    states=$(settle "${pids[@]}")
    if released_ok "$states"; then
        bdev "rm -f /data/local/tmp/zumros-drill-*" >/dev/null 2>&1
        left=$(markers_left) || left=unreadable
        cleanup_said="nothing held ($frozen_all: $states); timers left: ${left:-none}"
        save_state
        if [ -z "$left" ]; then
            dlog "cleanup: nothing the drill froze is held ($frozen_all: $states); the emulator's timers are disarmed"
        else
            dlog "cleanup: nothing the drill froze is held ($frozen_all: $states); timers not seen disarmed: $left"
        fi
    else
        cleanup_said="not confirmed ($frozen_all: ${states:-no answer})"
        save_state
        dlog "cleanup: the thaw is not confirmed ($frozen_all: ${states:-no answer}); the emulator's own timer thaws it"
        echo "::error title=Launcher drill::The thaw is not confirmed; the emulator's own timer thaws the launcher"
    fi
}

on_signal() {
    exec 1>&"$drill_stdout" 2>&"$drill_stderr"
    dlog "stopped by SIG$1"
    trap - "$1"
    exit $((128 + $2))
}

# The signals first: a bash that sets its exit trap while it ignores SIGINT, as a background
# subshell does until it traps it, ignores SIGINT for good (drill-test.sh's case int).
install_traps() {
    # The drill's own output, for its traps: a signal may come while a step's output goes
    # elsewhere (bdev ... >/dev/null), and the trap's lines must not go with it.
    exec {drill_stdout}>&1 {drill_stderr}>&2
    trap 'on_signal INT 2' INT
    trap 'on_signal TERM 15' TERM
    trap 'on_signal HUP 1' HUP
    trap cleanup EXIT
}

# save_state: the drill's record of what it froze and how, for --after-cancel. Written whole, then
# moved into place, so that it is never read half written.
save_state() {
    [ -n "$drill_out" ] || return 0
    printf 'pid=%s\nmethod=%s\nlauncher=%s\nfrozen_all=%s\nfrozen_ever=%s\ncleanup=%s\n' \
        "$drill_pid" "$method" "$launcher_pkg" "$frozen_all" "$frozen_ever" "$cleanup_said" >"$drill_out/state.new" &&
        mv -f "$drill_out/state.new" "$drill_out/state"
}

state_value() { sed -n "s/^$1=//p" "$drill_out/state" 2>/dev/null | tail -1; }

# drill_left <pid>: the drill's processes that still run, if <pid> is still the drill's.
drill_left() {
    local p st
    [[ ${1:-} =~ ^[0-9]+$ ]] && [ -d "/proc/$1" ] || return 0
    tr '\0' ' ' <"/proc/$1/cmdline" 2>/dev/null | grep -q drill || return 0
    for p in $(tree_pids "$1"); do
        st=$(cat "/proc/$p/stat" 2>/dev/null) || continue
        st=${st##*) }
        [ "${st%% *}" = Z ] || echo "$p"
    done
}

after_ok() { released_ok "$1" && [ -z "$2" ]; }

# drill_after_cancel <out-dir>: what a cancelled drill left, set right (see the top).
drill_after_cancel() {
    local pid left still n=0 ready pids states marks ok said
    drill_out=${1:-}
    if [ -z "$drill_out" ]; then
        echo "usage: drill.sh --after-cancel <out-dir>" >&2
        return 2
    fi
    if [ ! -s "$drill_out/state" ]; then
        dlog "after the cancel: the drill left no record, so it had frozen nothing"
        return 0
    fi
    drill_results=$drill_out/results.tsv
    adb_trace=$drill_out/adb-trace.tsv
    pid=$(state_value pid)
    drill_pid=$pid
    left=$(drill_left "$pid" | paste -sd' ' -)
    if [ -n "$left" ]; then
        # shellcheck disable=SC2086 # one word per process
        kill -KILL $left 2>/dev/null
        while [ -n "$(drill_left "$pid")" ] && ((n < 25)); do
            command sleep 0.2
            n=$((n + 1))
        done
        still=$(drill_left "$pid" | paste -sd' ' -)
        dlog "after the cancel: stopped what was left of the drill: $left${still:+; still there: $still}"
    else
        dlog "after the cancel: nothing of the drill runs any more"
    fi
    if [ "$(state_value frozen_ever)" != 1 ]; then
        dlog "after the cancel: the drill had frozen nothing"
        return 0
    fi
    gate_runner || return 2
    ready=$(badb devices 2>/dev/null | tr -d '\r' | awk -F'\t' 'NF >= 2 && $2 == "device"' | grep -c .)
    if [ "$ready" = 0 ]; then
        dlog "after the cancel: no device is ready any more; nothing of the emulator outlasts the runner"
        return 0
    fi
    gate_device || return 2
    method=$(state_value method)
    launcher_pkg=$(state_value launcher)
    frozen_all=$(state_value frozen_all)
    frozen_ever=1
    if ! [[ $method =~ ^(su|adb-root|am-freeze)$ && $launcher_pkg =~ ^[A-Za-z0-9_.]+$ && $frozen_all =~ ^[0-9]+( [0-9]+)*$ ]]; then
        verdict after-cancel "the drill's record can be read" "a way to freeze, the launcher, the processes" \
            "${method:-none}, ${launcher_pkg:-none}, ${frozen_all:-none}" 1
        return 1
    fi
    said=$(state_value cleanup)
    dlog "after the cancel: the drill's own cleanup: ${said:-not done}"
    cleaned=0
    cleanup
    read -ra pids <<<"$frozen_all"
    states=$(held "${pids[@]}")
    marks=$(markers_left) || marks=unreadable
    ok=$(held_by after_ok "$states" "$marks")
    verdict after-cancel "nothing the drill froze is held, and no timer is left" "none held; markers: none" \
        "$frozen_all: ${states:-no answer}; markers: ${marks:-none}" "$ok"
    [ "$ok" = 0 ]
}

finish() {
    local total failed
    total=$(wc -l <"$drill_results")
    failed=$(grep -c $'\tFAILED$' "$drill_results")
    dlog "$total checks, $failed failed"
    awk -F'\t' '$5 != "ok" { print "::error title=Launcher drill · " $1 "::" $2 ": expected " $3 ", found " $4 }' "$drill_results"
}

end_ok() { released_ok "$1" && running_ok "$2"; }

# end_check: after the cleanup, nothing the drill froze is held, and the launcher runs.
end_check() {
    local pids all now
    cleanup
    read -ra pids <<<"$frozen_all"
    all=$(held "${pids[@]}")
    read -ra pids <<<"$(launcher_pids)"
    now=$(held "${pids[@]}")
    verdict end "nothing the drill froze is held, and the launcher runs" "none held; the launcher running" \
        "$frozen_all: ${all:-no answer}; the launcher, ${pids[*]:-no process}: ${now:-no answer}" "$(held_by end_ok "$all" "$now")"
}

drill_main() {
    drill_out=${1:-}
    if [ -z "$drill_out" ]; then
        echo "usage: drill.sh <out-dir>" >&2
        return 2
    fi
    mkdir -p "$drill_out"
    drill_results=$drill_out/results.tsv
    : >"$drill_results"
    adb_trace=$drill_out/adb-trace.tsv
    : >"$adb_trace"
    drill_pid=$BASHPID
    install_traps
    save_state

    gate_runner || { finish; return 2; }
    gate_device || { finish; return 2; }
    gate_limit || { finish; return 1; }
    pick_method
    save_state
    if [ "$method" = none ]; then
        dlog "no way to freeze the launcher: stopped, nothing frozen"
        finish
        return 3
    fi
    setup_device
    ready S0 || { finish; return 1; }
    baseline_dir=$ready_dir
    find_launcher || { finish; return 1; }
    save_state
    if ! probe; then
        dlog "the probe did not show that the freeze holds the launcher and lets it go: stopped without forcing"
        finish
        return 3
    fi

    scenario S40 40 || { finish; return 1; }
    judge_held "$drill_out/S40" S40 40
    judge_open "$drill_out/S40" S40 40 "$drawer_wait"
    ready S40-after || { finish; return 1; }

    scenario S150 150 || { finish; return 1; }
    judge_ended "$drill_out/S150" S150 150
    controls
    if ready S150-after; then rehearsals; fi

    end_check
    finish
    ((drill_failures == 0))
}

# Sourced by drill-test.sh for its functions only.
[ "${BASH_SOURCE[0]}" = "$0" ] || return 0

if [ "${1:-}" = --hold ]; then
    shift
    drill_hold "$@"
    exit $?
fi
if [ "${1:-}" = --after-cancel ]; then
    shift
    drill_after_cancel "$@"
    exit $?
fi
drill_main "$@"
