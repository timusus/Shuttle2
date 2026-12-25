#!/usr/bin/env bash
# Dry-run checks of which tests unit-test picks for a list of changed files. Runs no Gradle.
set -uo pipefail
cd "$(dirname "$0")/../.." || exit 1
tmp=$(mktemp -d "${TMPDIR:-/tmp}/unit-test-changed_test.XXXXXX")
trap 'rm -rf "$tmp"' EXIT
fails=0

listing=android/app/src/main/play/listings/en-US/title.txt
strings=android/app/src/main/res/values/strings.xml

# picks NAME MODE WANTED FILE...: the dry run's output must contain WANTED.
picks() {
  local name=$1 mode=$2 wanted=$3 out
  shift 3
  printf '%s\n' "$@" > "$tmp/files"
  out=$(UNIT_TEST_CHANGED_FILES="$tmp/files" support/scripts/unit-test "$mode" --base HEAD --dry-run 2>&1)
  if grep -qF -- "$wanted" <<< "$out"; then
    echo "ok   $name"
  else
    echo "FAIL $name: no '$wanted' in:"
    printf '%s\n' "$out"
    fails=1
  fi
}

for mode in --changed --changed-tests; do
  picks "$mode: Play listing text runs nothing" "$mode" "nothing to run" "$listing"
  picks "$mode: a resource beside it still runs the app" "$mode" ":android:app:testDebugUnitTest" "$listing" "$strings"
done

[ "$fails" = 0 ] && echo "all passed"
exit "$fails"
