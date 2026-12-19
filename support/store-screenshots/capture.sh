#!/usr/bin/env bash
# Stages and captures the Play store phone screens from the demo library (make-library.sh first).
# Writes build/store-art/captures/phone/<slot>.png and <slot>.xml (uiautomator dump, for anchors).
#
# Usage: capture.sh [--seed] [slot ...]     slots 1-8, default all capturable ones
#   --seed   build play history and favourites first (once per fresh library import)
#
# Needs a lane: eval "$(support/scripts/remote-emu.sh env)". Taps go by visible text through
# remote-emu.sh tap-text. Dumps and taps happen while paused (a playing app never goes idle for
# uiautomator); slots that should show playback start it just before the screenshot.
#
# Slots 4 (downloads) and 5 (Android Auto / Cast) are not captured: downloads need a remote server,
# and the lane has no Cast device or head unit, so the picker only shows "Looking for devices...".
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="$ROOT/build/store-art/captures/phone"
R="$ROOT/support/scripts/remote-emu.sh"
S2="$ROOT/support/scripts/s2-debug.sh"
APP_ID="com.simplecityapps.shuttle.dev"
NOW_PLAYING="Let It Happen"
NOW_PLAYING_SEEK_MS=90000

SEED=0
SLOTS=()
for arg in "$@"; do
    case "$arg" in
        --seed) SEED=1 ;;
        [1-8] | eq) SLOTS+=("$arg") ;;
        *) sed -n '2,13p' "$0"; exit 2 ;;
    esac
done
[ "${#SLOTS[@]}" -gt 0 ] || SLOTS=(1 2 3 6 7 8)
: "${ANDROID_SERIAL:?run: eval \"\$(support/scripts/remote-emu.sh env)\"}"
mkdir -p "$OUT"

radb() { adb -s "$ANDROID_SERIAL" "$@"; }
tap() { "$R" tap-text "$@" >/dev/null; }
s2() { "$S2" "$@" >/dev/null; }
# One field of DUMP_STATE; read by pattern since logcat cuts the long JSON line.
state() { "$S2" DUMP_STATE | grep -o "\"$1\":[^,]*" | head -1 | cut -d: -f2- | tr -d '"'; }

demo_status_bar() {
    # The lane tethers through the Gnirehtet VPN, whose key icon would show; the network stays off anyway.
    radb shell am force-stop com.genymobile.gnirehtet
    radb shell settings put global sysui_demo_allowed 1
    demo() { radb shell am broadcast -a com.android.systemui.demo -e command "$@" >/dev/null; }
    demo enter
    demo clock -e hhmm 0941
    demo battery -e level 100 -e plugged false
    demo network -e wifi show -e level 4 -e fully true
    demo network -e mobile hide
    demo notifications -e visible false
    # Demo mode keeps Safety Center's "no screen lock" shield, so snooze it for a day.
    local key
    radb shell dumpsys notification | { grep 'channel=safety_center' || true; } | sed 's/.*key=\([^:]*\):.*/\1/' |
        while read -r key; do radb shell "cmd notification snooze --for 86400000 '$key'" >/dev/null </dev/null; done
    radb shell cmd statusbar collapse >/dev/null
}

# A cold start on Home, so every slot begins from the same screen; the queue is restored, paused.
home() {
    radb shell am force-stop "$APP_ID"
    radb shell am start -n "$APP_ID/com.simplecityapps.shuttle.ui.MainActivity" >/dev/null
    sleep 3
    # A loaded lane can take a few more seconds to draw the first frame.
    tap Home 2>/dev/null || { sleep 3; tap Home 2>/dev/null; } || { sleep 5; tap Home; }
}

play_title() {
    tap Search
    tap "Clear search" --desc 2>/dev/null || true
    radb shell input text "${1// /%s}"
    tap "Play $1" --desc
    sleep 1
    s2 PAUSE
}

# The mini player is the lowest node showing the current title (Home may list it too).
open_player() {
    local title bounds
    title="$(state title)"
    bounds="$("$R" dump-texts 2>/dev/null | grep -F "text=\"$title\"" | tail -1 | sed 's/.*bounds=//' | grep -oE '[0-9]+' | tr '\n' ' ')"
    [ -n "$bounds" ] || { echo "capture: no mini player showing '$title'" >&2; exit 1; }
    read -r x1 y1 x2 y2 <<<"$bounds"
    radb shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2))
    sleep 1
}

# Dumps the hierarchy while paused, then (with --playing) starts playback for the screenshot.
shot() {
    local slot="$1" playing="${2:-}"
    sleep 1
    radb shell uiautomator dump /sdcard/store-art-ui.xml >/dev/null
    radb pull /sdcard/store-art-ui.xml "$OUT/$slot.xml" >/dev/null
    if [ "$playing" = --playing ]; then
        s2 PLAY
        sleep 1
    fi
    radb exec-out screencap -p >"$OUT/$slot.png"
    [ "$playing" = --playing ] && s2 PAUSE
    echo "capture: slot $slot -> $OUT/$slot.png"
}

# Plays a song from Search through to its end, so it counts as a play; --favourite stars it too.
# Through the UI because the debug PLAY_ALL broadcast sees an empty library after a fresh import.
play_through() {
    play_title "$1"
    if [ "${2:-}" = --favourite ]; then
        open_player
        tap Favourite --desc
        tap "Collapse player" --desc
    fi
    s2 SEEK --el ms $(($(state durationMs) - 1500))
    s2 PLAY
    sleep 4
    s2 PAUSE
}

seed() {
    echo "capture: seeding play history and favourites ..."
    home
    play_through "Let It Happen" --favourite
    play_through "Let It Happen"
    play_through "Holocene" --favourite
    play_through "Holocene"
    play_through "Roundabout" --favourite
    play_through "Everywhere" --favourite
    play_through "Everywhere"
    play_through "Sundara" --favourite
    play_through "Awake"
    play_through "Lucidity"
    play_through "Second Chance"
    play_through "Shiver"
}

slot_1() {
    home
    play_title "$NOW_PLAYING"
    s2 SEEK --el ms "$NOW_PLAYING_SEEK_MS"
    open_player
    shot 1 --playing
}

slot_2() {
    home
    tap Library
    tap Settings --desc
    tap Sources
    tap "Add a server"
    shot 2
}

# Sorted by year: the first tiles then have varied hues (by name, ÷ leads and shows no cover).
slot_3() {
    home
    tap Library
    tap Albums
    if ! "$R" dump-texts 2>&1 | grep -q 'desc="Sort: Year"'; then
        "$R" dump-texts 2>&1 | grep -o 'desc="Sort: [^"]*"' | head -1 | sed 's/desc="Sort: \(.*\)"/\1/' | {
            read -r current
            tap "$current"
        }
        tap Year
    fi
    shot 3 --playing
}

# The queue, filled from the seeded favourites so it shows several covers.
slot_6() {
    home
    tap Library
    tap Playlists
    tap Favorites
    tap Play # the header button's text; desc "Play" is the mini player's
    sleep 1
    s2 PAUSE
    open_player
    tap Queue --desc
    shot 6 --playing
}

# Not a store slot: the equalizer on a phone clips its bands at 2k (the rest are off-screen).
# Captured as evidence for that bug, so the shot list can return to it once fixed.
slot_eq() {
    home
    tap Library
    tap Settings --desc
    tap "Playback & sound"
    tap Equalizer
    if ! "$R" dump-texts 2>&1 | grep -q '"Bass boost"'; then
        tap "Use equalizer"
        tap Custom
        tap "Bass boost"
    fi
    shot eq
}

# Home, the direction's fallback: the auto playlist rows are plain icons with no covers or counts.
slot_7() {
    home
    # The what's-new, redesign and podcasts cards all share the "Dismiss" description; a store shot shows none.
    local i
    for i in 1 2 3; do
        tap Dismiss --desc 2>/dev/null || break
        sleep 1
    done
    shot 7 --playing
}

slot_8() {
    home
    open_player
    tap "Sleep timer" --desc
    tap "Let the last song finish"
    shot 8 --playing
}

radb shell cmd uimode night no >/dev/null
radb shell svc wifi disable
radb shell svc data disable
demo_status_bar
[ "$SEED" = 1 ] && seed
for slot in "${SLOTS[@]}"; do
    case "$slot" in
        4 | 5) echo "capture: slot $slot not capturable on a lane (see header), skipped" ;;
        *) "slot_$slot" ;;
    esac
done
