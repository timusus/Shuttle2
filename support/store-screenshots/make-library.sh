#!/usr/bin/env bash
# Builds the store-screenshot demo library: silent tracks tagged with each album's real artist,
# album and track names, the treated cover embedded, then pushes it to the lane's Music folder,
# skips onboarding (MediaStore provider) and imports it into the debug app.
#
# Usage: make-library.sh [--no-push] [--clean]
#   --no-push   only generate build/store-art/library
#   --clean     regenerate every file
#
# Needs fetch-art.sh and treat-art.py run first, ffmpeg, and for the push the lane's env:
#   eval "$(support/scripts/remote-emu.sh env)"
# Audio is digital silence, so nothing copyrighted ships; tags and art are only for the screenshots.
# Every other album is FLAC (the first row included, the Now Playing slot) so the format line reads
# FLAC; the rest are low-bitrate MP3 to keep the push small.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
HERE="$ROOT/support/store-screenshots"
ART="$ROOT/build/store-art"
OUT="$ART/library"
REMOTE_DIR="/sdcard/Music/store-art"
APP_ID="com.simplecityapps.shuttle.dev"
TRACKS_PER_ALBUM="${TRACKS_PER_ALBUM:-6}"
# Titles that would read badly in a store listing, or run long in a list row.
SKIP_TITLES='feat\.|featuring|fuck|shit|death|dead|kill|suicide|drug|remix|interlude|intro|bonus'

PUSH=1
CLEAN=0
for arg in "$@"; do
    case "$arg" in
        --no-push) PUSH=0 ;;
        --clean) CLEAN=1 ;;
        *) sed -n '2,13p' "$0"; exit 2 ;;
    esac
done

command -v ffmpeg >/dev/null || { echo "make-library: ffmpeg not found" >&2; exit 1; }
[ "$CLEAN" = 1 ] && rm -rf "$OUT"
mkdir -p "$OUT"

safe_name() { printf '%s' "$1" | LC_ALL=C tr -c 'A-Za-z0-9 ._-' '_'; }

row=0
files=0
while IFS=$'\t' read -r artist album year genre mbid; do
    [ "$artist" = "artist" ] && continue
    case "$artist" in '#'* | '') continue ;; esac
    cover="$ART/treated/$mbid.jpg"
    tracks="$ART/tracks/$mbid.tsv"
    [ -f "$cover" ] && [ -f "$tracks" ] || { echo "make-library: missing art or tracks for $album ($mbid)" >&2; exit 1; }
    if [ $((row % 2)) = 0 ]; then ext=flac; else ext=mp3; fi
    row=$((row + 1))
    dir="$OUT/$(safe_name "$artist - $album")"
    mkdir -p "$dir"

    picked=0
    while IFS=$'\t' read -r pos title; do
        [ "$picked" -lt "$TRACKS_PER_ALBUM" ] || break
        [ "${#title}" -le 30 ] || continue
        printf '%s' "$title" | grep -qiE "$SKIP_TITLES" && continue
        # Symbol-only titles (Music of the Spheres) and bracketed interludes read as junk in a list.
        printf '%s' "$title" | grep -qE '^[(]|^[^A-Za-z]*$' && continue
        picked=$((picked + 1))
        file="$dir/$(printf '%02d' "$pos") $(safe_name "$title").$ext"
        [ -f "$file" ] && continue
        # A plausible, stable length per track: 2:50 to 5:19.
        seconds=$((170 + $(printf '%s' "$album$title" | cksum | cut -d' ' -f1) % 150))
        if [ "$ext" = flac ]; then
            codec=(-ar 44100 -ac 2 -c:a flac)
        else
            codec=(-ar 22050 -ac 1 -c:a libmp3lame -b:a 16k -id3v2_version 3)
        fi
        ffmpeg -nostdin -y -loglevel error -f lavfi -i anullsrc=r=44100:cl=stereo -i "$cover" -t "$seconds" \
            -map 0:a -map 1:v "${codec[@]}" -c:v copy -disposition:v attached_pic \
            -metadata:s:v title="Album cover" -metadata:s:v comment="Cover (front)" \
            -metadata title="$title" -metadata artist="$artist" -metadata album_artist="$artist" \
            -metadata album="$album" -metadata date="$year" -metadata genre="$genre" -metadata track="$pos" \
            "$file"
        files=$((files + 1))
    done <"$tracks"
    [ "$picked" -gt 0 ] || { echo "make-library: no usable track titles for $album" >&2; exit 1; }
done <"$HERE/albums.tsv"
echo "make-library: $row albums in $OUT ($files files generated)"

[ "$PUSH" = 1 ] || exit 0
: "${ANDROID_SERIAL:?run: eval \"\$(support/scripts/remote-emu.sh env)\"}"
radb() { adb -s "$ANDROID_SERIAL" "$@"; }

radb shell pm grant "$APP_ID" android.permission.READ_MEDIA_AUDIO >/dev/null 2>&1 || true
radb shell "run-as $APP_ID mkdir -p shared_prefs" || { echo "make-library: run-as failed; is the debug APK installed?" >&2; exit 1; }
# Same onboarding skip as seed-test-media.sh: MediaStore provider, no changelog or welcome.
radb shell "run-as $APP_ID sh -c 'cat > shared_prefs/${APP_ID}_preferences.xml'" <<EOF
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="media_providers">1</string>
    <boolean name="changelog_show_on_launch" value="false" />
    <int name="previous_version_code" value="1" />
    <boolean name="pref_analytics_notice_shown" value="true" />
</map>
EOF
radb shell am start -n "$APP_ID/com.simplecityapps.shuttle.ui.MainActivity" >/dev/null

# A rerun replaces the library: drop the old files and their MediaStore rows (rm alone leaves rows).
radb shell content delete --uri content://media/external/audio/media --where "\"_data LIKE '%/Music/store-art/%'\"" || true
radb shell rm -rf "$REMOTE_DIR"
radb push "$OUT" "$REMOTE_DIR" >/dev/null
# scan_file per file: a volume scan leaves new rows without tags.
radb shell "find $REMOTE_DIR -type f | while read -r f; do content call --uri content://media/ --method scan_file --arg \"\$f\" >/dev/null; done"
count="$(radb shell content query --uri content://media/external/audio/media --projection _id \
    --where "\"_data LIKE '%/Music/store-art/%'\"" | grep -c '^Row' || true)"
echo "make-library: MediaStore lists $count tracks under $REMOTE_DIR"
radb shell am broadcast -a com.simplecityapps.shuttle.debug.ACTION_IMPORT_MEDIA -p "$APP_ID" >/dev/null
echo "make-library: import broadcast sent"
