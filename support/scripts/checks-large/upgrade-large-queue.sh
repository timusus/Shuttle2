#!/usr/bin/env bash
# Does a very large saved queue survive an upgrade on a 256 MB heap? Saves one with the old APK, launches the old
# build against it (the baseline), installs the new APK over it, then plays and relaunches.
#
#   support/scripts/checks-large/upgrade-large-queue.sh <old.apk> <new.apk> <songs> [phase...]
#
# Run on a leased lane, with `eval "$(support/scripts/remote-emu.sh env)"`; the caller stops the lane. Both APKs are
# debug builds signed with one key. Phases, all by default and in this order: seed setup baseline upgrade use
# setup-shuffled baseline-shuffled upgrade-shuffled library. Naming them splits the run into shorter calls.
# add-full is not in the default run: it resets the lane, seeds its own library, installs only new.apk (6000 songs are
# enough) and checks Play next and Add to queue on a full queue.
# One row per step (settled and peak heap in MB) goes to build/upgrade-large-queue/results.txt, with each step's logcat
# beside it. Exits non-zero at the first step that fails, naming it.
set -euo pipefail

# shellcheck source=support/scripts/checks/_lib.sh
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/../checks/_lib.sh"

SCRIPTS="${CHECKS_ROOT}/support/scripts"
OUT_DIR="${CHECKS_ROOT}/build/upgrade-large-queue"
RESULTS="${OUT_DIR}/results.txt"
DEVICE_DIR="/data/local/tmp"
ACTIVITY="${APP_ID}/com.simplecityapps.shuttle.ui.MainActivity"
PREFS="shared_prefs/${APP_ID}_preferences.xml"
CAP=5000
SEEK_MS=30000
TOLERANCE_MS=3000
export S2_DEBUG_TIMEOUT=240
export ADB_CALL_TIMEOUT=300

[ $# -ge 3 ] || { echo "usage: upgrade-large-queue.sh <old.apk> <new.apk> <songs> [phase...]" >&2; exit 2; }
OLD_APK="$1"
NEW_APK="$2"
COUNT="$3"
shift 3
PHASES=("$@")
[ "${#PHASES[@]}" -gt 0 ] || PHASES=(seed setup baseline upgrade use setup-shuffled baseline-shuffled upgrade-shuffled library)
[ -f "$OLD_APK" ] && [ -f "$NEW_APK" ] || { echo "upgrade-large-queue: no such APK" >&2; exit 2; }
[[ "$COUNT" =~ ^[0-9]+$ ]] && [ "$COUNT" -gt "$CAP" ] || { echo "upgrade-large-queue: songs must be over ${CAP}" >&2; exit 2; }
[ -n "${ANDROID_SERIAL:-}" ] || { echo "upgrade-large-queue: ANDROID_SERIAL not set" >&2; exit 2; }
mkdir -p "$OUT_DIR"

# The heap limit, sampler and meminfo code of measure-large-queue.sh, which runs its whole measurement if sourced.
eval "$(awk '/^(ensure_heap_limit|push_sampler|meminfo)\(\)/,/^}/' "${SCRIPTS}/measure-large-queue.sh")"
# shellcheck disable=SC2016  # the replacement expands when the function runs
eval "$(declare -f ensure_heap_limit | sed 's/256m/${HEAP_LIMIT}/g')"

STEP=start
fail() {
    echo "FAIL ${CHECK_NAME} [${STEP}]: $*" >&2
    adb_retry shell true >/dev/null 2>&1 || echo "  the lane is not answering: not an app result" >&2
    printf '%-26s FAIL  %s\n' "$STEP" "$*" >>"$RESULTS"
    adb_retry logcat -d -v threadtime -b main,system,crash >"${OUT_DIR}/${STEP}.fail.logcat" 2>/dev/null || true
    problems | head -20 >&2 || true
    exit 1
}
trap 'adb -s "$ANDROID_SERIAL" shell "rm -f ${DEVICE_DIR}/s2-sampling; pm enable com.google.android.gms" >/dev/null 2>&1 || true' EXIT

app_pid() { adb_retry shell pidof "$APP_ID" | tr -d '\r' || true; }

# Crash, ANR and process death lines since the step began.
problems() {
    adb_retry logcat -d -v threadtime -b main,system,crash \
        | grep -E "OutOfMemoryError|FATAL|ANR in ${APP_ID}|Process: ${APP_ID}|Fatal signal .*shuttle|Process ${APP_ID} \(pid [0-9]+\) has died|lowmemorykiller.*${APP_ID}" || true
}

check_alive() {
    [ -z "$(problems)" ] || fail "crash, ANR, OutOfMemoryError or process death in logcat"
}

dump() { "${SCRIPTS}/s2-debug.sh" DUMP_STATE --ez no_queue "${NO_QUEUE:-true}"; }
field() { python3 -c 'import json,sys; v=json.loads(sys.argv[1])[sys.argv[2]]; print("" if v is None else v)' "$1" "$2"; }
send() { "${SCRIPTS}/s2-debug.sh" "$@" >/dev/null || fail "$1 got no ok reply"; }

# await <seconds> <name> <python expression over the state `s`>: leaves the matching state in STATE.
await() {
    local deadline=$(($(date +%s) + $1))
    while :; do
        check_alive
        STATE="$(dump || true)"
        [ -z "$STATE" ] || ! python3 -c "import json,sys; s=json.loads(sys.argv[1]); sys.exit(0 if ($3) else 1)" "$STATE" 2>/dev/null || return 0
        [ "$(date +%s)" -lt "$deadline" ] || fail "timed out: $2 (state: ${STATE:-no reply})"
        sleep 1
    done
}

begin() {
    STEP="$1"
    echo "-- ${STEP}" >&2
    adb_retry logcat -c
    adb_retry shell "rm -f ${DEVICE_DIR}/s2-samples; touch ${DEVICE_DIR}/s2-sampling; nohup sh ${DEVICE_DIR}/s2-sampler.sh >${DEVICE_DIR}/s2-samples </dev/null 2>/dev/null &"
}

# measure: sets HEAP (settled, after two GCs, "-" with no process) and PEAK, both in MB, and stops the sampler.
measure() {
    local pid heap="" samples
    pid="$(app_pid)"
    if [ -n "$pid" ]; then
        adb_retry shell kill -10 "$pid" || true
        sleep 3
        adb_retry shell kill -10 "$pid" || true
        sleep 2
        read -r heap _ <<<"$(meminfo)" || true
    fi
    adb_retry shell rm -f "${DEVICE_DIR}/s2-sampling"
    samples="$(adb_retry shell cat "${DEVICE_DIR}/s2-samples")"
    HEAP="$(awk -v h="$heap" 'BEGIN {if (h == "") print "-"; else printf "%.1f", h/1024}')"
    PEAK="$(awk -v h="${heap:-0}" '$2 > h {h=$2} END {if (h == 0) print "-"; else printf "%.1f", h/1024}' <<<"$samples")"
}

row() { # verdict note
    printf '%-26s %-5s settled=%-6s peak=%-6s %s\n' "$STEP" "$1" "$HEAP" "$PEAK" "$2" | tee -a "$RESULTS"
    adb_retry logcat -d -v threadtime -b main,system,crash >"${OUT_DIR}/${STEP}.logcat"
}

finish() { # note
    sleep "${SETTLE_SECONDS:-10}"
    check_alive
    [ -n "$(app_pid)" ] || fail "the app is not running"
    measure
    check_alive
    row PASS "$1"
}

heap_limit() {
    # shellcheck disable=SC2034  # read by ensure_heap_limit
    HEAP_LIMIT="$1"
    adb_retry shell am force-stop "$APP_ID"
    ensure_heap_limit
    # After that runtime restart the lane's Play services can leave Cast's module query unanswered, which blocks
    # Media3's shared executor and holds playback in Loading.
    adb_retry shell pm disable-user --user 0 com.google.android.gms >/dev/null
    adb_retry logcat -G 16M
    push_sampler
}

assert_max_memory() {
    local got
    got="$("${SCRIPTS}/s2-debug.sh" MEASURE_PREP | grep -o 'maxMemory=[0-9]*' || true)"
    [ "$got" = "maxMemory=$(($1 * 1048576))" ] || fail "the app's heap limit is not $1 MB: ${got:-no reply}"
}

launch() { adb_retry shell am start -n "$ACTIVITY" >/dev/null; }

install_apk() { adb_retry install -r -d "$1" >/dev/null || fail "install of $1 failed"; }

prefs() { adb_retry shell run-as "$APP_ID" cat "$PREFS"; }

# "<saved queue length> <shuffled length> <queue_position> <playback_position>"
saved_queue() {
    prefs | python3 -c '
import sys, xml.etree.ElementTree as ET
m = {e.get("name"): e.get("value", e.text) for e in ET.fromstring(sys.stdin.read())}
n = lambda k: len([x for x in (m.get(k) or "").split(",") if x])
print(n("queue_ids"), n("shuffle_queue_ids"), m.get("queue_position", -1), m.get("playback_position", -1))'
}

# setup_queue <suffix> <shuffle true|false>
setup_queue() {
    local suffix="$1" index=$((COUNT * 4 / 7)) saved deadline
    heap_limit 512m
    begin "a-setup${suffix}"
    launch
    await 180 "the app answering" "s['librarySongCount'] == ${COUNT}"
    assert_max_memory 512
    send REPEAT --es mode off
    send PLAY_ALL --ei index "$index"
    await 240 "playing the whole library" "s['state'] == 'Playing' and s['queueSize'] == ${COUNT}"
    # After PLAY_ALL, which turns shuffle off.
    send SHUFFLE --ez enabled "$2"
    await 60 "shuffle set" "s['shuffle'] == ('On' if '$2' == 'true' else 'Off')"
    send SEEK --el ms "$SEEK_MS"
    await 30 "the seek" "(s['positionMs'] or 0) >= ${SEEK_MS}"
    send PAUSE
    await 30 "the pause" "s['state'] == 'Paused'"
    deadline=$(($(date +%s) + 60))
    while :; do
        saved="$(saved_queue)"
        python3 -c 'import sys; q,s,p,ms=map(int,sys.argv[1].split()); sys.exit(0 if q==int(sys.argv[2]) and s==q and p>=0 and ms>=int(sys.argv[3]) else 1)' \
            "$saved" "$COUNT" "$SEEK_MS" && break
        [ "$(date +%s)" -lt "$deadline" ] || fail "timed out: the queue being saved (${saved})"
        sleep 2
    done
    await 30 "a state after saving" "s['title']"
    printf '%s' "$STATE" >"${OUT_DIR}/expected${suffix}.json"
    SETTLE_SECONDS=5 finish "saved(len shuffled position ms)=${saved} title='$(field "$STATE" title)' shuffle=$(field "$STATE" shuffle)"
    adb_retry shell am force-stop "$APP_ID"
}

# Launches the old build three times against the saved queue. A crash is a result here, not a failure.
baseline() {
    local suffix="$1" n deadline found outcome oom
    heap_limit 256m
    for n in 1 2 3; do
        adb_retry shell am force-stop "$APP_ID"
        begin "b-baseline${suffix}-${n}"
        launch
        deadline=$(($(date +%s) + 90))
        found=""
        while [ -z "$found" ] && [ "$(date +%s)" -lt "$deadline" ]; do
            sleep 5
            found="$(problems | head -1)"
        done
        adb_retry shell true >/dev/null || fail "the lane died"
        if [ -n "$found" ]; then
            sleep 5
            measure
            outcome="CRASH"
        else
            # Only a live process is asked: a broadcast would restart a dead one.
            [ -n "$(app_pid)" ] || fail "the process vanished with nothing in logcat"
            measure
            STATE="$(dump || true)"
            outcome="ALIVE"
            found="${STATE:-no reply to DUMP_STATE}"
        fi
        oom="$(grep -m1 OutOfMemoryError <<<"$(problems)" || true)"
        row "$outcome" "$(cut -c1-200 <<<"$oom") | $(cut -c1-200 <<<"$found")"
    done
    adb_retry shell am force-stop "$APP_ID"
    echo "saved queue after the baseline: $(saved_queue)" | tee -a "$RESULTS"
}

# same_place <expected state> <state>: same song, position within tolerance.
same_place() {
    python3 -c '
import json, sys
a, b = (json.loads(x) for x in sys.argv[1:3])
pos = lambda s: s["positionMs"] if s["positionMs"] else s["savedPositionMs"]
print("title=%r/%r ms=%s/%s queuePosition=%s size=%s" % (a["title"], b["title"], pos(a), pos(b), b["queuePosition"], b["queueSize"]))
sys.exit(0 if a["title"] == b["title"] and abs((pos(a) or 0) - (pos(b) or 0)) <= int(sys.argv[3]) else 1)' "$1" "$2" "$TOLERANCE_MS"
}

restored() { # expected state
    local report
    await 180 "a queue of ${CAP}" "s['queueSize'] == ${CAP} and s['title']"
    report="$(same_place "$1" "$STATE")" || fail "wrong song or position: ${report}"
    RESTORED="$report"
}

upgrade() {
    local suffix="$1"
    heap_limit 256m
    begin "c-upgrade${suffix}"
    install_apk "$NEW_APK"
    launch
    assert_max_memory 256
    restored "$(cat "${OUT_DIR}/expected${suffix}.json")"
    finish "expected/got ${RESTORED}"
}

change_song() { # name, action...
    local name="$1" before
    shift
    await 30 "a current song" "s['title']"
    before="$(field "$STATE" title)"
    send "$@"
    BEFORE="$before" await 30 "$name" "s['title'] and s['title'] != __import__('os').environ['BEFORE'] and s['state'] == 'Playing'"
}

relaunch() {
    local expected
    send PAUSE
    await 30 "the pause" "s['state'] == 'Paused'"
    sleep 5
    await 30 "a paused state" "s['title']"
    expected="$STATE"
    adb_retry shell am force-stop "$APP_ID"
    launch
    assert_max_memory 256
    restored "$expected"
}

use_queue() {
    local n
    heap_limit 256m
    # The seeded library skips onboarding, so a welcome left pending would cover the Home screen.
    adb_retry shell "run-as ${APP_ID} sed -i '/name=\"welcome_pending\"/s/true/false/' ${PREFS}"
    launch
    assert_max_memory 256
    await 180 "the restored queue" "s['queueSize'] == ${CAP}"

    begin d-natural-changes
    send PLAY
    await 30 "playing" "s['state'] == 'Playing' and (s['durationMs'] or 0) > 0"
    for n in 1 2 3 4 5; do
        await 30 "a duration" "(s['durationMs'] or 0) > 5000"
        change_song "natural change ${n}" SEEK --el ms "$(($(field "$STATE" durationMs) - 3000))"
    done
    finish "5 songs ran into the next, position $(field "$STATE" queuePosition) size $(field "$STATE" queueSize)"

    begin d-skips
    for n in 1 2 3 4 5; do change_song "skip ${n}" NEXT; done
    finish "5 skips"

    begin d-play-all-near-end
    send PLAY_ALL --ei index $((COUNT - 10))
    await 240 "playing from near the end" "s['state'] == 'Playing' and s['queueSize'] == ${CAP} and s['queuePosition'] >= ${CAP} - 20"
    finish "'$(field "$STATE" title)' at ${CAP}-window position $(field "$STATE" queuePosition)"

    begin d-shuffle-all
    # The button, as PLAY_ALL turns shuffle off. Paused first: uiautomator can't dump a playing screen.
    send PAUSE
    await 30 "the pause" "s['state'] == 'Paused'"
    launch
    "${SCRIPTS}/remote-emu.sh" tap-text Home >/dev/null || fail "no Home tab"
    sleep 5
    "${SCRIPTS}/remote-emu.sh" tap-text "Shuffle all" --desc >/dev/null || fail "no Shuffle all button"
    await 240 "shuffled playback" "s['state'] == 'Playing' and s['queueSize'] == ${CAP} and s['shuffle'] == 'On'"
    change_song "skip while shuffled" NEXT
    finish "Home's Shuffle all, size ${CAP}"

    begin d-background-foreground
    adb_retry shell input keyevent KEYCODE_HOME
    sleep 20
    await 30 "playing in the background" "s['state'] == 'Playing' and s['queueSize'] == ${CAP}"
    launch
    await 30 "playing in the foreground" "s['state'] == 'Playing' and s['queueSize'] == ${CAP}"
    finish "playing throughout"

    for n in 1 2 3; do
        begin "d-relaunch-${n}"
        relaunch
        finish "before/after ${RESTORED}"
    done
}

# Launches with the saved queue removed, so the heap holds only what the library costs.
library_alone() {
    heap_limit 256m
    prefs | python3 -c '
import sys, xml.etree.ElementTree as ET
m = ET.fromstring(sys.stdin.read())
for e in list(m):
    if e.get("name") in ("queue_ids", "shuffle_queue_ids", "queue_marks", "shuffle_queue_marks", "queue_position", "playback_position", "now_playing"):
        m.remove(e)
sys.stdout.write(ET.tostring(m, encoding="unicode"))' >"${OUT_DIR}/empty-queue-prefs.xml"
    adb_retry push "${OUT_DIR}/empty-queue-prefs.xml" "${DEVICE_DIR}/s2-prefs.xml" >/dev/null
    adb_retry shell "chmod 644 ${DEVICE_DIR}/s2-prefs.xml && cat ${DEVICE_DIR}/s2-prefs.xml | run-as ${APP_ID} sh -c 'cat > ${PREFS}' && rm ${DEVICE_DIR}/s2-prefs.xml"
    begin f-library-alone
    launch
    assert_max_memory 256
    sleep 60
    await 60 "an empty queue with the whole library" "s['queueSize'] == 0 and s['librarySongCount'] == ${COUNT}"
    finish "empty queue, ${COUNT} songs, 60 s"
}

seed() {
    local frames="${CHECKS_ROOT}/build/test-media/large-library/frames.mp3"
    : >"$RESULTS"
    "${SCRIPTS}/remote-emu.sh" reset >/dev/null
    STEP=seed
    install_apk "${1:-$OLD_APK}"
    heap_limit 512m
    # Longer than the seeder's 12 s, so there is a 30 s position to seek to.
    mkdir -p "$(dirname "$frames")"
    ffmpeg -nostdin -loglevel error -y -f lavfi -i "anullsrc=r=16000:cl=mono" -t 60 \
        -c:a libmp3lame -b:a 8k -write_xing 0 -id3v2_version 0 "$frames"
    "${SCRIPTS}/seed-large-library.sh" "$COUNT" || fail "seeding failed"
    echo "seeded ${COUNT} songs" | tee -a "$RESULTS"
}

# Python over a full dump `s`: the current song's id, and the ids queued after it.
CURRENT_ID="s['queueSongIds'][s['queuePosition'] - s['queueWindowStart']]"
NEXT_IDS="s['queueSongIds'][s['queuePosition'] - s['queueWindowStart'] + 1:]"

value() { python3 -c "import json,sys; s=json.loads(sys.argv[1]); print($2)" "$1"; }

saved_ids() { prefs | grep -E 'name="(shuffle_)?queue_ids"' | cksum; }

# enqueue <action> <count> <library index>: sets REPLY to "added K of N: <ids>".
enqueue() {
    REPLY="$("${SCRIPTS}/s2-debug.sh" "$1" --ei count "$2" --ei from "$3")" || fail "$1 failed: ${REPLY}"
    REPLY="${REPLY#* ok: }"
}

# playing_on <state before>: playback carries on from there, never having left Playing.
playing_on() {
    local same="s['state'] == 'Playing' and s['playingEntries'] == $(field "$1" playingEntries) and ${CURRENT_ID} == $(value "$1" "$CURRENT_ID")"
    await 30 "the same song playing" "$same"
    await 30 "the position advancing" "${same} and s['positionMs'] > $(field "$STATE" positionMs) + 1000"
}

# start_case <queue position>: moves the playing song there, near its start so it can't end during the case.
start_case() {
    local at
    await 30 "the queue" "s['state'] == 'Playing' and s['queueSize'] == ${CAP}"
    at="$(field "$STATE" queuePosition)"
    [ "$at" = "$1" ] || send REORDER_QUEUE --ei from "$at" --ei to "$1"
    send SEEK --el ms 1000
    await 30 "the song at ${1}" "s['state'] == 'Playing' and s['queuePosition'] == $1 and 1000 <= s['positionMs'] < 20000"
}

add_full() {
    local NO_QUEUE=false shuffle at count from=$CAP before ids saved
    seed "$NEW_APK"
    heap_limit 256m
    launch
    assert_max_memory 256
    await 180 "the app answering" "s['librarySongCount'] == ${COUNT}"
    send REPEAT --es mode off
    # Queues library songs 0 to CAP-1, so those from CAP on are new to it.
    send PLAY_ALL --ei index 0
    await 240 "a full queue playing" "s['state'] == 'Playing' and s['queueSize'] == ${CAP}"

    for shuffle in false true; do
        send SHUFFLE --ez enabled "$shuffle"
        await 60 "shuffle set" "s['shuffle'] == ('On' if '${shuffle}' == 'true' else 'Off')"
        for at in 0 $((CAP / 2)) $((CAP - 1)); do
            begin "g-next-shuffle-${shuffle}-at-${at}"
            for count in 1 3; do
                start_case "$at"
                before="$STATE"
                enqueue PLAY_NEXT "$count" "$from"
                from=$((from + count))
                [ "${REPLY%%:*}" = "added ${count} of ${count}" ] || fail "play next ${count}: ${REPLY}"
                ids="${REPLY#*: }"
                await 30 "size ${CAP} with ${ids} next" "s['queueSize'] == ${CAP} and ${NEXT_IDS}[:${count}] == [${ids}]"
                playing_on "$before"
                send NEXT
                await 30 "the skip to ${ids%%,*}" "s['state'] == 'Playing' and ${CURRENT_ID} == ${ids%%,*} and s['positionMs'] > 0 and s['queueSize'] == ${CAP}"
            done
            finish "play next 1 then 3: size ${CAP}, song kept, added next, skip plays them"
        done
    done

    begin g-add-to-full
    start_case $((CAP / 2))
    sleep 5
    saved="$(saved_ids)"
    await 30 "a state before adding" "s['state'] == 'Playing'"
    before="$STATE"
    enqueue ADD_TO_QUEUE 3 "$from"
    [ "${REPLY%%:*}" = "added 0 of 3" ] || fail "add to a full queue: ${REPLY}"
    playing_on "$before"
    await 30 "an unchanged queue" "s['queueSize'] == ${CAP} and s['queuePosition'] == $(field "$before" queuePosition) and ${NEXT_IDS}[:20] == $(value "$before" "${NEXT_IDS}[:20]")"
    sleep 5
    [ "$(saved_ids)" = "$saved" ] || fail "the saved queue changed"
    finish "nothing changed"
}

for phase in "${PHASES[@]}"; do
    case "$phase" in
        add-full) add_full ;;
        seed) seed ;;
        setup) setup_queue "" false ;;
        baseline) baseline "" ;;
        upgrade) upgrade "" ;;
        use) use_queue ;;
        setup-shuffled)
            STEP="a-setup-shuffled"
            adb_retry shell am force-stop "$APP_ID"
            install_apk "$OLD_APK"
            setup_queue -shuffled true
            ;;
        baseline-shuffled) baseline -shuffled ;;
        upgrade-shuffled) upgrade -shuffled ;;
        library) library_alone ;;
        *) echo "upgrade-large-queue: unknown phase ${phase}" >&2; exit 2 ;;
    esac
done
pass
