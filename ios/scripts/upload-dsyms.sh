#!/usr/bin/env bash
# Uploads S2's dSYMs to Sentry (org shuttle2, project s2-ios; #776) so crashes symbolicate. archive-and-upload.sh
# runs it after a successful archive; run it by hand for an archive or a build products folder:
#
#   ios/scripts/upload-dsyms.sh                                  # ios/build/S2.xcarchive
#   ios/scripts/upload-dsyms.sh path/to/S2.xcarchive
#   ios/scripts/upload-dsyms.sh ios/build/DerivedData/Build/Products/Release-iphoneos
#
# Shared.framework is static, so Kotlin/Native writes no dSYM of its own: its code links into S2's binary, and the
# archive's dsymutil folds Shared.o's debug info into S2.app.dSYM. A Shared.framework.dSYM is uploaded too if one is
# ever there.
#
# SENTRY_AUTH_TOKEN comes from the environment, else from the Keychain (`secret get shuttle2 SENTRY_AUTH_TOKEN`, the
# token release-android uses). It must be a shuttle2 org token: sentry-cli uses the org embedded in an org token over
# --org. Without sentry-cli or a token, or when the upload fails, it warns and exits 0: a missing upload never fails
# a release. Never prints the token.
set -euo pipefail

repo_root="$(cd "$(dirname "$0")/../.." && pwd)"
target="${1:-$repo_root/ios/build/S2.xcarchive}"
org=shuttle2
project=s2-ios

skip() {
  echo "==> dSYM upload skipped: $1"
  exit 0
}

[[ -e "$target" ]] || { echo "No archive or build products at $target" >&2; exit 2; }
# An archive keeps its dSYMs in dSYMs/; a build products folder keeps them next to the products
search="$target"
[[ -d "$target/dSYMs" ]] && search="$target/dSYMs"

dsyms=()
[[ -d "$search/S2.app.dSYM" ]] && dsyms+=("$search/S2.app.dSYM")
[[ -d "$search/Shared.framework.dSYM" ]] && dsyms+=("$search/Shared.framework.dSYM")
[[ ${#dsyms[@]} -gt 0 ]] || { echo "No S2.app.dSYM in $search: is DEBUG_INFORMATION_FORMAT dwarf-with-dsym?" >&2; exit 1; }

command -v sentry-cli >/dev/null 2>&1 || skip "sentry-cli not installed (brew install getsentry/tools/sentry-cli)"
token="${SENTRY_AUTH_TOKEN:-}"
if [[ -z "$token" ]] && command -v secret >/dev/null 2>&1; then
  token="$(secret get shuttle2 SENTRY_AUTH_TOKEN 2>/dev/null)" || token=""
fi
[[ -n "$token" ]] || skip "no SENTRY_AUTH_TOKEN in the environment or the Keychain (secret get shuttle2 SENTRY_AUTH_TOKEN)"

echo "==> Uploading ${dsyms[*]##*/} to Sentry $org/$project"
SENTRY_AUTH_TOKEN="$token" sentry-cli debug-files upload --org "$org" --project "$project" --type dsym "${dsyms[@]}" \
  || skip "sentry-cli failed (above); rerun ios/scripts/upload-dsyms.sh $target once it is fixed"
