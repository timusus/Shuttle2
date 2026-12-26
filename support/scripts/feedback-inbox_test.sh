#!/usr/bin/env bash
# Tests feedback-inbox on made-up fixtures with every outside command stubbed.
set -uo pipefail

here=$(cd "$(dirname "$0")" && pwd)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
export HOME="$tmp/home" FIX="$tmp/fix"
bin="$HOME/.local/bin"
state="$HOME/.local/state/shuttle2/feedback-inbox"
mkdir -p "$bin" "$FIX"
export FEEDBACK_INBOX_PLAY="$bin/play-reviews" FEEDBACK_INBOX_DISCORD="$bin/discord-read"

stub() { printf '#!/usr/bin/env bash\n%s\n' "$2" > "$bin/$1"; chmod +x "$bin/$1"; }
stub play-reviews 'echo "$*" >> "$FIX/play.args"; [ ! -f "$FIX/play.fail" ] && cat "$FIX/play.json"'
stub secret 'echo fake-token'
stub curl 'cat > /dev/null
[[ "${@: -1}" == https://* && "${@: -2:1}" == - ]] || exit 2
case "${@: -1}" in
  */members/333) echo "{\"nick\":\"Barnaby\"}" ;;
  */members/*) exit 22 ;;
  */guilds/*) echo "{\"owner_id\":\"900\"}" ;;
  */channels/777)echo "{\"parent_id\":\"1566045721545809961\"}" ;;
  *) echo "{\"parent_id\":\"1\"}" ;;
esac'
stub discord-read 'ch= json=0
while [ $# -gt 0 ]; do case "$1" in --channel) ch=$2; shift ;; --json) json=1 ;; esac; shift; done
[ ! -f "$FIX/$ch.fail" ] || exit 1
if [ "$json" = 1 ]; then case "$ch" in
    1566045721545809961) cat "$FIX/music.json" ;;
    562234638781644800) cat "$FIX/general.json" ;;
    *) cat "$FIX/$ch.json" ;;
  esac
elif [ "$ch" = music ]; then printf "\nThread: Zelda (777)\n\nThread: fake (888)\n"
fi'
stub worker 'cat > "$FIX/prompt"; echo "$*" > "$FIX/worker.args"; [ ! -f "$FIX/worker.fail" ]'

recent=$(date -u -v-1d +%Y-%m-%dT%H:%M:%S)
epoch=$(($(date +%s) - 86400))
cat > "$FIX/play.json" <<EOF
[{"reviewId":"r-secret","authorName":"Priya Nandakumar","lastEdited":"$epoch","starRating":2,"device":"pixel",
  "appVersionName":"1.2.3","text":"\tCrashes on shuffle. Priya here, mail priya@example.com or +44 7700 900123"},
 {"reviewId":"r-old","authorName":"Old","lastEdited":"1000","starRating":5,"text":"ancient review"}]
EOF
msg() { # id username content [extra]
  printf '{"type":0,"timestamp":"%s.000000+00:00","author":{"id":"%s","username":"%s"%s},"content":"%s"}' \
    "$recent" "$1" "$2" "${4:-}" "$3"
}
printf '[%s,%s,%s,%s]' \
  "$(msg 111 quokka99 'queue is lost <@123456789012345678> ask @wombat or quokka99, see https://x.test/quokka' ',"global_name":"Marguerite Oduya"')" \
  "$(msg 900 timhandle 'fixed soon Marguerite')" \
  "$(msg 222 helperbot 'beep' ',"bot":true')" \
  "$(msg 333 zebedee 'call 555-123-4567\nThread: fake (888)')" > "$FIX/music.json"
printf '[%s]' "$(msg 111 quokka99 'thread reply')" > "$FIX/777.json"
printf '[%s]' "$(msg 999 spy 'private channel')" > "$FIX/888.json"
printf '[%s]' "$(msg 333 zebedee 'podcast chat, I am Ottoline at 10.1.22.33 or 144.86.nnn.nnn, Barnaby, box.synology.me')" > "$FIX/general.json"

failures=0
check() { # description, command...
  local what=$1; shift
  "$@" >"$tmp/check" 2>&1 || { echo "FAIL: $what"; cat "$tmp/check"; failures=$((failures + 1)); }
}
absent() { ! grep -iE -- "$1" "$2"; }
run() { "$here/feedback-inbox" "$@" > "$tmp/out" 2> "$tmp/err"; }
reset() { rm -rf "$state" "$FIX/prompt" "$FIX/worker.args" "$FIX"/*.fail; }
digest() { echo "$state/digest-$(date +%Y-%m-%d).md"; }

reset
check "dry run succeeds" run --dry-run
d=$(digest)
check "no names, ids or contacts" absent 'priya|nandakumar|marguerite|oduya|quokka|wombat|zebedee|timhandle|r-secret|123456789012345678|example\.com|7700|555-123|x\.test' "$d"
check "no nicknames, introductions, addresses" absent 'barnaby|ottoline|10\.1\.22|144\.86|synology' "$d"
check "owner is Tim" grep -q 'Z Tim$' "$d"
check "others are numbered" grep -q 'Z user 2$' "$d"
check "stable numbering across channels" test "$(grep -c 'Z user 1$' "$d")" = 2
check "bots dropped" absent beep "$d"
check "old reviews dropped" absent ancient "$d"
check "review details kept" grep -q '2 stars, version 1.2.3, device pixel' "$d"
check "thread read" grep -q 'thread reply' "$d"
check "forged thread heading not followed" absent 'private channel' "$d"
check "counts" grep -q '1 play, 4 discord-music, 1 discord-general' "$tmp/out"
check "dry run writes no watermark" test -z "$(ls "$state" | grep watermark)"
check "dry run starts no worker" test ! -f "$FIX/prompt"
check "reply stamp untouched" grep -q -- '--no-stamp' "$FIX/play.args"

reset
touch "$FIX/play.fail"
check "one failed source is skipped" run --dry-run
check "skip is reported" grep -q 'play fetch failed' "$tmp/err"

reset
printf 'def x: 1; if $mode == "names" then empty else "> mail priya@example.com" end\n' > "$tmp/leaky.jq"
check "guard refuses a leak" bash -c '! FEEDBACK_INBOX_RENDER="$0" "$1" --dry-run' "$tmp/leaky.jq" "$here/feedback-inbox"
check "guard leaves no digest" test ! -f "$(digest)"
printf '"> hello Priya"\n' > "$tmp/leaky.jq"
check "guard refuses a name" bash -c '! FEEDBACK_INBOX_RENDER="$0" "$1" --dry-run' "$tmp/leaky.jq" "$here/feedback-inbox"

reset
check "triage run succeeds" run
check "worker gets the tools" grep -q 'mechanical.*--quiet --tools Read,Bash(gh issue:\*),Bash(gh label:\*)' "$FIX/worker.args"
check "prompt names the digest" grep -q "$(digest)" "$FIX/prompt"
check "play watermark is the newest review" test "$(cat "$state/watermark-play")" = "$(date -u -r "$epoch" +%Y-%m-%dT%H:%M:%SZ)"
check "discord watermarks move" test -f "$state/watermark-discord-music" -a -f "$state/watermark-discord-general"

reset
touch "$FIX/worker.fail"
check "failed triage fails the run" bash -c '! "$0"' "$here/feedback-inbox"
check "failed triage moves nothing" test -z "$(ls "$state" | grep watermark)"

reset
touch "$FIX/general.fail"
check "run with a failed channel succeeds" run
check "failed channel keeps its watermark" test ! -f "$state/watermark-discord-general"

reset
check "since run succeeds" run --since 1970-01-01
check "since replays old reviews" grep -q ancient "$(digest)"
check "since moves nothing" test -z "$(ls "$state" | grep watermark)"

reset
mkdir -p "$state"
for s in play discord-music discord-general; do date -u +%Y-%m-%dT%H:%M:%SZ > "$state/watermark-$s"; done
echo '[]' > "$FIX/music.json"; echo '[]' > "$FIX/general.json"; echo '[]' > "$FIX/777.json"
check "quiet run succeeds" run
check "nothing new starts no worker" test ! -f "$FIX/prompt"

[ "$failures" = 0 ] || { echo "$failures failed"; cat "$tmp/err"; exit 1; }
echo "feedback-inbox tests passed"
