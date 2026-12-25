#!/usr/bin/env bash
# Tests install-latest.sh against a throwaway origin, with xcrun, lease and install-device.sh stubbed.
set -euo pipefail

src="$(cd "$(dirname "$0")" && pwd)/install-latest.sh"
tmp="$(cd "$(mktemp -d)" && pwd -P)"
trap 'rm -rf "$tmp"' EXIT
device=00008140-000539602E90401C

mkdir -p "$tmp/bin"
cat > "$tmp/bin/xcrun" <<'STUB'
#!/bin/bash
[ "$*" = "devicectl list devices" ] || { echo "unexpected xcrun $*" >&2; exit 1; }
cat "$STUB_DIR/devices"
STUB
cat > "$tmp/bin/lease" <<'STUB'
#!/bin/bash
echo "$*" >> "$STUB_DIR/lease.calls"
while [ "$1" != -- ]; do shift; done
shift
exec "$@"
STUB
chmod +x "$tmp/bin/"*
export PATH="$tmp/bin:$PATH" STUB_DIR="$tmp"
export GIT_AUTHOR_NAME=t GIT_AUTHOR_EMAIL=t@example.com GIT_COMMITTER_NAME=t GIT_COMMITTER_EMAIL=t@example.com

seed="$tmp/seed"
mkdir -p "$seed/ios/scripts" "$seed/.claude/hooks"
cp "$src" "$seed/ios/scripts/"
cat > "$seed/ios/scripts/install-device.sh" <<'STUB'
#!/bin/bash
cd "$(dirname "$0")/../.."
echo "$(git rev-parse HEAD) $(cat version) launch=$LAUNCH $*" >> "$STUB_DIR/installs"
STUB
printf '#!/bin/bash\n' > "$seed/.claude/hooks/sync-worktree-secrets.sh"
chmod +x "$seed/ios/scripts/"* "$seed/.claude/hooks/"*
printf 'build/\n.claude/worktrees/\n' > "$seed/.gitignore"
echo 1 > "$seed/version"
git -C "$seed" init -q -b main
git -C "$seed" add -A
git -C "$seed" commit -q -m one
git clone -q --bare "$seed" "$tmp/origin.git"
git clone -q "$tmp/origin.git" "$tmp/repo"
worktree="$tmp/repo/.claude/worktrees/device-install"

release() {  # release <version>: moves origin/main without the checkout knowing
  echo "$1" > "$seed/version"
  git -C "$seed" commit -q -am "$1"
  git -C "$seed" push -q "$tmp/origin.git" main
}
run() { "$tmp/repo/ios/scripts/install-latest.sh" "$@" >"$tmp/out" 2>&1; }
check() {  # check <name> <want> <got>
  [ "$2" = "$3" ] || { echo "FAIL: $1 (got: $3, want: $2)"; cat "$tmp/out"; exit 1; }
  echo "ok: $1"
}
last() { tail -1 "$tmp/installs"; }

echo "iPhone   $device (UDID)   unavailable   iPhone 16" > "$tmp/devices"
rc=0; run || rc=$?
check "an unreachable phone fails" 1 "$rc"
check "an unreachable phone builds nothing" no "$([ -e "$tmp/installs" ] || [ -e "$worktree" ] && echo yes || echo no)"

echo "iPhone   $device (UDID)   available (paired)   iPhone 16" > "$tmp/devices"
release 2
run
check "installs the newest main from a checkout behind it" "$(git -C "$seed" rev-parse HEAD) 2 launch=0 $device" "$(last)"
check "leaves the checkout alone" 1 "$(cat "$tmp/repo/version")"
check "holds the device lease" 1 "$(grep -c -- '--class device ' "$tmp/lease.calls")"
check "locks the worktree" 1 "$(git -C "$tmp/repo" worktree list --porcelain | grep -c '^locked')"

mkdir "$worktree/build"; touch "$worktree/build/warm"
echo edited > "$worktree/version"
release 3
LAUNCH=1 run "$device" TEAM
check "moves the kept worktree to the newer main" "$(git -C "$seed" rev-parse HEAD) 3 launch=1 $device TEAM" "$(last)"
check "keeps build outputs" yes "$([ -e "$worktree/build/warm" ] && echo yes || echo no)"
