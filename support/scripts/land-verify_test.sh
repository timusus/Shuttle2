#!/usr/bin/env bash
# Tests for land-verify's confirm-mode name mapping (the pure helpers, no builds).
# Run directly: support/scripts/land-verify_test.sh
set -uo pipefail

SCRIPT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/land-verify"
fails=0

# Pull just the helper functions out of land-verify (the script itself runs a verify when sourced).
eval "$(awk '/^(test_class|module_for_path|tracked_files|test_module|ios_class|decode_name|plan_confirm)\(\) \{/{p=1} p{print} p&&/^\}/{p=0}' "$SCRIPT")"
confirm=0 unit_ok=1 ios_ok=1 unit_plan="" arch_plan="" ios_plan=()

tracked_files() {
  printf '%s\n' \
    android/playback/src/test/java/com/x/queue/QueueTest.kt \
    android/architecture-tests/src/test/kotlin/com/x/LayerTest.kt \
    android/mediaprovider/core/src/test/java/com/x/ImporterTest.kt \
    android/app/src/main/java/com/x/QueueTest.kt
}

expect() { # <name> <want> <got>
  if [ "$2" = "$3" ]; then echo "ok   $1"; else echo "FAIL $1: want '$2', got '$3'"; fails=$((fails+1)); fi
}

expect "test_class: plain" "com.x.queue.QueueTest" "$(test_class 'com.x.queue.QueueTest.adds a song')"
expect "test_class: nested keeps its outer" 'com.x.A$Inner' "$(test_class 'com.x.A$Inner.works')"
expect "test_class: dots inside the method name" "com.x.QueueTest" "$(test_class 'com.x.QueueTest.plays 1.5 seconds')"
expect "test_class: no method is unmappable" "" "$(test_class 'com.x.QueueTest')"
expect "module_for_path: nested module" ":android:mediaprovider:core" "$(module_for_path android/mediaprovider/core/src/test/Foo.kt)"
expect "test_module: finds the test source, not main" ":android:playback" "$(test_module com.x.queue.QueueTest)"
expect "test_module: nested class uses the outer file" ":android:mediaprovider:core" "$(test_module 'com.x.ImporterTest$Inner')"
expect "test_module: unknown class" "" "$(test_module com.x.GhostTest)"
expect "ios_class" "LibraryListTests" "$(ios_class 'LibraryListTests.songRowDrawsArtwork()')"

LAND_MODE=confirm LAND_ONLY='test:com.x.queue.QueueTest.adds%20a%20song test:com.x.LayerTest.noCycles ios-test:FooTests.bar()' plan_confirm
expect "plan_confirm: unit plan decodes spaces" "$(printf ':android:playback\tcom.x.queue.QueueTest.adds a song')" "$(printf '%s' "$unit_plan")"
expect "plan_confirm: architecture split out" "$(printf ':android:architecture-tests\tcom.x.LayerTest.noCycles')" "$(printf '%s' "$arch_plan")"
expect "plan_confirm: ios class" "FooTests" "${ios_plan[*]}"
expect "plan_confirm: all mapped" "1 1 1" "$confirm $unit_ok $ios_ok"

# Round trip through the real encoder (addt), then land's encoding (only_join: % -> %25, space -> %20).
addt_def=$(grep 'function addt' "$SCRIPT")
for name in 'com.x.queue.QueueTest.adds a song, then plays' \
  'com.x.queue.QueueTest.a & b' \
  'com.x.queue.QueueTest.50% off' \
  'com.x.queue.QueueTest.50%20off' \
  'com.x.queue.QueueTest.back\slash and \n' \
  'com.x.queue.QueueTest.100%25 & more'; do
  printed=$(printf '%s\n' "$name" | awk "$addt_def"' { addt("test:", $0) }')
  sent=$(printf '%s' "$printed" | awk '{ gsub(/%/, "%25"); gsub(/ /, "%20"); print }')
  confirm=0 unit_ok=1 ios_ok=1 unit_plan="" arch_plan=""
  LAND_MODE=confirm LAND_ONLY="$sent" plan_confirm
  expect "plan_confirm: round trip $name" "$(printf ':android:playback\t%s' "$name")" "$(printf '%s' "$unit_plan")"
done

confirm=0 unit_ok=1 ios_ok=1 unit_plan="" arch_plan="" ios_plan=()
LAND_MODE=confirm LAND_ONLY='test:com.x.GhostTest.nope ios-test:???' plan_confirm
expect "plan_confirm: unmapped names run their phases whole" "1 0 0" "$confirm $unit_ok $ios_ok"

confirm=0 unit_ok=1 ios_ok=1 unit_plan="" arch_plan="" ios_plan=()
LAND_MODE=batch LAND_ONLY='test:com.x.queue.QueueTest.a' plan_confirm
expect "plan_confirm: other modes do nothing" "0" "$confirm"

# The confirm rerun's Gradle calls, seen through stub runners in a throwaway tree.
eval "$(awk '/^(run_plan|unit_test|unit_tests)\(\) \{/{p=1} p{print} p&&/^\}/{p=0}' "$SCRIPT")"
. "${SCRIPT%/*}/lib/has-roborazzi.sh"
tree=$(mktemp -d)
mkdir -p "$tree/support/scripts" "$tree/android/shots" "$tree/android/plain"
echo 'plugins { alias(libs.plugins.roborazzi) }' >"$tree/android/shots/build.gradle.kts"
echo 'plugins { }' >"$tree/android/plain/build.gradle.kts"
for stub in unit-test remote-build.sh; do
  printf '#!/bin/sh\necho "%s $*"\n' "$stub" >"$tree/support/scripts/$stub"
  chmod +x "$tree/support/scripts/$stub"
done
confirm=1 unit_ok=1 unit_plan=$(printf ':android:plain\tcom.x.ATest.a\n:android:shots\tcom.x.ShotTest.board\n')$'\n'
expect "unit_tests: a Roborazzi module reruns in verify mode" \
  "$(printf 'unit-test :android:plain --tests com.x.ATest.a\nremote-build.sh -q :android:shots:verifyRoborazziDebug --tests com.x.ShotTest.board')" \
  "$(cd "$tree" && unit_tests)"
rm -rf "$tree"

eval "$(awk '/^failures\(\) \{/{p=1} p{print} p&&/^\}/{p=0}' "$SCRIPT")"
root=/nonexistent
log=$(mktemp)
cat >"$log" <<'EOF'
> Task :a:compileKotlin FAILED

* What went wrong:
Execution failed for task ':a:compileKotlin'.
> Compilation error. See log for more details
  at com.foo.Bar.baz(Bar.kt:12)
  Caused by: java.lang.IllegalStateException: boom
  at com.foo.Qux.run(Qux.java:7)

* Try:
> Run with --stacktrace option

* What went wrong:
A problem occurred configuring project ':b'.
> Caused by: java.io.IOException: 42 broken
  at com.foo.Baz.go(Baz.kt:3)

* Try:
> Run with --info option
EOF
expect "failures: one line per went-wrong block, no stack frames" \
  "$(printf 'gradle A problem occurred configuring project '"':b'"'.\ngradle Execution failed for task '"':a:compileKotlin'"'.')" \
  "$(failures "$log")"

cat >"$log" <<'EOF'
* What went wrong:
Execution failed for task ':a:compileKotlin'.
> Compilation error
  Caused by: java.lang.IllegalStateException: boom

* Try:
> Run with --stacktrace option

  com.x.FooTest > works FAILED
EOF
expect "failures: went-wrong block and a test failure give one line each" \
  "$(printf 'gradle Execution failed for task '"':a:compileKotlin'"'.\ntest:com.x.FooTest.works')" \
  "$(failures "$log")"
rm -f "$log"

# Phase marks under LAND_PHASES: every listed phase ends with one `== <phase>` or `== skip <phase>`.
eval "$(awk '/^(wanted|needed_by_wanted|mark|run_phase|skip_phase|skip_unreached|failures|last_marker)\(\) \{/{p=1} p{print} p&&/^\}/{p=0}' "$SCRIPT")"
phase_out=$(mktemp)
phase_case() { # phase_case LAND_PHASES: fresh state for one run of the phase functions
  [ -n "${artifacts:-}" ] && rm -rf "$artifacts"
  LAND_PHASES=$1 marked=" " failed=0 failed_phases=" "
  artifacts=$(mktemp -d)
  root=/nonexistent
  : >"$phase_out"
}

phase_case ""
skip_unreached >"$phase_out"
expect "LAND_PHASES unset: skip_unreached prints nothing" "" "$(cat "$phase_out")"

phase_case "ios-tests"
skip_unreached >"$phase_out"
expect "listed phase no run reached: skipped" "$(printf '\nverify: == skip ios-tests')" "$(cat "$phase_out")"
expect "listed phase no run reached: not a failure" "0" "$failed"

phase_case "ios-tests"
skip_phase ios-tests "no simulator" >"$phase_out"
skip_unreached >>"$phase_out"
expect "could not run: == phase and failure, never skip" \
  "$(printf '\nverify: == ios-tests\n\nverify: -- ios-tests failed: no simulator')" "$(cat "$phase_out")"
expect "could not run: stays a failure" "1" "$failed"

phase_case "compile-dependents"
run_phase compile-dependents true >"$phase_out" 2>/dev/null
skip_unreached >>"$phase_out"
expect "runs that find nothing to do still count as run" \
  "$(printf '\nverify: == compile-dependents')" "$(cat "$phase_out")"

phase_case "ios-tests"
run_phase ios-framework true >"$phase_out" 2>/dev/null
run_phase ios-tests true >>"$phase_out" 2>/dev/null
skip_unreached >>"$phase_out"
expect "passing prerequisite is silent; listed phase run counts as run" \
  "$(printf '\nverify: == ios-tests')" "$(cat "$phase_out")"

phase_case "ios-tests"
run_phase ios-framework false >"$phase_out" 2>/dev/null
expect "failing prerequisite is reported as a failure" "1" \
  "$(grep -c '^verify: -- ios-framework failed: exit 1' "$phase_out")"
expect "failing prerequisite is not marked as skipped" "0" "$(grep -c 'skip ios-framework' "$phase_out")"

phase_case "lint lint"
skip_unreached >"$phase_out"
expect "a name listed twice gets one line" "$(printf '\nverify: == skip lint')" "$(cat "$phase_out")"

[ -n "${artifacts:-}" ] && rm -rf "$artifacts"
rm -f "$phase_out"

[ "$fails" -eq 0 ] && echo "all passed" || { echo "$fails failed"; exit 1; }
