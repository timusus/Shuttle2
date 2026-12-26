#!/usr/bin/env bash
# Puts a large, uniquely tagged library in the debug app on the current lane.
#
#   support/scripts/seed-large-library.sh [count]     (default 20000)
#
# Run after `remote-emu.sh reset` + `install`, with `eval "$(support/scripts/remote-emu.sh env)"`. Up to 200 songs are
# real files, pushed, scanned and imported by the app; the rest are rows written into its database, each playing one of
# those files (large-library.py). Returns once DUMP_STATE's librarySongCount equals count; other audio on the device
# makes that fail. A later full import would drop the added rows.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"
CACHE_DIR="${REPO_ROOT}/build/test-media/large-library"
APP_ID="com.simplecityapps.shuttle.dev"
REMOTE_DIR="/storage/emulated/0/Music/s2-seed/large/0"
REMOTE_TAR="/data/local/tmp/s2-large.tar"
REMOTE_DB="/data/local/tmp/s2-song.db"
# shellcheck source=support/scripts/_adb-path.sh
source "${SCRIPT_DIR}/_adb-path.sh"

COUNT="${1:-20000}"
[[ "$COUNT" =~ ^[1-9][0-9]*$ ]] || { echo "usage: seed-large-library.sh [count]" >&2; exit 2; }
[ -n "${ANDROID_SERIAL:-}" ] || { echo "seed-large-library: ANDROID_SERIAL not set" >&2; exit 1; }
FILES=$((COUNT < 200 ? COUNT : 200))
radb() { adb -s "$ANDROID_SERIAL" "$@"; }
# shellcheck source=support/scripts/_skip-onboarding.sh
source "${SCRIPT_DIR}/_skip-onboarding.sh"

export S2_DEBUG_TIMEOUT=120
export ADB_CALL_TIMEOUT=300

state() {
    "${SCRIPT_DIR}/s2-debug.sh" DUMP_STATE --ez no_queue true 2>/dev/null \
        | python3 -c 'import json,sys; s=json.load(sys.stdin); print(s["librarySongCount"], s["libraryImporting"])' 2>/dev/null \
        || echo "? ?"
}

fail() {
    echo "seed-large-library: $*" >&2
    exit 1
}

check_app() {
    ! radb logcat -d -b main,system,crash | grep -E "Process: ${APP_ID}|ANR in ${APP_ID}" | head -5 | grep . \
        || fail "the app failed"
}

import_files() {
    local tar="${CACHE_DIR}/tracks-${FILES}.tar" frames="${CACHE_DIR}/frames.mp3" scanned started
    mkdir -p "$CACHE_DIR"
    [ -f "$frames" ] || ffmpeg -nostdin -loglevel error -f lavfi -i "anullsrc=r=16000:cl=mono" -t 12 \
        -c:a libmp3lame -b:a 8k -write_xing 0 -id3v2_version 0 "$frames"
    python3 "${SCRIPT_DIR}/large-library.py" tar "$frames" "$FILES" "$tar"
    radb push "$tar" "$REMOTE_TAR" >/dev/null
    radb shell "rm -rf ${REMOTE_DIR} && mkdir -p ${REMOTE_DIR} && tar -xf ${REMOTE_TAR} -C ${REMOTE_DIR}; rm ${REMOTE_TAR}; sync"
    # A directory scan_file walks it and reads every file's tags.
    radb shell content call --uri content://media/ --method scan_file --arg "$REMOTE_DIR" >/dev/null
    scanned="$(radb shell "content query --uri content://media/external/audio/media --projection _id --where \"title IS NOT NULL AND _data LIKE '%s2-seed/large/%'\" | grep -c '^Row'" | tr -d '\r' || true)"
    [ "$scanned" = "$FILES" ] || fail "MediaStore lists ${scanned} of ${FILES} files"

    radb shell "run-as ${APP_ID} grep -q media_providers shared_prefs/${APP_ID}_preferences.xml" 2>/dev/null || skip_onboarding 1

    read -r songs importing <<<"$(state)"
    started=$(date +%s)
    radb logcat -c
    [ "$importing" != "False" ] || "${SCRIPT_DIR}/s2-debug.sh" IMPORT >/dev/null
    until [ "$songs" = "$FILES" ] && [ "$importing" = "False" ]; do
        sleep 5
        read -r songs importing <<<"$(state)"
        check_app
        [ $(($(date +%s) - started)) -lt 300 ] || fail "library has ${songs} of ${FILES} files after 5 minutes"
    done
}

add_rows() {
    local work db
    echo "seed-large-library: adding rows to reach ${COUNT} songs ..."
    work="$(mktemp -d)"
    db="${work}/song.db"
    radb shell am force-stop "$APP_ID"
    for suffix in "" -wal -shm; do
        radb exec-out run-as "$APP_ID" cat "databases/song.db${suffix}" >"${db}${suffix}"
    done
    python3 "${SCRIPT_DIR}/large-library.py" rows "$db" "$COUNT"
    # Closing the database folded its log back in, so it goes back alone, into the existing file to keep owner and mode.
    radb shell run-as "$APP_ID" rm -f databases/song.db-wal databases/song.db-shm
    radb push "$db" "$REMOTE_DB" >/dev/null
    radb shell "chmod 644 ${REMOTE_DB} && cat ${REMOTE_DB} | run-as ${APP_ID} sh -c 'cat > databases/song.db' && rm ${REMOTE_DB}"
    rm -rf "$work"
    radb logcat -c
    radb shell am start -W -n "${APP_ID}/com.simplecityapps.shuttle.ui.MainActivity" >/dev/null
    # Long enough for anything the launch starts to have removed rows.
    sleep 20
    read -r songs importing <<<"$(state)"
    check_app
    [ "$songs" = "$COUNT" ] && [ "$importing" = "False" ] || fail "library has ${songs} of ${COUNT} songs after the restart"
    play_added_row
}

# Plays the last album, all added rows, to show that an added row's path opens.
play_added_row() {
    local album title played
    IFS=$'\t' read -r album title <<<"$(python3 -c 'import sys; sys.path.insert(0, sys.argv[1]); t = __import__("large-library")
last = int(sys.argv[2]) - 1
tags = dict(next(t.tracks(last - last % t.TRACKS_PER_ALBUM, last + 1))[1])
print(tags[b"TALB"], tags[b"TIT2"], sep="\t")' "$SCRIPT_DIR" "$COUNT")"
    "${SCRIPT_DIR}/s2-debug.sh" SHUFFLE --ez enabled false >/dev/null
    "${SCRIPT_DIR}/s2-debug.sh" PLAY_ALL --es album "'${album}'" >/dev/null
    sleep 3
    played="$("${SCRIPT_DIR}/s2-debug.sh" DUMP_STATE --ez no_queue true \
        | python3 -c 'import json,sys; s=json.load(sys.stdin); print(s["state"], s["title"], (s["positionMs"] or 0) > 0, sep="\t")')"
    "${SCRIPT_DIR}/s2-debug.sh" PAUSE >/dev/null
    [ "$played" = "Playing"$'\t'"${title}"$'\t'"True" ] || fail "an added row did not play: ${played} (wanted ${title})"
    echo "seed-large-library: an added row plays"
}

read -r songs importing <<<"$(state)"
[[ "$songs" =~ ^[0-9]+$ ]] || fail "no answer from the app"
[ "$songs" -le "$COUNT" ] || fail "the library already has ${songs} songs; reset the lane first"
[ "$songs" -ge "$FILES" ] || import_files
[ "$songs" = "$COUNT" ] || add_rows
echo "seed-large-library: librarySongCount=${songs}"
