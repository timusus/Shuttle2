#!/usr/bin/env bash
# Memory of the debug app with a large queue, on the current lane.
#
#   support/scripts/measure-large-queue.sh [--controller] [--heap-dump] [--steps a,b] [size...]   (default 1 10000 20000)
#
# --steps picks and repeats rows, in order, e.g. launch,play,restore,restore (restore measures whatever queue was left).
# Each row's samples (pid, heap kB, PSS kB, sample start, end) and the app's GC log lines are kept beside results.txt.
#
# Run after `remote-emu.sh reset` + `install`, with `eval "$(support/scripts/remote-emu.sh env)"`. Each size seeds a
# library that big (ascending sizes only add files), then plays it all, pauses, shuffles, replays and restores after a
# force-stop. --controller keeps the test controller app connected, as a stand-in for Android Auto. --heap-dump dumps the
# heap after the replay and lists classes by shallow size. Sets the heap limit to 256m on this lane (the shared AVD is
# read-only, so it lasts until the lane stops). Rows accumulate in build/measure-large-queue/results.txt.
#
# heap = Dalvik Heap Alloc after a forced GC; peak = highest of samples about every half second through the step,
# garbage included, so a shorter spike can be missed; PSS is TOTAL PSS.
set -euo pipefail

# shellcheck source=support/scripts/checks/_lib.sh
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/checks/_lib.sh"
# shellcheck source=support/scripts/checks/_controller.sh
source "${CHECKS_ROOT}/support/scripts/checks/_controller.sh"

SCRIPTS="${CHECKS_ROOT}/support/scripts"
OUT_DIR="${CHECKS_ROOT}/build/measure-large-queue"
RESULTS="${OUT_DIR}/results.txt"
DEVICE_DIR="/data/local/tmp"
SETTLE_SECONDS=20
export S2_DEBUG_TIMEOUT=120
# Reading the whole log or writing a heap dump takes longer than a normal adb call.
export ADB_CALL_TIMEOUT=300

CONTROLLER=0
HEAP_DUMP=0
STEPS=launch,play,pause,shuffle,replay,restore
SIZES=()
usage() {
    echo "usage: measure-large-queue.sh [--controller] [--heap-dump] [--steps a,b] [size...]" >&2
    exit 2
}
while [ $# -gt 0 ]; do
    case "$1" in
        --controller) CONTROLLER=1 ;;
        --heap-dump) HEAP_DUMP=1 ;;
        --steps) STEPS="${2:-}"; shift || usage ;;
        *[!0-9]*) usage ;;
        *) SIZES+=("$1") ;;
    esac
    shift
done
[ "${#SIZES[@]}" -gt 0 ] || SIZES=(1 10000 20000)
IFS=, read -r -a STEP_LIST <<<"$STEPS"
for s in "${STEP_LIST[@]}"; do
    case "$s" in launch | play | pause | shuffle | replay | restore) ;; *) usage ;; esac
done
[ -n "${ANDROID_SERIAL:-}" ] || fail "ANDROID_SERIAL not set"
mkdir -p "$OUT_DIR"

ensure_heap_limit() {
    if [ "$(adb_retry shell id -u | tr -d '\r')" != 0 ]; then
        adb_retry root >/dev/null
        sleep 5
        # Restarting adbd as root drops a remote lane's tunnel.
        "${SCRIPTS}/remote-emu.sh" reconnect >/dev/null 2>&1 || true
        adb_retry wait-for-device
    fi
    local limit
    limit="$(adb_retry shell getprop dalvik.vm.heapgrowthlimit | tr -d '\r')"
    echo "heapgrowthlimit on this lane: ${limit}"
    [ "$limit" != "256m" ] || return 0
    echo "setting 256m and restarting the runtime ..."
    adb_retry shell "setprop dalvik.vm.heapgrowthlimit 256m && stop && setprop sys.boot_completed 0 && start"
    local deadline=$(($(date +%s) + 240))
    until [ "$(adb_retry shell getprop sys.boot_completed | tr -d '\r')" = "1" ] && adb_retry shell pm path android >/dev/null 2>&1; do
        [ "$(date +%s)" -lt "$deadline" ] || fail "runtime did not come back"
        sleep 3
    done
    sleep 15
    adb_retry shell wm dismiss-keyguard >/dev/null
}

push_sampler() {
    local tmp
    tmp="$(mktemp)"
    cat >"$tmp" <<EOF
while [ -f ${DEVICE_DIR}/s2-sampling ]; do
    pid=\$(pidof ${APP_ID})
    start=\$(date +%H:%M:%S.%N)
    [ -n "\$pid" ] && line=\$(dumpsys meminfo \$pid | awk -v p="\$pid" '/Dalvik Heap/ && !h {h=\$(NF-1)} /TOTAL PSS:/ {t=\$3} END {if (h) print p, h, t}') && [ -n "\$line" ] && echo "\$line \$start \$(date +%H:%M:%S.%N)"
    sleep 0.2
done
EOF
    adb_retry push "$tmp" "${DEVICE_DIR}/s2-sampler.sh" >/dev/null
    rm -f "$tmp"
}

app_pid() { adb_retry shell pidof "$APP_ID" | tr -d '\r'; }

# A busy app can miss dumpsys's fixed 5 s reply window, so ask again.
meminfo() {
    local out attempt
    for attempt in 1 2 3 4 5; do
        out="$(adb_retry shell dumpsys meminfo "$(app_pid)" \
            | awk '/Dalvik Heap/ && !h {h=$(NF-1)} /TOTAL PSS:/ {t=$3} END {if (h && t) print h, t}')"
        [ -z "$out" ] || break
        echo "meminfo attempt ${attempt} timed out" >&2
    done
    echo "$out"
}

s2_field() {
    s2 DUMP_STATE --ez no_queue true | python3 -c 'import json,sys; print(json.load(sys.stdin)[sys.argv[1]])' "$1"
}

wait_field() {
    local field="$1" want="$2" deadline=$(($(date +%s) + 180))
    until [ "$(s2_field "$field")" = "$want" ]; do
        check_alive
        [ "$(date +%s)" -lt "$deadline" ] || fail "${field} never became ${want}"
        sleep 2
    done
}

check_alive() {
    local found
    found="$(adb_retry logcat -d -b main,system,crash \
        | grep -E "OutOfMemoryError|ANR in ${APP_ID}|Process: ${APP_ID}|Fatal signal .*shuttle" | head -5 || true)"
    [ -z "$found" ] || { echo "$found" >&2; fail "crash, ANR or OutOfMemoryError in logcat (size ${size}, step ${step:-?})"; }
}

launch() {
    adb_retry shell am start -W -n "${APP_ID}/com.simplecityapps.shuttle.ui.MainActivity" >/dev/null
    local max_memory
    max_memory="$(s2 MEASURE_PREP | grep -o 'maxMemory=[0-9]*')"
    echo "$max_memory" | tee "${OUT_DIR}/maxMemory.txt"
    [ "$max_memory" = maxMemory=268435456 ] || fail "the app's heap limit is not 256m: ${max_memory}"
}

attach_controller() {
    [ "$CONTROLLER" = 1 ] || return 0
    # A cached process is frozen, and a frozen controller takes no updates.
    adb_retry shell am unfreeze --sticky "$CONTROLLER_ID" >/dev/null 2>&1 || true
    expect_in "$(ctl hold)" result=ok
    adb_retry shell am unfreeze --sticky "$CONTROLLER_ID" >/dev/null
    controller_pid="$(adb_retry shell pidof "$CONTROLLER_ID" | tr -d '\r')"
    adb_retry shell am start -n "${APP_ID}/com.simplecityapps.shuttle.ui.MainActivity" >/dev/null
}

# begin <step>, do the step, then finish_step: one row.
begin() {
    step="$1"
    echo "-- size ${size}: ${step}" >&2
    adb_retry logcat -c
    adb_retry shell "touch ${DEVICE_DIR}/s2-sampling; nohup sh ${DEVICE_DIR}/s2-sampler.sh >${DEVICE_DIR}/s2-samples </dev/null 2>/dev/null &"
}

finish_step() {
    local pid heap pss peak peak_pss samples
    sleep "$SETTLE_SECONDS"
    check_alive
    pid="$(app_pid)"
    [ -n "$pid" ] || fail "the app is not running after ${step}"
    [ -z "$expected_pid" ] || [ "$pid" = "$expected_pid" ] || fail "the process restarted during ${step}"
    expected_pid="$pid"
    adb_retry shell kill -10 "$pid"
    sleep 3
    adb_retry shell kill -10 "$pid"
    sleep 2
    read -r heap pss <<<"$(meminfo)"
    [ -n "$heap" ] && [ -n "$pss" ] || fail "no meminfo reading after ${step}"
    adb_retry shell rm "${DEVICE_DIR}/s2-sampling"
    samples="$(adb_retry shell cat "${DEVICE_DIR}/s2-samples")"
    [ -n "$samples" ] || fail "the sampler recorded nothing during ${step}"
    [ "$CONTROLLER" = 0 ] || [ -z "$controller_pid" ] \
        || [ "$(adb_retry shell pidof "$CONTROLLER_ID" | tr -d '\r')" = "$controller_pid" ] \
        || fail "the held controller died during ${step}"
    read -r peak peak_pss <<<"$(awk -v h="$heap" -v p="$pss" '$2 > h {h=$2} $3 > p {p=$3} END {print h, p}' <<<"$samples")"
    awk -v n="$size" -v s="$step" -v c="$CONTROLLER" -v h="$heap" -v pk="$peak" -v p="$pss" -v pp="$peak_pss" \
        -v k="$(wc -l <<<"$samples")" \
        'BEGIN {printf "%-6s %-8s %-10s %8.1f %8.1f %8.1f %8.1f %7d\n", n, s, c ? "yes" : "no", h/1024, pk/1024, p/1024, pp/1024, k}' \
        | tee -a "$RESULTS"
    row=$((row + 1))
    local keep="${OUT_DIR}/${size}-${row}-${step}"
    echo "$samples" >"${keep}.samples"
    adb_retry logcat -d -v threadtime --pid="$pid" \
        | grep -E " GC freed|Clamp target GC heap|Alloc .*GC|Waiting for a blocking GC" >"${keep}.gc" || true
    "${SCRIPTS}/remote-emu.sh" status | grep "box load" | tee "${keep}.load" >&2 || true
}

heap_dump() {
    local dump="${OUT_DIR}/heap-${size}.hprof"
    adb_retry shell am dumpheap "$(app_pid)" "${DEVICE_DIR}/s2.hprof" >/dev/null
    adb_retry pull "${DEVICE_DIR}/s2.hprof" "$dump" >/dev/null
    adb_retry shell rm "${DEVICE_DIR}/s2.hprof"
    python3 "${SCRIPTS}/hprof-histogram.py" "$dump" | tee "${OUT_DIR}/histogram-${size}.txt"
    rm -f "$dump"
}

ensure_heap_limit
adb_retry logcat -G 16M
push_sampler
[ "$CONTROLLER" = 0 ] || install_controller
[ -f "$RESULTS" ] || printf '%-6s %-8s %-10s %8s %8s %8s %8s %7s\n' songs step controller heapMB peakMB pssMB peakPSS samples >"$RESULTS"
controller_pid=""
cleanup() {
    adb -s "$ANDROID_SERIAL" shell rm -f "${DEVICE_DIR}/s2-sampling" >/dev/null 2>&1 || true
    [ "$CONTROLLER" = 0 ] || adb -s "$ANDROID_SERIAL" shell am force-stop "$CONTROLLER_ID" >/dev/null 2>&1 || true
}
trap cleanup EXIT

for size in "${SIZES[@]}"; do
    adb_retry shell am force-stop "$APP_ID"
    "${SCRIPTS}/seed-large-library.sh" "$size"

    # Leave a one-album queue behind, so every size starts from the same small restored queue.
    adb_retry shell am force-stop "$APP_ID"
    adb_retry logcat -c
    step=prepare
    launch
    album="$(python3 -c 'import sys; sys.path.insert(0, sys.argv[1]); t = __import__("large-library"); print(dict(next(t.tracks(0, 1))[1])[b"TALB"])' "$SCRIPTS")"
    s2 SHUFFLE --ez enabled false >/dev/null
    s2 PLAY_ALL --es album "'${album}'" >/dev/null
    # Keeps a one-song queue playing through the settle.
    s2 REPEAT --es mode all >/dev/null
    s2 PAUSE >/dev/null
    sleep 5
    adb_retry shell am force-stop "$APP_ID"

    expected_pid=""
    controller_pid=""
    row=0
    for next in "${STEP_LIST[@]}"; do
        if [ "$next" = restore ]; then
            s2 PAUSE >/dev/null
            sleep 5
            adb_retry shell am force-stop "$APP_ID"
            expected_pid=""
            controller_pid=""
        fi
        begin "$next"
        case "$next" in
            launch)
                launch
                attach_controller
                ;;
            # Not through s2, whose retries would hide a failed load.
            play | replay)
                "${SCRIPTS}/s2-debug.sh" PLAY_ALL
                wait_field queueSize "$size"
                wait_field state Playing
                ;;
            pause)
                s2 PAUSE >/dev/null
                wait_field state Paused
                ;;
            shuffle) s2 SHUFFLE --ez enabled true >/dev/null ;;
            restore)
                launch
                attach_controller
                wait_field queueSize "$size"
                ;;
        esac
        finish_step
        # Checked here because the next step clears the log.
        [ "$HEAP_DUMP" = 0 ] || [ "$next" != replay ] || { heap_dump; check_alive; }
    done
done

cat "$RESULTS"
pass
