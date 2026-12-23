#!/usr/bin/env bash
# Folder art (cover.jpg, folder.jpg or cover.png next to a song with no embedded art) shows for a
# MediaStore album (#316, #1262), beside an embedded-art control.
# On Android 13+ the app can't list the image itself (READ_MEDIA_AUDIO only); it comes through
# MediaStore's audio thumbnail. Pushes four one-song albums with solid magenta art, imports them,
# opens Library > Albums and checks each album's artwork pixel is magenta. Removes the albums and
# reimports on exit, so the other checks keep their fixture-only library.
source "$(dirname "$0")/_lib.sh"

# CHECKS_EMU swaps in another dump-texts/tap-text provider: remote-emu.sh only drives box lanes.
emu="${CHECKS_EMU:-${CHECKS_ROOT}/support/scripts/remote-emu.sh}"
remote_dir="/sdcard/Music/s2-seed/folder-art"
# The art each album carries. The leading ellipsis sorts the albums to the top of the grid even in a
# large library: punctuation collates ahead of letters.
variants=(cover.jpg folder.jpg cover.png embedded)
albums=("…Aaa Cover Jpg" "…Aaa Folder Jpg" "…Aaa Cover Png" "…Aaa Embedded")
local_dir="$(mktemp -d)"
pushed=()

scan() {
    adb_retry shell content call --uri content://media/ --method scan_file --arg "$1" >/dev/null
}

cleanup() {
    adb_retry shell rm -rf "$remote_dir" >/dev/null 2>&1 || true
    for f in ${pushed[@]+"${pushed[@]}"}; do
        scan "$f" >/dev/null 2>&1 || true
    done
    s2 IMPORT >/dev/null 2>&1 || true
    rm -rf "$local_dir"
    # The next checks expect the playback fixture alone (start_playback asserts a 5-song queue)
    local deadline=$(($(date +%s) + 30))
    while "$emu" dump-texts 2>/dev/null | grep -q "text=\"…Aaa "; do
        [ "$(date +%s)" -lt "$deadline" ] || { echo "folder-art: test albums still in the library after cleanup" >&2; break; }
        sleep 1
    done
}
trap cleanup EXIT

ffmpeg -loglevel error -y -f lavfi -i "color=c=0xFF00FF:size=600x600" -frames:v 1 -q:v 2 "${local_dir}/art.jpg" ||
    fail "ffmpeg could not make the jpg cover"
ffmpeg -loglevel error -y -f lavfi -i "color=c=0xFF00FF:size=600x600" -frames:v 1 "${local_dir}/art.png" ||
    fail "ffmpeg could not make the png cover"

for i in "${!variants[@]}"; do
    variant="${variants[$i]}"
    album="${albums[$i]}"
    dir="${remote_dir}/Zxq_Artist_${i}/Zxq_Album_${i}"
    picture=()
    [ "$variant" != embedded ] || picture=(-i "${local_dir}/art.jpg" -map 0:a -map 1:v -c:v copy -disposition:v attached_pic)
    ffmpeg -loglevel error -y -f lavfi -i "sine=frequency=440:duration=5" ${picture[@]+"${picture[@]}"} \
        -metadata title="${album} Song" -metadata artist="Zxq Artist ${i}" -metadata album_artist="Zxq Artist ${i}" \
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
s2 PAUSE >/dev/null 2>&1 || true
adb_retry shell am force-stop "$APP_ID"
launch_app
s2 IMPORT >/dev/null
"$emu" tap-text Library --desc >/dev/null 2>&1 || true
"$emu" tap-text Albums >/dev/null || fail "no Albums tab"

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

# The import runs in the background: wait for the album rows, then for their artwork to load
deadline=$(($(date +%s) + 45))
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
    [ "$(date +%s)" -lt "$deadline" ] || fail "no art within 45s for: ${missing[*]}"
    sleep 1
done
pass
