# shellcheck shell=bash
# Shared helpers for support/scripts/checks/*.sh. Sourced, not run.
#
# Every check assumes the debug app is installed and the `playback` fixture is imported
# (support/scripts/seed-test-media.sh playback --skip-onboarding), drives playback through
# DebugPlaybackReceiver (support/scripts/s2-debug.sh) and asserts on DUMP_STATE's JSON. Honours
# ANDROID_SERIAL / ANDROID_ADB_SERVER_PORT like s2-debug.sh: on a WSL lane, eval
# "$(support/scripts/remote-emu.sh env)" first.
set -euo pipefail

CHECKS_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
APP_ID="com.simplecityapps.shuttle.dev"
CHECK_NAME="$(basename "$0" .sh)"
CHECK_START=$(date +%s)

# shellcheck source=support/scripts/checks/_timeout_fallback.sh
source "$(dirname "${BASH_SOURCE[0]}")/_timeout_fallback.sh"
# adb (and lsof) on PATH for headless worker shells (#723): every check, and s2-debug.sh below, call adb.
# shellcheck source=support/scripts/_adb-path.sh
source "$(dirname "${BASH_SOURCE[0]}")/../_adb-path.sh"

s2() {
    # PLAY_ALL intermittently reads an empty library on its first repository emission; a retry lands.
    if [ "${1:-}" = "PLAY_ALL" ]; then
        local attempt
        for attempt in 1 2 3 4 5 6 7 8; do
            "${CHECKS_ROOT}/support/scripts/s2-debug.sh" "$@" && return 0
            sleep 1
        done
        return 1
    fi
    "${CHECKS_ROOT}/support/scripts/s2-debug.sh" "$@"
}

# Every adb call below runs under this deadline (#416: a dropped tunnel left a bare `adb` call
# hanging on a dead TCP read for ~22 minutes instead of failing, since only adb_retry's *detected*
# errors -- not a hang -- triggered its reconnect). Prefers GNU coreutils `timeout`; macOS has none
# built in, but the box and any devbox with `brew install coreutils` provide `gtimeout`. Without
# either (a bare Mac -- exactly where #416 bites), _run_adb falls back to a bash watchdog below
# instead of running adb with no deadline at all.
ADB_CALL_TIMEOUT="${ADB_CALL_TIMEOUT:-20}"
_ADB_TIMEOUT_BIN=""
for _t in timeout gtimeout; do
    command -v "$_t" >/dev/null 2>&1 && { _ADB_TIMEOUT_BIN="$_t"; break; }
done
unset _t
if [ -z "$_ADB_TIMEOUT_BIN" ]; then
    echo "checks/_lib.sh: no 'timeout'/'gtimeout' on PATH -- using a bash watchdog fallback for adb_retry's ${ADB_CALL_TIMEOUT}s deadline" >&2
fi

# adb_retry <adb args...>: runs `adb "$@"` under ADB_CALL_TIMEOUT; on a timeout or a dropped-tunnel
# failure (device offline/not found), it reconnects the lane once via `remote-emu.sh reconnect` and
# retries the command once before giving up with a clear message. A no-op lane (local emulator, no
# `start` in this session) just fails the retry the same way the plain command would. Shared with
# s2-debug.sh, which sources this file for it. stdout is buffered to a temp file and only emitted
# for the attempt that is kept, so a command that writes partial output before failing (e.g. `adb
# exec-out screencap` dropping mid-transfer) never has a failed attempt's bytes mixed into the retry's.
_run_adb() {
    if [ -n "$_ADB_TIMEOUT_BIN" ]; then
        "$_ADB_TIMEOUT_BIN" "$ADB_CALL_TIMEOUT" adb "$@"
        return $?
    fi
    # No `timeout`/`gtimeout` on PATH: fall back to the shared bash watchdog (_timeout_fallback.sh)
    # so a dead TCP read still fails instead of hanging forever (#416), same as any
    # ADB_CALL_TIMEOUT=<n> override from a caller.
    run_with_timeout "$ADB_CALL_TIMEOUT" adb "$@"
}

adb_retry() {
    local errfile outfile status=0 retry=0
    errfile="$(mktemp)"
    outfile="$(mktemp)"
    _run_adb "$@" >"$outfile" 2>"$errfile" || status=$?
    if [ "$status" -eq 124 ]; then
        echo "adb-retry: adb call timed out after ${ADB_CALL_TIMEOUT}s (device offline or the tunnel dropped?), reconnecting the lane ..." >&2
        retry=1
    elif [ "$status" -ne 0 ] && grep -qiE 'device .*(offline|not found)|no devices/emulators found' "$errfile"; then
        echo "adb-retry: adb call failed, reconnecting the lane ..." >&2
        retry=1
    fi
    if [ "$retry" -eq 1 ]; then
        "${CHECKS_ROOT}/support/scripts/remote-emu.sh" reconnect >&2 || true
        status=0
        _run_adb "$@" >"$outfile" 2>"$errfile" || status=$?
        if [ "$status" -eq 124 ]; then
            echo "adb-retry: adb call timed out again after reconnect (${ADB_CALL_TIMEOUT}s) -- device offline" >&2
        elif [ "$status" -ne 0 ]; then
            echo "adb-retry: still failing after reconnect:" >&2
        fi
    fi
    if [ "$status" -ne 0 ]; then
        cat "$errfile" >&2
    fi
    cat "$outfile"
    rm -f "$errfile" "$outfile"
    return "$status"
}

# maestro_flow [maestro test args...] <flow.yaml>: runs `maestro --device <lane> test --test-output-dir
# $MAESTRO_OUT <args>` (#387). Maestro talks to the lane's direct `localhost:<port>` adb connection
# on the default adb server, which can drop mid-run without adb_retry noticing (checks mostly use
# the lane's own adb server). So: if that device isn't in the `device` state first, reconnect the
# lane via `remote-emu.sh reconnect`; and if the run fails with Maestro's "not connected" error,
# reconnect and run it once more. Any other failure returns Maestro's status untouched. Honours
# MAESTRO_DEVICE / MAESTRO_OUT / MAESTRO.
_maestro_device_state() {
    ( unset ANDROID_ADB_SERVER_PORT; _run_adb -s "$1" get-state 2>/dev/null ) || true
}

maestro_flow() {
    local device out maestro_bin log status=0
    device="${MAESTRO_DEVICE:-$("${CHECKS_ROOT}/support/scripts/remote-emu.sh" serial)}"
    out="${MAESTRO_OUT:-${CHECKS_ROOT}/tmp/maestro}"
    maestro_bin="${MAESTRO:-$(command -v maestro || echo "$HOME/.maestro/bin/maestro")}"
    mkdir -p "$out"
    if [ "$(_maestro_device_state "$device")" != "device" ]; then
        echo "maestro-flow: ${device} not connected, reconnecting the lane ..." >&2
        "${CHECKS_ROOT}/support/scripts/remote-emu.sh" reconnect >&2 || true
    fi
    log="$(mktemp)"
    MAESTRO_CLI_NO_ANALYTICS=1 MAESTRO_CLI_ANALYSIS_NOTIFICATION_DISABLED=true \
        "$maestro_bin" --device "$device" test --test-output-dir "$out" "$@" 2>&1 | tee "$log" || status="${PIPESTATUS[0]}"
    if [ "$status" -ne 0 ] && grep -qi 'was requested, but it is not connected' "$log"; then
        echo "maestro-flow: ${device} dropped mid-run, reconnecting the lane and retrying once ..." >&2
        "${CHECKS_ROOT}/support/scripts/remote-emu.sh" reconnect >&2 || true
        status=0
        MAESTRO_CLI_NO_ANALYTICS=1 MAESTRO_CLI_ANALYSIS_NOTIFICATION_DISABLED=true \
            "$maestro_bin" --device "$device" test --test-output-dir "$out" "$@" || status=$?
    fi
    rm -f "$log"
    return "$status"
}

# The field of the current DUMP_STATE, as JSON renders it (strings unquoted, null as None).
state() { s2 DUMP_STATE | python3 -c 'import json,sys; print(json.load(sys.stdin)[sys.argv[1]])' "$1"; }

fail() {
    echo "FAIL ${CHECK_NAME}: $*" >&2
    echo "  last state: $(s2 DUMP_STATE 2>/dev/null || echo unavailable)" >&2
    # Marks that this check failed via fail() (not a bare `set -e` death), so run-all.sh knows not
    # to print its own "FAIL <name> (exit N)" line on top of this one.
    [ -n "${FAIL_MARKER_DIR:-}" ] && : > "${FAIL_MARKER_DIR}/${CHECK_NAME}.failed"
    exit 1
}

# Fails the check if the app crashed or ANRed while it ran, so a standalone run (not just run-all.sh's
# closing no-crashes.sh) catches a process that died mid-check. Log timestamps are compared against
# the device's own clock, minus how long the check has run, so host/lane clock skew doesn't matter.
assert_app_survived() {
    local elapsed device_now cutoff hits
    elapsed=$(($(date +%s) - CHECK_START))
    device_now="$(adb_retry shell date +%s | tr -d '\r')"
    cutoff=$((device_now - elapsed - 2))
    hits="$(
        { adb_retry logcat -d -v epoch -b crash 2>/dev/null | grep -F "$APP_ID" || true
          adb_retry logcat -d -v epoch -b main -b system 2>/dev/null | grep -F "ANR in ${APP_ID}" || true
        } | awk -v c="$cutoff" '$1 + 0 >= c {print; exit}'
    )"
    [ -z "$hits" ] || fail "the app crashed or ANRed during this check: ${hits}"
}

pass() {
    assert_app_survived
    echo "PASS ${CHECK_NAME} in $(($(date +%s) - CHECK_START))s"
}

# wait_for <seconds> <python expression over the state dict `s`>: polls DUMP_STATE until it holds.
wait_for() {
    local timeout="$1" expr="$2" deadline=$(($(date +%s) + $1))
    while :; do
        s2 DUMP_STATE | python3 -c "import json,sys; s=json.load(sys.stdin); sys.exit(0 if (${expr}) else 1)" && return 0
        [ "$(date +%s)" -lt "$deadline" ] || fail "not within ${timeout}s: ${expr}"
        sleep 0.5
    done
}

# The app's own entry in dumpsys media_session, from its package= line to the next session header.
# Fails when dumpsys errors or the app has no session.
media_session_block() {
    local dump block
    dump="$(adb_retry shell dumpsys media_session | tr -d '\r')" || return 1
    block="$(awk -v pkg="package=${APP_ID}" '
        found && /\(userId=[0-9]+\)/ { exit }
        !found && index($0, pkg) { rest = substr($0, index($0, pkg) + length(pkg)); if (rest == "" || rest ~ /^[^A-Za-z0-9._]/) found = 1 }
        found { print }' <<<"$dump")"
    [ -n "$block" ] || return 1
    printf '%s\n' "$block"
}

# The session's PlaybackState as a name (PLAYING, PAUSED, ...): newer APIs print the name, older ones
# only the number.
session_state() {
    local block raw
    block="$(media_session_block)" || return 1
    raw="$(awk 'match($0, /PlaybackState \{state=[A-Za-z0-9_]+/) { print substr($0, RSTART + 21, RLENGTH - 21); exit }' <<<"$block")"
    case "$raw" in
        0) echo NONE ;;
        1) echo STOPPED ;;
        2) echo PAUSED ;;
        3) echo PLAYING ;;
        "") return 1 ;;
        *) echo "$raw" ;;
    esac
}

# wait_for_session <playing|not-playing> [seconds]: polls the app's media session until it reports
# PLAYING (or anything but). A missing session or a dumpsys error never counts as either.
wait_for_session() {
    local want="$1" timeout="${2:-8}" deadline state=""
    deadline=$(($(date +%s) + timeout))
    case "$want" in playing | not-playing) ;; *) fail "wait_for_session: expected playing|not-playing, got '${want}'" ;; esac
    while :; do
        if state="$(session_state)"; then
            [ "$want" = playing ] && [ "$state" = PLAYING ] && return 0
            [ "$want" = not-playing ] && [ "$state" != PLAYING ] && return 0
        else
            state=""
        fi
        [ "$(date +%s)" -lt "$deadline" ] || fail "media session for ${APP_ID} is ${state:-missing} after ${timeout}s, wanted ${want}"
        sleep 0.5
    done
}

launch_app() { adb shell am start -n "${APP_ID}/com.simplecityapps.shuttle.ui.MainActivity" >/dev/null 2>&1; }

# Playing the fixture from its first track, shuffle and repeat off.
start_playback() {
    launch_app
    s2 SHUFFLE --ez enabled false >/dev/null
    s2 REPEAT --es mode off >/dev/null
    s2 PLAY_ALL >/dev/null
    wait_for 10 "s['state'] == 'Playing' and s['title'] == 'Playback One' and s['queueSize'] == 5"
}

# Under --remote the library is the server's, so there is no fixture to assert on: plays the whole
# library from the start, then sets SEARCH_TITLE to the third queued title made of letters, digits
# and spaces (safe to put in a query) for a search check to look for.
start_playback_remote() {
    launch_app
    s2 SHUFFLE --ez enabled false >/dev/null
    s2 REPEAT --es mode off >/dev/null
    S2_DEBUG_TIMEOUT=40 s2 PLAY_ALL >/dev/null
    wait_for 40 "s['state'] == 'Playing' and s['queueSize'] > 3"
    SEARCH_TITLE="$(s2 DUMP_STATE | python3 -c '
import json, re, sys
titles = json.load(sys.stdin)["queueTitles"][2:]
print(next((t for t in titles if t and re.fullmatch(r"[A-Za-z0-9 ]{4,}", t) and t == t.strip()), ""))')"
    [ -n "$SEARCH_TITLE" ] || fail "no plain-text title among the first queued songs to search for"
    echo "  searching for '${SEARCH_TITLE}'"
}

# Position advances while playing: two samples a second apart.
assert_progressing() {
    local a b
    a="$(state positionMs)"; sleep 1; b="$(state positionMs)"
    [ "$b" -gt "$a" ] || fail "position not advancing (${a} -> ${b} ms)"
}

# For a check that grows the library beyond the `playback` fixture (extra seeded fixtures, a
# remote-provider import): wipes the lane's app data/media and reseeds just `playback`, so later
# checks' start_playback (which asserts queueSize == 5) still holds regardless of run order. Meant
# to run via `trap restore_playback_fixture EXIT` once the check has actually grown the library, so
# it also cleans up after a `fail`.
restore_playback_fixture() {
    "${CHECKS_ROOT}/support/scripts/remote-emu.sh" reset >/dev/null
    "${CHECKS_ROOT}/support/scripts/seed-test-media.sh" playback --skip-onboarding >/dev/null
}

# Resets the lane, seeds the `taglib` fixture (support/scripts/seed-test-media.sh) with the S2
# scanner (Shuttle) selected, and adds its folder under Settings > Sources' "Read these folders
# directly" through the real system SAF folder picker (support/maestro/nav/setup-taglib-provider.yaml),
# so a check can exercise m3u sync or tag edits against real SAF-backed songs. The library holds
# the taglib fixture's 5 songs (`seed-test-media.sh taglib` never scans its files into MediaStore,
# so the scanner reads them through the folder grant). Call `trap restore_playback_fixture EXIT` right after, so
# a later check's start_playback (queueSize == 5 on the `playback` fixture) still holds.
setup_taglib_provider() {
    local maestro_bin="${MAESTRO:-$(command -v maestro || echo "$HOME/.maestro/bin/maestro")}"
    # Before the reset/seed below spend a lane cycle: a missing Maestro is an install problem to
    # fix, never something to work around (#594).
    [ -x "$maestro_bin" ] || fail "maestro not found at '$maestro_bin' (tried \$MAESTRO, PATH and $HOME/.maestro/bin/maestro); install it: brew install mobile-dev-inc/tap/maestro (the homebrew-cask 'maestro' is an unrelated app)"
    "${CHECKS_ROOT}/support/scripts/remote-emu.sh" reset >/dev/null
    "${CHECKS_ROOT}/support/scripts/seed-test-media.sh" taglib --skip-onboarding --s2-scanner >/dev/null
    local out="${MAESTRO_OUT:-${CHECKS_ROOT}/tmp/maestro}"
    maestro_flow -e FOLDER_NAME=taglib-seed \
        "${CHECKS_ROOT}/support/maestro/nav/setup-taglib-provider.yaml" \
        || fail "adding the Shuttle/TagLib provider failed (output in ${out})"
    # The Maestro flow's own "Song import complete" wait already confirms the UI-visible import;
    # cross-check the library actually holds the fixture's songs (not a fixed sleep -- polls DUMP_STATE).
    wait_for 15 "not s['libraryImporting'] and s['librarySongCount'] >= 5"
    # #371: the Shuttle playlist import (taglib.m3u) sometimes finds zero songs to match against on
    # this very first pass and skips creating the playlist, even though the songs themselves import
    # correctly every time. A plain reimport always succeeds once the songs are already in place, so
    # retry it (bounded, polling DUMP_STATE -- not a fixed sleep) rather than block every m3u/playlist
    # check on that race.
    local imports_sent=0
    for _ in 1 2 3; do
        [ "$(state libraryPlaylistCount)" -ge 2 ] && return 0
        s2 IMPORT >/dev/null
        imports_sent=$((imports_sent + 1))
        wait_for 15 "not s['libraryImporting']"
    done
    [ "$(state libraryPlaylistCount)" -ge 2 ] || fail "the Shuttle/TagLib 'taglib' playlist never appeared after ${imports_sent} reimport attempt(s) -- see #371"
}

# The open queue sheet's song titles, top to bottom, comma-separated: history, the playing song
# and Up Next, all in one list. Each row is title, artist subtitle, duration, then a Reorder handle,
# so a title is identified structurally (the text three nodes before a Reorder), not by fixture
# name; this also matches the `taglib` fixture's titles and a tag edit's " (edited)" suffix.
# A row's handle dumped twice at the same bounds (seen once on API 37) is still one row.
queue_titles() {
    "${CHECKS_ROOT}/support/scripts/remote-emu.sh" dump-texts \
        | python3 -c '
import re, sys
# Each queue row reads title, artist, duration, then its Reorder handle (the playing row also has a
# "Now playing" desc between title and artist, which has no text= and is skipped here).
texts, titles, seen = [], [], set()
for line in sys.stdin:
    m = re.match(r"text=\"([^\"]*)\" bounds=(\S+)", line)
    if m:
        texts.append(m.group(0))
    elif line.startswith("desc=\"Reorder\"") and len(texts) >= 3 and line not in seen:
        seen.add(line)
        titles.append(re.match(r"text=\"([^\"]*)\"", texts[-3]).group(1))
print(",".join(titles))'
}

# Wakes a display that's gone dark during a shell-side gap between Maestro runs -- this AVD image
# blanks the screen well within `screen_off_timeout`, so a check with a multi-second wait_for/sleep
# gap before its next tap needs this first or the tap lands on nothing. A no-op if already on.
wake_screen() {
    adb_retry shell input keyevent KEYCODE_WAKEUP >/dev/null
}

# Whether PlaybackService is currently listed for the debug app in dumpsys.
service_running() {
    adb_retry shell dumpsys activity services "$APP_ID" 2>/dev/null | grep -q "PlaybackService"
}

# remove_app_task: removes the app's task, as swiping it away in Recents does (`am stack remove` on
# its task id). Paused, that's where Media3 stops PlaybackService (MediaSessionService.onTaskRemoved);
# otherwise it keeps a paused session alive for resumption.
remove_app_task() {
    local task
    task="$(adb_retry shell am stack list | sed -n "s/.*taskId=\([0-9]*\): ${APP_ID}\/.*/\1/p" | head -1)"
    [ -n "$task" ] || fail "no task found for ${APP_ID}"
    adb_retry shell am stack remove "$task" >/dev/null
}

# wait_for_service_stop <seconds>: polls dumpsys activity services until PlaybackService is gone.
wait_for_service_stop() {
    local timeout="$1" deadline=$(($(date +%s) + $1))
    while service_running; do
        [ "$(date +%s)" -lt "$deadline" ] || fail "PlaybackService still running after ${timeout}s"
        sleep 1
    done
}

# screenshot <name>: the screen as it is now, to ${SHOTS:-tmp/maestro}/<name>.png.
screenshot() {
    mkdir -p "${SHOTS:-${CHECKS_ROOT}/tmp/maestro}"
    adb_retry exec-out screencap -p >"${SHOTS:-${CHECKS_ROOT}/tmp/maestro}/$1.png"
}
