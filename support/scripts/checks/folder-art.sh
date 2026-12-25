#!/usr/bin/env bash
# Folder art (cover.jpg, folder.jpg or cover.png next to a song with no embedded art) shows for an
# on-device album under both scanners, Android's (MediaStore) and Shuttle's, beside an embedded-art
# control. On Android 13+ the app can't list the image itself (READ_MEDIA_AUDIO only); it comes through
# MediaStore's audio thumbnail. For each scanner: pushes four one-song albums with solid magenta art,
# imports them, opens Library > Albums and checks each album's artwork pixel is magenta. The app's
# library and settings are put back as they were, so it ends on the scanner it started with.
source "$(dirname "$0")/_lib.sh"

# CHECKS_EMU swaps in another dump-texts/tap-text provider: remote-emu.sh only drives box lanes.
emu="${CHECKS_EMU:-${CHECKS_ROOT}/support/scripts/remote-emu.sh}"
remote_dir="/sdcard/Music/s2-seed/folder-art"
prefs="shared_prefs/${APP_ID}_preferences.xml"
backup="files/folder-art-backup"
# MediaProviderType ordinals, as the media_providers preference stores them
scanners=(1 0)
scanner_names=(MediaStore Shuttle)
# The art each album carries
variants=(cover.jpg folder.jpg cover.png embedded)
titles=("Cover Jpg" "Folder Jpg" "Cover Png" "Embedded")
local_dir="$(mktemp -d)"
pushed=()
backed_up=

scan() {
    adb_retry shell content call --uri content://media/ --method scan_file --arg "$1" >/dev/null
}

app_shell() {
    adb_retry shell "run-as ${APP_ID} sh -c '$1'" >/dev/null
}

remove_albums() {
    adb_retry shell rm -rf "$remote_dir" >/dev/null 2>&1 || true
    for f in ${pushed[@]+"${pushed[@]}"}; do
        scan "$f" >/dev/null 2>&1 || true
    done
    pushed=()
}

restore_app() {
    adb_retry shell am force-stop "$APP_ID" &&
        app_shell "rm -rf databases shared_prefs && cp -r ${backup}/databases ${backup}/shared_prefs ."
}

# Renamed before it's deleted, so an interrupted delete can't pass for a whole backup
drop_backup() {
    app_shell "rm -rf ${backup}.tmp && mv ${backup} ${backup}.tmp && rm -rf ${backup}.tmp"
}

cleanup() {
    local status=$?
    remove_albums
    if [ -n "$backed_up" ]; then
        if ! { restore_app && drop_backup; }; then
            echo "folder-art: could not restore the app's data; the next run restores it from ${backup}" >&2
            status=1
        fi
        launch_app || true
    fi
    rm -rf "$local_dir"
    exit "$status"
}
trap cleanup EXIT

# One scanner can be asked for on its own, e.g. to see it fail on an older build
only="${FOLDER_ART_SCANNER:-}"
case "$only" in
    "" | MediaStore | Shuttle) ;;
    *) fail "FOLDER_ART_SCANNER must be MediaStore or Shuttle, not '${only}'" ;;
esac

ffmpeg -loglevel error -y -f lavfi -i "color=c=0xFF00FF:size=600x600" -frames:v 1 -q:v 2 "${local_dir}/art.jpg" ||
    fail "ffmpeg could not make the jpg cover"
ffmpeg -loglevel error -y -f lavfi -i "color=c=0xFF00FF:size=600x600" -frames:v 1 "${local_dir}/art.png" ||
    fail "ffmpeg could not make the png cover"

# The Compose album artwork carries no semantics, so locate it from the album title. Albums opens
# as a grid by default (a square tile: artwork above the title, as wide as the tile), but may be
# a list (artwork fills the row's start). Sample both spots and accept either being magenta:
#  - grid: centred on the title's x bounds, one title height above the title's top (inside the
#    artwork, which ends 8 dp above the title);
#  - list: half way from the screen edge to the title's start, at the title's height.
art_pixel() {
    adb_retry exec-out screencap | python3 -c '
import sys
raw = sys.stdin.buffer.read()
w, h = int.from_bytes(raw[0:4], "little"), int.from_bytes(raw[4:8], "little")
header = len(raw) - w * h * 4
x1, y1, x2, y2 = map(int, sys.argv[1:5])
def px(x, y):
    i = header + (y * w + x) * 4
    return raw[i:i + 3]
samples = [px((x1 + x2) // 2, y1 - (y2 - y1)), px(x1 // 2, (y1 + y2) // 2)]
hit = [s for s in samples if s[0] > 200 and s[1] < 60 and s[2] > 200]
print(*(hit or samples)[0])
' "$@"
}

# check_scanner <ordinal> <name>
check_scanner() {
    local scanner="$1" name="$2" i variant album dir picture albums=()

    restore_app
    app_shell "rm -rf cache/artwork && sed -i \"s|\\(name=\\\"media_providers\\\">\\)[^<]*|\\1${scanner}|\" ${prefs}"
    adb_retry shell "run-as ${APP_ID} cat ${prefs}" | grep -q "name=\"media_providers\">${scanner}<" ||
        fail "could not select the ${name} scanner"

    for i in "${!variants[@]}"; do
        variant="${variants[$i]}"
        # The leading ellipsis sorts the albums to the top of the grid even in a large library:
        # punctuation collates ahead of letters. The scanner's name keeps the passes' art apart.
        album="…Aaa ${name} ${titles[$i]}"
        albums+=("$album")
        dir="${remote_dir}/Zxq_${name}_Artist_${i}/Zxq_Album_${i}"
        picture=()
        [ "$variant" != embedded ] || picture=(-i "${local_dir}/art.jpg" -map 0:a -map 1:v -c:v copy -disposition:v attached_pic)
        ffmpeg -loglevel error -y -f lavfi -i "sine=frequency=440:duration=5" ${picture[@]+"${picture[@]}"} \
            -metadata title="${album} Song" -metadata artist="Zxq ${name} Artist ${i}" -metadata album_artist="Zxq ${name} Artist ${i}" \
            -metadata album="$album" "${local_dir}/song${i}.mp3" || fail "ffmpeg could not make ${album}"

        adb_retry shell mkdir -p "$dir" >/dev/null
        ADB_CALL_TIMEOUT=90 adb_retry push "${local_dir}/song${i}.mp3" "${dir}/song${i}.mp3" >/dev/null
        pushed+=("${dir}/song${i}.mp3")
        if [ "$variant" != embedded ]; then
            ADB_CALL_TIMEOUT=90 adb_retry push "${local_dir}/art.${variant##*.}" "${dir}/${variant}" >/dev/null
            pushed+=("${dir}/${variant}")
        fi
    done
    for f in "${pushed[@]}"; do
        scan "$f"
    done

    # A fresh start opens on the library with the player sheet collapsed
    launch_app
    s2 IMPORT >/dev/null
    "$emu" tap-text Library --desc >/dev/null 2>&1 || true
    "$emu" tap-text Albums >/dev/null || fail "no Albums tab"

    # The import runs in the background: wait for the album rows, then for their artwork to load
    local deadline=$(($(date +%s) + 45)) texts missing bounds r g b
    while :; do
        texts="$("$emu" dump-texts 2>/dev/null || true)"
        missing=()
        for i in "${!albums[@]}"; do
            bounds="$(sed -n "s/^text=\"${albums[$i]}\" bounds=\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]\$/\1 \2 \3 \4/p" <<<"$texts" | head -1)"
            r=0 g=0 b=0
            [ -z "$bounds" ] || read -r r g b <<<"$(art_pixel $bounds)"
            [ "$r" -gt 200 ] && [ "$g" -lt 60 ] && [ "$b" -gt 200 ] ||
                missing+=("${variants[$i]} (bounds '${bounds}', pixel '${r} ${g} ${b}')")
        done
        [ "${#missing[@]}" -gt 0 ] || break
        [ "$(date +%s)" -lt "$deadline" ] || fail "${name} scanner: no art within 45s for: ${missing[*]}"
        sleep 1
    done
    echo "  ${name} scanner: all four albums show their art"
    remove_albums
}

s2 PAUSE >/dev/null 2>&1 || true
adb_retry shell am force-stop "$APP_ID"
# A backup that's already there is from a run that couldn't restore, so it holds the app's real data: keep it
app_shell "[ -d ${backup} ] || { rm -rf ${backup}.tmp && mkdir -p ${backup}.tmp && cp -r databases shared_prefs ${backup}.tmp/ && mv ${backup}.tmp ${backup}; }"
backed_up=1

for n in "${!scanners[@]}"; do
    [ -z "$only" ] || [ "$only" = "${scanner_names[$n]}" ] || continue
    check_scanner "${scanners[$n]}" "${scanner_names[$n]}"
done
pass
