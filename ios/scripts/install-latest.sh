#!/usr/bin/env bash
# Build the newest origin/main and install it on the test iPhone now, whatever this checkout holds. Landing
# never installs on the phone; this is the way to update it.
#
# usage: ios/scripts/install-latest.sh [DEVICE_ID] [TEAM_ID]     (as install-device.sh, which does the build)
#
# env: CONFIGURATION as install-device.sh; LAUNCH=1 also opens the app (default 0).
#
# Builds in its own locked, detached worktree, .claude/worktrees/device-install, whose build outputs are kept
# so the next run starts warm. Tracked changes in it are discarded: nothing but this script should write there.
# Exits 1 before building when the phone is not reachable.
set -euo pipefail

SELF="$(cd "$(dirname "$0")" && pwd)/$(basename "$0")"
case "${1:-}" in -h|--help) sed -n '2,/^set -/p' "$SELF" | sed '$d; s/^# \{0,1\}//'; exit 0 ;; esac
cd "$(dirname "$SELF")/../.."

DEVICE="${1:-00008140-000539602E90401C}"

# The leading space keeps "unavailable" and "disconnected" from matching.
devices="$(xcrun devicectl list devices 2>/dev/null || true)"
grep -Eq "$DEVICE.* (available|connected)" <<<"$devices" \
  || { echo "install-latest: $DEVICE is not reachable: unlock it, on USB or the same Wi-Fi as this Mac" >&2; exit 1; }

# One run at a time: the worktree belongs to the run holding this lease (`device` has two slots). --light, so
# the build leases inside still queue; LEASE_HELD from a caller would skip this one.
if [ -z "${S2_INSTALL_LATEST_HELD:-}" ]; then
  export S2_INSTALL_LATEST_HELD=1
  exec env -u LEASE_HELD lease --light --class s2-device-install -- "$SELF" "$@"
fi

git fetch -q origin main
sha="$(git rev-parse origin/main)"
worktree="$(dirname "$(git rev-parse --path-format=absolute --git-common-dir)")/.claude/worktrees/device-install"

if [ "$(git -C "$worktree" rev-parse --show-toplevel 2>/dev/null)" = "$worktree" ]; then
  git -C "$worktree" reset -q --hard
  git -C "$worktree" checkout -q --detach "$sha"
else
  git worktree add -q --detach "$worktree" "$sha" || {
    echo "install-latest: could not create the worktree; clear it (and any directory left there), then run this again:" >&2
    echo "  git worktree unlock '$worktree'; git worktree remove --force --force '$worktree'; git worktree prune" >&2
    exit 1
  }
  git worktree lock --reason "reused by ios/scripts/install-latest.sh" "$worktree"
fi
# Gitignored machine-local config, copied afresh: the hook keeps an existing copy, whose keys may be out of date.
rm -f "$worktree/local.properties"
(cd "$worktree" && .claude/hooks/sync-worktree-secrets.sh)

echo "==> Installing $(git log -1 --format='%h %s' "$sha")"
LAUNCH="${LAUNCH:-0}" lease --light --class device -- "$worktree/ios/scripts/install-device.sh" "$DEVICE" ${2:+"$2"}
echo "==> $DEVICE now has origin/main at $(git rev-parse --short "$sha")"
