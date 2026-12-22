#!/usr/bin/env bash
# Tests full-verify-catchup against a throwaway repo, with detach and full-verify.sh stubbed.
set -euo pipefail

src="$(cd "$(dirname "$0")" && pwd)/full-verify-catchup"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

mkdir -p "$tmp/bin" "$tmp/repo/support/scripts"
cat > "$tmp/bin/detach" <<'EOF'
#!/bin/bash
if [ "$1" = status ]; then
  [ -e "$STUB/fv-running" ] && echo "running"
  exit 0
fi
echo "$*" >> "$STUB/detach.calls"
EOF
chmod +x "$tmp/bin/detach"
export PATH="$tmp/bin:$PATH" STUB="$tmp"

repo="$tmp/repo"
cp "$src" "$repo/support/scripts/full-verify-catchup"
# Stand-in for `full-verify.sh --status`: the watermark sha and commit count are read from the repo.
cat > "$repo/support/scripts/full-verify.sh" <<'EOF'
#!/bin/bash
w=$(cat "$(git rev-parse --git-common-dir)/wm")
echo "watermark: $(git rev-parse --short "$w")  subject"
echo "commits on origin/main since: $(git rev-list --count "$w..origin/main")"
EOF
chmod +x "$repo/support/scripts/"*
git -C "$repo" init -q -b main
git -C "$repo" config user.email t@example.com
git -C "$repo" config user.name t

commit() {  # commit <date>
  GIT_AUTHOR_DATE="$1" GIT_COMMITTER_DATE="$1" git -C "$repo" commit -q --allow-empty -m c
}
now=$(date +%s)
commit "$now"
git -C "$repo" rev-parse HEAD > "$repo/.git/wm"
export FULL_VERIFY_CATCHUP_STAMP="$tmp/stamp"

check() {  # check <name> <expected detach call count>
  local calls=0
  [ ! -e "$tmp/detach.calls" ] || calls=$(wc -l < "$tmp/detach.calls" | tr -d ' ')
  [ "$calls" = "$2" ] || { echo "FAIL: $1 (detach calls: $calls, want $2)"; exit 1; }
  echo "ok: $1"
}
run() { "$repo/support/scripts/full-verify-catchup" >/dev/null; }

# 14 recent commits: under both thresholds.
for _ in $(seq 14); do commit "$now"; done
git -C "$repo" update-ref refs/remotes/origin/main HEAD
run; check "under both thresholds does nothing" 0

# 15th commit.
commit "$now"
git -C "$repo" update-ref refs/remotes/origin/main HEAD
touch "$tmp/fv-running"
run; check "already running does nothing" 0
rm "$tmp/fv-running"
run; check "15 commits starts" 1
run; check "recent catch-up is not started twice" 1

# One old commit past the watermark: age threshold.
rm "$tmp/stamp" "$tmp/detach.calls"
git -C "$repo" reset -q --hard "$(cat "$repo/.git/wm")"
commit "$((now - 13 * 3600))"
git -C "$repo" update-ref refs/remotes/origin/main HEAD
run; check "12 h starts" 1
