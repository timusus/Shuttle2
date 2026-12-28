#!/usr/bin/env bash
# Launches the minified release build on a remote-emu lane and fails on a crash or ANR. Every other emulator check
# runs the debug build, so R8 breakage would otherwise first show up for users.
#
#   support/scripts/release-smoke.sh [--apk <file>] [log-dir]
#
# On a fresh install, with the `playback` fixture seeded:
#   headless   no Activity: browse the media library service as Android Auto does (root, then its children)
#   activity   cold start of the launcher Activity, then again after force-stop
#   path       grant the music permission, let the library import, play "Playback One" for 10 s
# The APK is signed with the debug key through the CI/CONFIGURATION env that release-compare.sh also uses (the real
# signing config is untouched), and Sentry/PostHog point at a closed local port: the SDKs initialise but nothing is
# sent. No SENTRY_AUTH_TOKEN, so no mapping upload.
# Exit 0 pass, 1 a phase failed or the build/install did; remote-emu.sh's own code if no lane came up.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
SCRIPTS="$ROOT/support/scripts"
EMU="$SCRIPTS/remote-emu.sh"
# shellcheck source=lib/crash-in.sh
. "$SCRIPTS/lib/crash-in.sh"
APP=com.simplecityapps.shuttle
SERVICE=com.simplecityapps.playback.PlaybackService
PROBE=com.simplecityapps.releasesmoke.probe
APK="$ROOT/android/app/build/outputs/apk/release/app-release.apk"
SETTLE_S=20
PLAY_S=10
DEBUG_KEYSTORE="$HOME/.android/debug.keystore"

APK_ARG=""
if [ "${1:-}" = "--apk" ]; then APK_ARG="${2:?--apk needs a file}"; shift 2; fi
LOG_DIR="${1:-$(mktemp -d "${TMPDIR:-/tmp}/release-smoke.XXXXXX")}"
mkdir -p "$LOG_DIR"
START=$SECONDS

die() { echo "release-smoke: $*" >&2; exit 1; }
say() { echo "release-smoke: [$((SECONDS - START))s] $*"; }

sdk_dir() {
    local from_props="" dir
    [ ! -f "$ROOT/local.properties" ] \
        || from_props="$(sed -n 's/^sdk\.dir=//p' "$ROOT/local.properties" | tail -1)"
    for dir in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "$from_props" "$HOME/Library/Android/sdk"; do
        if [ -n "$dir" ] && [ -d "$dir/build-tools" ]; then echo "$dir"; return; fi
    done
    return 1
}

# The probe is one framework-only Java file, so the SDK tools build it: no Gradle module, no dependencies.
build_probe() {
    local out="$LOG_DIR/probe" tools jar
    tools="$(find "$SDK/build-tools" -mindepth 1 -maxdepth 1 | sort -V | tail -1)"
    jar="$(find "$SDK/platforms" -mindepth 2 -maxdepth 2 -name android.jar | sort -V | tail -1)"
    mkdir -p "$out/classes"
    javac -nowarn -source 11 -target 11 -classpath "$jar" -d "$out/classes" "$SCRIPTS/release-smoke/BrowseProbe.java"
    "$tools/d8" --lib "$jar" --min-api 30 --output "$out" "$out"/classes/com/simplecityapps/releasesmoke/probe/*.class
    "$tools/aapt2" link -o "$out/unaligned.apk" -I "$jar" --manifest "$SCRIPTS/release-smoke/AndroidManifest.xml" \
        --min-sdk-version 30 --target-sdk-version 35
    zip -qj "$out/unaligned.apk" "$out/classes.dex"
    "$tools/zipalign" -f 4 "$out/unaligned.apk" "$out/probe.apk"
    "$tools/apksigner" sign --ks "$DEBUG_KEYSTORE" --ks-pass pass:android "$out/probe.apk"
}

build_app() {
    # --local: the signing env reaches Gradle on this Mac only. Port 9 (discard) is closed on the emulator.
    (cd "$ROOT" && env -u SENTRY_AUTH_TOKEN CI=true CONFIGURATION=Release \
        KEYSTORE_PATH="$DEBUG_KEYSTORE" KEYSTORE_PASSWORD=android KEYSTORE_ALIAS=androiddebugkey \
        SENTRY_DSN="http://smoke@127.0.0.1:9/1" POSTHOG_API_KEY=smoke POSTHOG_HOST="http://127.0.0.1:9" \
        "$SCRIPTS/remote-build.sh" --local -q :android:app:assembleRelease -x lintVitalAnalyzeRelease)
}

FAILED=()
fail() { FAILED+=("$1"); say "FAIL $1"; }

# check_phase <name>: dumps the phase's logcat and fails it on a crash or ANR.
check_phase() {
    local log="$LOG_DIR/$1.logcat"
    adb logcat -d -b main,system,crash -v threadtime >"$log" || { fail "$1: could not read logcat"; return; }
    if crash_in "$APP" "$log" >"$LOG_DIR/$1.crash"; then
        fail "$1: crash or ANR (full log: $log)"
        head -5 "$LOG_DIR/$1.crash"
    fi
}

cold() {
    adb shell am force-stop "$APP"
    adb logcat -b all -c
}

launcher_component() {
    adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN \
        -c android.intent.category.LAUNCHER "$APP" | tr -d '\r' | tail -1
}

start_activity() {
    local name="$1" component out="$LOG_DIR/$1.start"
    component="$(launcher_component)"
    say "$name: cold start of $component"
    adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$component" >"$out" 2>&1 || true
    grep -q '^Status: ok' "$out" || fail "$name: am start did not report ok: $(tr -d '\r' <"$out" | tail -3)"
    adb shell sleep "$SETTLE_S"
    adb shell pidof "$APP" >/dev/null || fail "$name: the app process is gone after ${SETTLE_S}s"
    check_phase "$name"
}

phase_headless() {
    cold
    say "headless: binding $SERVICE with no Activity"
    local out="$LOG_DIR/headless.probe" verdict
    adb shell am instrument -w -r -e app "$APP" -e service "$SERVICE" -e holdMs "$((SETTLE_S * 1000))" \
        "$PROBE/$PROBE.BrowseProbe" >"$out" 2>&1 || true
    verdict="$(sed -n 's/^INSTRUMENTATION_RESULT: smoke=//p' "$out" | tr -d '\r')"
    case "$verdict" in
        "OK "*) say "headless: browse $verdict" ;;
        *) fail "headless: browse ${verdict:-gave no result: $(tr -d '\r' <"$out" | tail -3)}" ;;
    esac
    check_phase headless
}

phase_activity() {
    cold
    start_activity activity
}

phase_relaunch() {
    cold
    start_activity relaunch
}

phase_path() {
    cold
    local component flow="$LOG_DIR/release-smoke.yaml" out="$LOG_DIR/maestro" maestro_bin
    component="$(launcher_component)"
    adb shell am start -W -n "$component" >/dev/null 2>&1 || true
    cp "$ROOT/support/maestro/release-smoke.yaml" "$flow"
    mkdir -p "$out"
    maestro_bin="${MAESTRO:-$(command -v maestro || echo "$HOME/.maestro/bin/maestro")}"
    say "path: permission, import and play via Maestro"
    if ! MAESTRO_CLI_NO_ANALYTICS=1 MAESTRO_CLI_ANALYSIS_NOTIFICATION_DISABLED=true \
        "$maestro_bin" --device "$("$EMU" serial)" test --test-output-dir "$out" "$flow" >"$LOG_DIR/maestro.log" 2>&1; then
        fail "path: the Maestro flow failed (see $LOG_DIR/maestro.log)"
    else
        adb shell sleep "$PLAY_S"
        adb shell dumpsys media_session | tr -d '\r' >"$LOG_DIR/media_session.dump"
        if grep -Eq 'PlaybackState \{state=(PLAYING|3)' "$LOG_DIR/media_session.dump"; then
            say "path: playing after ${PLAY_S}s"
        else
            fail "path: no media session was playing ${PLAY_S}s after tapping a song"
        fi
    fi
    check_phase path
}

SDK="$(sdk_dir)" || die "no Android SDK (set ANDROID_HOME)"
PATH="$PATH:$SDK/platform-tools"
[ -f "$DEBUG_KEYSTORE" ] || die "no debug keystore at $DEBUG_KEYSTORE"

if [ -n "$APK_ARG" ]; then
    APK="$APK_ARG"
else
    say "building the release APK (logs in $LOG_DIR)"
    build_app || die "assembleRelease failed"
fi
[ -f "$APK" ] || die "no APK at $APK"
build_probe || die "building the browse probe failed"

# Its own lane record, so the cleanup never stops a lane the calling session leased for something else.
export CLAUDE_SESSION_ID="release-smoke-$$"
unset REMOTE_EMU_LANE
cleanup() { "$EMU" stop || echo "release-smoke: could not release the lane; run $EMU status" >&2; }
trap cleanup EXIT
trap 'exit 130' INT TERM
say "leasing an emulator lane"
"$EMU" start
eval "$("$EMU" env)"

# The app keeps Sentry off on emulators; without this the smoke would stop covering its start-up under R8.
adb shell setprop log.tag.ShuttleSentry DEBUG

say "installing fresh and seeding the playback fixture"
adb uninstall "$APP" >/dev/null 2>&1 || true
adb install "$APK" >/dev/null || die "installing the release APK failed"
adb install -r "$LOG_DIR/probe/probe.apk" >/dev/null || die "installing the browse probe failed"
"$SCRIPTS/seed-test-media.sh" playback >"$LOG_DIR/seed.log" 2>&1 || die "seeding the playback fixture failed (see $LOG_DIR/seed.log)"

phase_headless
phase_activity
phase_relaunch
phase_path

if [ ${#FAILED[@]} -gt 0 ]; then
    printf 'release-smoke: FAILED: %s\n' "${FAILED[@]}" >&2
    exit 1
fi
say "PASS headless browse, cold start, relaunch and playback"
