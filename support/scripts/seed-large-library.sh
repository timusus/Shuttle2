#!/usr/bin/env bash
# Puts a large, uniquely tagged library on the current lane and imports it into the debug app.
#
#   support/scripts/seed-large-library.sh [count]     (default 20000)
#
# Run after `remote-emu.sh reset` + `install`, with `eval "$(support/scripts/remote-emu.sh env)"`. Returns once
# DUMP_STATE's librarySongCount equals count; other audio on the device makes that fail. The tar is cached
# under build/test-media/.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"
CACHE_DIR="${REPO_ROOT}/build/test-media/large-library"
APP_ID="com.simplecityapps.shuttle.dev"
REMOTE_DIR="/storage/emulated/0/Music/s2-seed/large"
REMOTE_TAR="/data/local/tmp/s2-large.tar"
CHUNK=2000
# shellcheck source=support/scripts/_adb-path.sh
source "${SCRIPT_DIR}/_adb-path.sh"

COUNT="${1:-20000}"
[[ "$COUNT" =~ ^[1-9][0-9]*$ ]] || { echo "usage: seed-large-library.sh [count]" >&2; exit 2; }
[ -n "${ANDROID_SERIAL:-}" ] || { echo "seed-large-library: ANDROID_SERIAL not set" >&2; exit 1; }
radb() { adb -s "$ANDROID_SERIAL" "$@"; }
# shellcheck source=support/scripts/_skip-onboarding.sh
source "${SCRIPT_DIR}/_skip-onboarding.sh"

export S2_DEBUG_TIMEOUT=120
# A broadcast queues behind the import's, so `am broadcast` only returns once the import is done.
export ADB_CALL_TIMEOUT=600

state() {
    "${SCRIPT_DIR}/s2-debug.sh" DUMP_STATE --ez no_queue true 2>/dev/null \
        | python3 -c 'import json,sys; s=json.load(sys.stdin); print(s["librarySongCount"], s["libraryImporting"])' 2>/dev/null \
        || echo "? ?"
}

media_count() {
    radb shell "content query --uri content://media/external/audio/media --projection _id --where \"title IS NOT NULL AND _data LIKE '%s2-seed/large/%'\" | grep -c '^Row'" | tr -d '\r' || true
}

mkdir -p "$CACHE_DIR"
FRAMES="${CACHE_DIR}/frames.mp3"
[ -f "$FRAMES" ] || ffmpeg -nostdin -loglevel error -f lavfi -i "anullsrc=r=16000:cl=mono" -t 12 \
    -c:a libmp3lame -b:a 8k -write_xing 0 -id3v2_version 0 "$FRAMES"

if [ "$(media_count)" != "$COUNT" ]; then
    echo "seed-large-library: pushing and scanning ${COUNT} songs ..."
    # In chunks with a pause between: unpacking everything at once starves a lane on a busy box, and the
    # emulator's hang detector kills it.
    for ((start = 0; start < COUNT; start += CHUNK)); do
        end=$((start + CHUNK < COUNT ? start + CHUNK : COUNT))
        TAR="${CACHE_DIR}/tracks-${start}-${end}.tar"
        if [ ! -f "$TAR" ]; then
            python3 "${SCRIPT_DIR}/large-library.py" "$FRAMES" "$start" "$end" "${TAR}.tmp"
            mv "${TAR}.tmp" "$TAR"
        fi
        dir="${REMOTE_DIR}/${start}"
        # A chunk left complete by an earlier run is only rescanned. A busy box can fail an unpack, so it gets
        # a second go.
        for attempt in 1 2 3; do
            [ "$(radb shell "ls ${dir} 2>/dev/null | wc -l" | tr -d '\r ')" = "$((end - start))" ] && break
            [ "$attempt" != 3 ] || { echo "seed-large-library: could not unpack ${TAR}" >&2; exit 1; }
            radb push "$TAR" "$REMOTE_TAR" >/dev/null
            radb shell "rm -rf ${dir} && mkdir -p ${dir} && tar -xf ${REMOTE_TAR} -C ${dir}; rm ${REMOTE_TAR}; sync"
        done
        # A directory scan_file walks it and reads every file's tags.
        radb shell content call --uri content://media/ --method scan_file --arg "$dir" >/dev/null
        echo "seed-large-library: ${end} scanned"
        sleep 5
    done
    scanned="$(media_count)"
    [ "$scanned" = "$COUNT" ] || { echo "seed-large-library: MediaStore lists ${scanned} of ${COUNT} songs" >&2; exit 1; }
fi

radb shell "run-as ${APP_ID} grep -q media_providers shared_prefs/${APP_ID}_preferences.xml" 2>/dev/null || skip_onboarding 1

read -r songs importing <<<"$(state)"
if [ "$songs" != "$COUNT" ]; then
    echo "seed-large-library: importing (library has ${songs}) ..."
    started=$(date +%s)
    # "?" means no answer, which is what a running import looks like, so a rerun only polls it.
    [ "$importing" != "False" ] || "${SCRIPT_DIR}/s2-debug.sh" IMPORT >/dev/null
    while :; do
        sleep 10
        read -r songs importing <<<"$(state)"
        [ "$songs" = "$COUNT" ] && [ "$importing" = "False" ] && break
        if radb logcat -d -b main,system,crash | grep -E "Process: ${APP_ID}|ANR in ${APP_ID}" | head -5 | grep .; then
            echo "seed-large-library: the app failed while importing" >&2
            exit 1
        fi
        [ $(($(date +%s) - started)) -lt 540 ] || { echo "seed-large-library: library has ${songs} of ${COUNT} after 9 minutes" >&2; exit 1; }
    done
    echo "seed-large-library: import took $(($(date +%s) - started))s"
fi
echo "seed-large-library: librarySongCount=${songs}"
