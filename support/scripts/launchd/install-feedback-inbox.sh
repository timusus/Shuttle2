#!/usr/bin/env bash
# Install the daily feedback-inbox launchd agent for this user (09:17 local).
#
#   support/scripts/launchd/install-feedback-inbox.sh
#
# Fills the plist's __REPO__ with the main checkout (where the landed script lives, so a removed
# worktree cannot break it) and __HOME__, writes it to ~/Library/LaunchAgents and bootstraps it.
# Re-running replaces the loaded job.
set -euo pipefail

label=com.simplecity.music-feedback-inbox
here=$(cd "$(dirname "$0")" && pwd)
common=$(git -C "$here" rev-parse --path-format=absolute --git-common-dir)
repo=${common%/.git}
if [ ! -x "$repo/support/scripts/feedback-inbox" ]; then
  echo "not installed: $repo has no support/scripts/feedback-inbox yet; land it and update that checkout first" >&2
  exit 1
fi

dest="$HOME/Library/LaunchAgents/$label.plist"
mkdir -p "$HOME/Library/LaunchAgents" "$HOME/.local/state/shuttle2/feedback-inbox"

plist=$(<"$here/$label.plist")
plist=${plist//__REPO__/$repo}
plist=${plist//__HOME__/$HOME}
printf '%s\n' "$plist" > "$dest"
plutil -lint "$dest" >/dev/null

domain="gui/$(id -u)"
launchctl bootout "$domain/$label" 2>/dev/null || true
launchctl bootstrap "$domain" "$dest"
echo "installed $dest (runs $repo/support/scripts/feedback-inbox daily at 09:17)"
