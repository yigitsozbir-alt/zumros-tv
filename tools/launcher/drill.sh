#!/usr/bin/env bash
# A drill for the phone launcher check's wait for a launcher that does not answer (check.sh,
# phone_open_drawer): on a throwaway phone emulator in CI it freezes Google's launcher for a set
# time and runs the check's own function against it, with the check's real 120 s limit and the
# real clock. Nothing in check.sh is changed, replaced or shortened.
#
#   tools/launcher/drill.sh <out-dir>
#
# Where: only on a runner that GitHub hosts for one job, against its one emulator. Anything else
# is refused before a device is sent a command (exit 2): a real phone, a TV, the Mi Stick, a
# second device, a computer or a runner of one's own.
#
# How, root first: with su, or else with adbd as root, the launcher's process is stopped with
# SIGSTOP and continued with SIGCONT, as a launcher that hangs. Without root it tries Android's
# own freezer (am freeze --sticky), and keeps it only if the probe below shows that it holds the
# launcher as a stop does. With neither it freezes nothing and stops (exit 3).
#
# What, each time after the launcher has shown that it opens its list at once:
#   probe  60 s   asked for its list while frozen, the launcher does not show it; once thawed it
#                 does, as the same process. A probe that fails stops the drill (exit 3).
#   S40    40 s   the check waits for the launcher, and the list opens 40 to 120 s after the
#                 freeze.
#   S150  150 s   the check gives up at its limit, 120 to 150 s after the freeze, before the
#                 launcher is thawed, says why and keeps the screens; once thawed, the list
#                 opens again.
# Then controls: the baseline judged as S40, S40 judged as S150 and S150 judged as S40 must all
# be rejected.
#
# Each freeze is ended at its time by the drill's own timer; at once by the drill's exit trap,
# after an error, INT, TERM or HUP; and, if the drill is killed outright, by a timer left on the
# emulator, 30 s after its time. The emulator is started without a snapshot and goes with the
# runner.
#
# <out-dir>/results.tsv: scenario, check, expected, found, "ok" or "FAILED". Beside it every adb
# command the check sent, with its times (adb-trace.tsv), and per call of the check its log, the
# account of its steps (story.txt), the kept screens and UI dumps, the thaw's record and the
# emulator's ANR events. Exit status 0 when every check passed, 1 when one failed, 2 when the
# drill refused to run, 3 when no freeze could be used. drill-test.sh tests this logic against a
# stand-in adb.
set -uo pipefail

here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=tools/launcher/check.sh
. "$here/check.sh"

form=phone
method=
launcher_pkg=
frozen_pids=
frozen_ever=0
check_job=
thaw_job=
cleaned=0
adb_bound=30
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
secs() { printf '%d.%d' $(($1 / 1000)) $((($1 % 1000) / 100)); }

# between <ms> <from s> <to s>: 0 when <from> <= ms < <to>.
between() { (($1 >= $2 * 1000 && $1 < $3 * 1000)); }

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

# --- Where the drill may run. Nothing is sent to a device before both gates pass. ---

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
    local uid said _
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
    if bdev am help 2>/dev/null | tr -d '\r' | grep -qE '^ *freeze( |$)'; then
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
# with Android's freezer, its cgroup's freeze flag, or unreadable.
held() {
    local pid f out=
    for pid in "$@"; do
        if [ "$method" = am-freeze ]; then
            f=$(bdev "cat /sys/fs/cgroup/uid_*/pid_$pid/cgroup.freeze 2>/dev/null" | tr -d '\r')
            out="$out freezer=${f:-unreadable}"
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

# released_ok <states>: no process is seen held: each runs again or is gone.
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

marker_of() { echo "/data/local/tmp/zumros-drill-$1"; }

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
        bdev "ps -A -o ARGS 2>/dev/null || ps -A -f" 2>/dev/null | tr -d '\r' | grep -qF "$m" && return 0
        sleep 1
    done
    return 1
}

disarm() { bdev rm -f "$(marker_of "$1")"; }

# thaw_on_time <dir> <id> <freeze ms>: the drill's own timer ends the freeze, and records how the
# launcher was just before (still held?) and after, and when. The emulator's own timer stays
# armed unless the launcher is seen to run again.
thaw_on_time() {
    local dir=$1 id=$2 t0=$3 before after at pids
    read -ra pids <<<"$frozen_pids"
    before=$(held "${pids[@]}")
    continue_launcher "${pids[@]}" >/dev/null 2>&1
    at=$(($(drill_now) - t0))
    after=$(held "${pids[@]}")
    if released_ok "$after"; then disarm "$id" >/dev/null 2>&1; fi
    printf 'at_ms=%s\nbefore=%s\nafter=%s\n' "$at" "$before" "$after" >"$dir/thaw"
    dlog "$id: thawed $(secs "$at") s after the freeze (before: $before; after: $after)"
}

# schedule_thaw <dir> <id> <freeze ms> <seconds>: thaws <seconds> after the freeze, whatever the
# check is doing then.
schedule_thaw() {
    local left=$(($4 * 1000 - ($(drill_now) - $3)))
    ((left > 0)) || left=0
    (
        sleep "$(printf '%d.%03d' $((left / 1000)) $((left % 1000)))"
        thaw_on_time "$1" "$2" "$3"
    ) &
    thaw_job=$!
}

await_thaw() {
    [ -z "$thaw_job" ] || wait "$thaw_job"
    thaw_job=
}

# --- The check's own call, and what it did ---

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

fact() { sed -n "s/^$2=//p" "$1/facts"; }

# story <dir> <from ms>: the check's steps, timed from the freeze (or the call's start).
story() {
    awk -F'\t' -v t0="$2" '{
        what = $4
        if (what ~ /uiautomator dump/) what = "UI dump"
        sub(/^shell /, "", what)
        printf "%8.1f s  took %5.1f s  %s%s\n", ($1 - t0) / 1000, ($2 - $1) / 1000, what, ($3 == 0 ? "" : "  (status " $3 ")")
    }' "$1/trace.tsv" >"$1/story.txt"
}

events() {
    badb logcat -d -b events 2>/dev/null | tr -d '\r' | grep -E 'am_anr|am_kill|am_proc_died' >"$1/events.txt"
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

# judge_giveup <dir> <scenario> <thawed at s> [quiet]: the check gave up at its limit, before the
# launcher was thawed, began no try after the limit, said why, and kept the screens.
judge_giveup() {
    local d=$1 s=$2 quiet=${4:-} all=0 ms why last shown=none
    ms=$(fact "$d" ms)
    why=$(fact "$d" why)
    last=$(fact "$d" last_try_ms)
    [ -z "$last" ] || shown="$(secs "$last") s"
    jv "$s" "the check gave up" "1 (gave up)" "$(fact "$d" rc)" "$(held_by test "$(fact "$d" rc)" = 1)" || all=1
    jv "$s" "why" "the list did not open within $drawer_wait s" "${why:-nothing}" "$(held_by test "$why" = "the list did not open within $drawer_wait s")" || all=1
    jv "$s" "no try began after the limit" "the last try within $drawer_wait s of the call's start on its whole-second clock: before $((drawer_wait + 1)).0 s" \
        "$shown" "$(held_by test -n "$last" -a "${last:-0}" -lt $(((drawer_wait + 1) * 1000)))" || all=1
    jv "$s" "seconds from the freeze to giving up" "$drawer_wait to $3" "$(secs "${ms:-0}")" "$(held_by between "${ms:-0}" "$drawer_wait" "$3")" || all=1
    jv "$s" "the check's log names the limit" yes "$(fact "$d" limit_said)" "$(held_by test "$(fact "$d" limit_said)" = yes)" || all=1
    jv "$s" "screens kept, each a PNG of the display ($display) with its UI dump" "1 or more, all of them" \
        "$(fact "$d" kept) kept, $(fact "$d" kept_good) of them so" \
        "$(held_by test "$(fact "$d" kept)" -ge 1 -a "$(fact "$d" kept_good)" = "$(fact "$d" kept)")" || all=1
    return "$all"
}

thawed_at() {
    local at
    at=$(sed -n 's/^at_ms=//p' "$1/thaw" 2>/dev/null)
    echo "${at:-0}"
}

# judge_freeze <dir> <scenario> <seconds>: the launcher was held from the freeze to its time,
# thawed then, and is the same process after it.
judge_freeze() {
    local d=$1 s=$2 at
    at=$(thawed_at "$d")
    verdict "$s" "the launcher is held once frozen" "held (T: stopped)" "$(sed -n 's/^held=//p' "$d/froze")" \
        "$(held_by held_ok "$(sed -n 's/^held=//p' "$d/froze")")"
    verdict "$s" "it is still held when its time is up" "held (T: stopped)" "$(sed -n 's/^before=//p' "$d/thaw" 2>/dev/null)" \
        "$(held_by held_ok "$(sed -n 's/^before=//p' "$d/thaw" 2>/dev/null)")"
    verdict "$s" "the drill thaws it after" "$3.0 s, give or take 2 s" "$(secs "$at") s" \
        "$(held_by test "$at" -ge $(($3 * 1000 - 2000)) -a "$at" -le $(($3 * 1000 + 2000)))"
    verdict "$s" "it runs again after the thaw" "running" "$(sed -n 's/^after=//p' "$d/thaw" 2>/dev/null)" \
        "$(held_by running_ok "$(sed -n 's/^after=//p' "$d/thaw" 2>/dev/null)")"
    verdict "$s" "it is the same process throughout" "$(sed -n 's/^pids=//p' "$d/froze")" "$(sed -n 's/^after_pids=//p' "$d/froze")" \
        "$(held_by test "$(sed -n 's/^pids=//p' "$d/froze")" = "$(sed -n 's/^after_pids=//p' "$d/froze")")"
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

# freeze_now <dir> <id> <seconds>: arms the emulator's timer, freezes the launcher and starts the
# drill's timer; $freeze_t0 is the freeze's time in ms. 1 when the emulator's timer is not armed:
# then nothing is frozen. Not to be called in a command substitution, which would keep neither
# what it sets nor its timer.
freeze_now() {
    local dir=$1 id=$2 s=$3 pids said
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
    frozen_ever=1
    said=$(freeze_launcher "${pids[@]}" 2>&1 | tr -d '\r' | paste -sd' ' -)
    freeze_t0=$(drill_now)
    schedule_thaw "$dir" "$id" "$freeze_t0" "$s"
    printf 'pids=%s\nheld=%s\nsaid=%s\n' "${pids[*]}" "$(held "${pids[@]}")" "$said" >"$dir/froze"
    dlog "$id: froze $launcher_pkg (${pids[*]}): $(sed -n 's/^held=//p' "$dir/froze")${said:+; $said}; the drill thaws it $s s later, the emulator $((s + 30)) s later"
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
    judge_freeze "$dir" probe 60
    verdict probe "asked for its list while frozen, the launcher does not show it" "no list" "$shown" \
        "$(held_by test "$shown" != "the list")"
    verdict probe "that UI dump ended before the thaw" "before 60.0 s" "$(secs "$d1") s" "$(held_by test "$d1" -lt 59000)"
    dlog "probe: what it was asked while frozen, 3 s after the thaw: ${after}"
    grep -q $'\tFAILED$' <(grep '^probe' "$drill_results") && ok=1
    ready probe-after || ok=1
    return "$ok"
}

# scenario <name> <seconds>: the launcher frozen for <seconds> from just before the check's call,
# and thawed by the drill's timer then, whatever the check is doing.
scenario() {
    local name=$1 s=$2 dir t0 t1 from
    dir=$drill_out/$name
    mkdir -p "$dir/ui"
    # The emulator's events of this freeze only, for its ANRs.
    badb logcat -b events -c >/dev/null 2>&1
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
    dlog "$name: the check's steps, timed from the freeze; the drill thawed the launcher at $(secs "$(thawed_at "$dir")") s:"
    sed 's/^/    /' "$dir/story.txt"
    dlog "$name: the call ended $(secs $((t1 - t0))) s after the freeze with status $(fact "$dir" rc); ANR events: $(grep -c am_anr "$dir/events.txt")"
    judge_freeze "$dir" "$name" "$s"
}

controls() {
    local found
    if judge_open "$baseline_dir" S40 40 "$drawer_wait" quiet; then found=accepted; else found=rejected; fi
    verdict control "the baseline, with no freeze, judged as S40" rejected "$found" "$(held_by test "$found" = rejected)"
    if judge_giveup "$drill_out/S40" S150 150 quiet; then found=accepted; else found=rejected; fi
    verdict control "S40, judged as S150" rejected "$found" "$(held_by test "$found" = rejected)"
    if judge_open "$drill_out/S150" S40 40 "$drawer_wait" quiet; then found=accepted; else found=rejected; fi
    verdict control "S150, judged as S40" rejected "$found" "$(held_by test "$found" = rejected)"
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

# On every way out: stops the check's call and the drill's timer, thaws what the drill froze and
# the launcher's current processes, and checks that none is still held. Sends nothing to the
# device unless the drill froze something.
cleanup() {
    local pids states
    ((cleaned)) && return 0
    cleaned=1
    stop_job "$check_job"
    stop_job "$thaw_job"
    check_job=
    thaw_job=
    ((frozen_ever)) || return 0
    adb_bound=10
    read -ra pids <<<"$frozen_pids $(launcher_pids)"
    continue_launcher "${pids[@]}" >/dev/null 2>&1
    read -ra pids <<<"$frozen_pids"
    states=$(held "${pids[@]}")
    if released_ok "$states"; then
        bdev "rm -f /data/local/tmp/zumros-drill-*" >/dev/null 2>&1
        dlog "cleanup: the launcher runs ($frozen_pids: $states); the emulator's timers are disarmed"
    else
        dlog "cleanup: the thaw is not confirmed ($frozen_pids: ${states:-no answer}); the emulator's own timer thaws it"
        echo "::error title=Launcher drill::The thaw is not confirmed; the emulator's own timer thaws the launcher"
    fi
}

on_signal() {
    dlog "stopped by SIG$1"
    trap - "$1"
    exit $((128 + $2))
}

# The signals first: a bash that sets its exit trap while it ignores SIGINT, as a background
# subshell does until it traps it, ignores SIGINT for good (drill-test.sh's case int).
install_traps() {
    trap 'on_signal INT 2' INT
    trap 'on_signal TERM 15' TERM
    trap 'on_signal HUP 1' HUP
    trap cleanup EXIT
}

finish() {
    local total failed
    total=$(wc -l <"$drill_results")
    failed=$(grep -c $'\tFAILED$' "$drill_results")
    dlog "$total checks, $failed failed"
    awk -F'\t' '$5 != "ok" { print "::error title=Launcher drill · " $1 "::" $2 ": expected " $3 ", found " $4 }' "$drill_results"
}

drill_main() {
    local pids states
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
    install_traps

    gate_runner || { finish; return 2; }
    gate_device || { finish; return 2; }
    gate_limit || { finish; return 1; }
    pick_method
    if [ "$method" = none ]; then
        dlog "no way to freeze the launcher: stopped, nothing frozen"
        finish
        return 3
    fi
    setup_device
    ready S0 || { finish; return 1; }
    baseline_dir=$ready_dir
    find_launcher || { finish; return 1; }
    if ! probe; then
        dlog "the probe did not show that the freeze holds the launcher and lets it go: stopped without forcing"
        finish
        return 3
    fi

    scenario S40 40 || { finish; return 1; }
    judge_open "$drill_out/S40" S40 40 "$drawer_wait"
    ready S40-after || { finish; return 1; }

    scenario S150 150 || { finish; return 1; }
    judge_giveup "$drill_out/S150" S150 150
    ready S150-after

    controls
    cleanup
    read -ra pids <<<"$frozen_pids"
    states=$(held "${pids[@]}")
    verdict end "no process is left held" "running" "$frozen_pids: $states" "$(held_by running_ok "$states")"
    finish
    ((drill_failures == 0))
}

# Sourced by drill-test.sh for its functions only.
[ "${BASH_SOURCE[0]}" = "$0" ] || return 0

drill_main "$@"
