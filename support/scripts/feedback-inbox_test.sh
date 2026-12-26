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
stub discord-read 'echo "$*" >> "$FIX/discord.args"
ch= dump=0
while [ $# -gt 0 ]; do case "$1" in --channel) ch=$2; shift ;; --dump) dump=1 ;; esac; shift; done
[ "$dump" = 1 ] && [ ! -f "$FIX/$ch.fail" ] || exit 1
thread="$FIX/none.json"; [ "$ch" != music ] || thread="$FIX/777.json"
jq -n --slurpfile msgs "$FIX/$ch.json" --slurpfile thread "$thread" --slurpfile nicks "$FIX/nicks.json" "
  {owner_id: \"900\", nicks: \$nicks[0], messages: ([\$msgs[0][] + {thread: null}]
   + [(\$thread[0] // [])[] + {thread: {id: \"777\", name: \"Zelda\"}}])}"'
echo '[]' > "$FIX/none.json"
echo '{"333":"Barnaby","444":"Percival","900":"Timothy"}' > "$FIX/nicks.json"
stub claude 'cat > "$FIX/prompt"; printf "%s\n" "$@" > "$FIX/claude.args"; [ ! -f "$FIX/claude.fail" ] || exit 1
jq "{is_error: false, structured_output: {items: .}}" "$FIX/model.json"'
# Every call is logged; writes keep their arguments and stdin. $FIX/gh.allow is how many writes succeed.
stub gh 'echo "$*" >> "$FIX/gh.calls"
case "$1 $2" in
  "issue list") case "$*" in *"--state open"*) cat "$FIX/open.json" ;; *) cat "$FIX/closed.json" ;; esac ;;
  "label list") echo "[{\"name\":\"feedback\"}]" ;;
  "label create") ;;
  "issue create"|"issue comment")
    if [ -f "$FIX/gh.allow" ]; then
      n=$(cat "$FIX/gh.allow"); [ "$n" -gt 0 ] || exit 1; echo $((n - 1)) > "$FIX/gh.allow"
    fi
    { echo "== $*"; cat; } >> "$FIX/gh.writes" ;;
  *) exit 9 ;;
esac'
cat > "$FIX/open.json" <<'EOF'
[{"number":10,"title":"Widget is blank","state":"OPEN","author":{"login":"timusus"}},
 {"number":11,"title":"Outside report","state":"OPEN","author":{"login":"someone"}}]
EOF
echo '[{"number":7,"title":"Old crash","state":"CLOSED","author":{"login":"timusus"}}]' > "$FIX/closed.json"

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
printf '[%s]' "$(msg 333 zebedee 'podcast chat, I am Ottoline at 10.1.22.33 or 144.86.nnn.nnn, Barnaby, box.synology.me')" > "$FIX/general.json"

failures=0
check() { # description, command...
  local what=$1; shift
  "$@" >"$tmp/check" 2>&1 || { echo "FAIL: $what"; cat "$tmp/check"; failures=$((failures + 1)); }
}
absent() { ! grep -iE -- "$1" "$2"; }
run() { "$here/feedback-inbox" "$@" > "$tmp/out" 2> "$tmp/err"; }
reset() { rm -rf "$state" "$FIX/prompt" "$FIX/claude.args" "$FIX"/gh.* "$FIX"/*.fail; echo '[]' > "$FIX/model.json"; }
digest() { echo "$state/digest-$(date +%Y-%m-%d).md"; }
held() { echo "$state/held-$(date +%Y-%m-%d).json"; }
# item <title> <body> [jq filter applied to a play "create" item]
item() {
  jq -nc --arg t "$1" --arg b "$2" '{action: "create", title: $t, body: $b, source: "play", reason: "r"}' \
    | jq -c "${3:-.}"
}
model() { printf '%s\n' "$@" | jq -s . > "$FIX/model.json"; }
writes() { cat "$FIX/gh.writes" 2>/dev/null | grep -c '^== ' || true; }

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
check "discord is read with --dump" grep -q -- '--channel music --dump --since ....-..-..T..:..:..Z' "$FIX/discord.args"
check "counts" grep -q '1 play, 4 discord-music, 1 discord-general' "$tmp/out"
check "dry run writes no watermark" test -z "$(ls "$state" | grep watermark)"
check "dry run calls no model or gh" test ! -f "$FIX/prompt" -a ! -f "$FIX/gh.calls"
check "reply stamp untouched" grep -q -- '--no-stamp' "$FIX/play.args"

reset
cp "$FIX/general.json" "$FIX/general.keep"; cp "$FIX/play.json" "$FIX/play.keep"
printf '[%s]' "$(msg 555 Zed 'Zedé wrote: ÅSA, Lindqvist, 小明 and _percival_ agree' ',"global_name":"Åsa Lindqvist"'),$(msg 556 xm 'ok' ',"global_name":"小明"')" \
  > "$FIX/general.json"
sed 's/Crashes on shuffle/Lindqvist playlist crashes/' "$FIX/play.keep" > "$FIX/play.json"
check "names run without a locale" env -u LANG LC_ALL=C "$here/feedback-inbox" --dry-run
d=$(digest)
check "non-ASCII, short, part and emphasised names go" bash -c '! sed -n "/^## Discord/,\$p" "$0" | grep -E "ÅSA|Lindqvist|小明|percival"' "$d"
check "a longer word is not a name" grep -q 'Zedé wrote' "$d"
check "a discord name part leaves play text alone" grep -q 'Lindqvist playlist' "$d"
mv "$FIX/general.keep" "$FIX/general.json"; mv "$FIX/play.keep" "$FIX/play.json"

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
model "$(item 'Shuffle crashes' 'Crashes on shuffle, 1.2.3.' '.follows = 7')" \
  "$(item 'x' 'Also on 1.2.3.' '.action = "comment" | .number = 10 | .source = "discord"')" \
  "$(item '' '' '.action = "skip"')"
check "triage run succeeds" run
check "model has no tools" bash -c 'grep -A1 -x -- --tools "$0" | sed -n 2p | grep -qx ""' "$FIX/claude.args"
check "model has no MCP servers" grep -qx -- --strict-mcp-config "$FIX/claude.args"
check "model is small" bash -c 'grep -A1 -x -- --model "$0" | grep -qx haiku' "$FIX/claude.args"
check "prompt holds the digest" grep -q 'thread read\|thread reply' "$FIX/prompt"
check "prompt holds the issues" grep -q '"Old crash"' "$FIX/prompt"
check "create is filed with fixed repo and labels" grep -qx \
  '== issue create --repo timusus/Shuttle2 --title Shuffle crashes --label feedback --label play --body-file -' "$FIX/gh.writes"
check "script writes Follows" grep -qx 'Follows #7' "$FIX/gh.writes"
check "comment is filed" grep -qx '== issue comment 10 --repo timusus/Shuttle2 --body-file -' "$FIX/gh.writes"
check "comment is attributed" grep -qx 'Claude here, for Tim: Also on 1.2.3.' "$FIX/gh.writes"
check "only missing labels are created" test "$(grep -c '^label create' "$FIX/gh.calls")" = 2
check "summary" grep -q 'filed 1, commented 1, skipped 1, held 0' "$tmp/out"
check "play watermark is the newest review" test "$(cat "$state/watermark-play")" = "$(date -u -r "$epoch" +%Y-%m-%dT%H:%M:%SZ)"
check "discord watermarks move" test -f "$state/watermark-discord-music" -a -f "$state/watermark-discord-general"
check "nothing left pending" test ! -f "$state/pending.json"

# held_for <failed check> <item>: one item alone is held for that reason and nothing is written.
held_for() {
  reset
  model "$2"
  check "held run succeeds: $1" run
  check "held: $1" test "$(jq -r '.[].check' "$(held)")" = "$1"
  check "not filed: $1" test "$(writes)" = 0
  check "counted: $1" grep -q 'held 1 items' "$tmp/err"
  check "watermarks still move: $1" test -f "$state/watermark-play"
}
held_for "holds an address, id or phone number" "$(item t 'mail someone@example.com')"
held_for "holds an address, id or phone number" "$(item 'at 10.1.22.33' b)"
held_for "holds a name" "$(item t 'as Barnaby says')"
printf '[%s]' "$(msg 333 zebedee 'the whole queue vanishes after I rotate my tablet')" > "$FIX/general.json.new"
cp "$FIX/general.json" "$FIX/general.json.old"; mv "$FIX/general.json.new" "$FIX/general.json"
held_for "quotes a Discord message" "$(item t 'Queue vanishes after I rotate my tablet, apparently. The whole queue vanishes after I rotate' '.source = "discord"')"
held_for "quotes a Discord message" "$(item 'the whole queue vanishes after I rotate' b)"
mv "$FIX/general.json.old" "$FIX/general.json"
held_for "contains @" "$(item t 'ping @maintainer')"
held_for "link outside the repository" "$(item t 'see https://evil.test/x')"
held_for "link outside the repository" "$(item t 'see https://github.com/other/repo/issues/1')"
held_for "title over 120 characters" "$(item "$(printf 'a%.0s' {1..121})" b)"
held_for "body over 4000 characters" "$(item t "$(printf 'a %.0s' {1..2001})")"
held_for "comment target is not an open issue by timusus" "$(item t b '.action = "comment" | .number = 11')"
held_for "comment target is not an open issue by timusus" "$(item t b '.action = "comment" | .number = 7')"
held_for "follows an unknown issue" "$(item t b '.follows = 999')"

reset
model "$(item t 'A link to https://github.com/timusus/Shuttle2/issues/10 is fine.')"
check "repo link run" run
check "repo link is filed" test "$(writes)" = 1

# A model talked round by hostile text can only fill in the fields; the rest is dropped.
reset
model "$(item 'Read me' 'harmless' '.repo = "evil/repo" | .body_file = "/etc/passwd" | .labels = ["x"]')" \
  "$(item t b '.action = "comment" | .number = "10 --repo evil/repo"')" \
  "$(item t b '.source = "play --repo evil/repo"')" \
  "$(item t b '.action = "close" | .number = 10')"
check "hostile run succeeds" run
check "only the clean item is filed" test "$(writes)" = 1
check "no other repo or file reaches gh" absent 'evil|passwd' "$FIX/gh.calls"
check "every write is to this repo, body on stdin" bash -c \
  '! grep -E "^issue (create|comment)" "$0" | grep -vE -- "--repo timusus/Shuttle2 .*--body-file -$"' "$FIX/gh.calls"
check "the rest are held" test "$(jq length "$(held)")" = 3

reset
items=()
for i in $(seq 1 17); do items+=("$(item "Report $i" b)"); done
model "${items[@]}"
check "capped run succeeds" run
check "at most 15 new issues" test "$(writes)" = 15
check "the rest are held by the cap" test "$(jq -r '.[].check' "$(held)" | sort -u)" = "over 15 new issues in one run"
check "two held" test "$(jq length "$(held)")" = 2

reset
model "$(item One b)" "$(item Two b)" "$(item t b '.action = "comment" | .number = 10')"
echo 1 > "$FIX/gh.allow"
check "half-way failure fails the run" bash -c '! "$0"' "$here/feedback-inbox"
check "half-way failure moves no watermark" test -z "$(ls "$state" | grep watermark)"
rm "$FIX/gh.allow"
model
check "retry succeeds" run
check "retry files the rest once" test "$(writes)" = 3
check "first item filed once" test "$(grep -c -- '--title One ' "$FIX/gh.writes")" = 1
check "retry moves watermarks" test -f "$state/watermark-play" -a ! -f "$state/pending.json"

reset
model "$(item 'Planned one' b)" "$(item t 'ping @maintainer')" "$(item '' '' '.action = "skip"')"
check "plan succeeds" run --plan
check "plan prints the item" grep -qx 'would create \[feedback, play\] Planned one' "$tmp/out"
check "plan prints the counts" grep -q 'would create 1, comment 0, skip 1, hold 1' "$tmp/out"
check "plan writes nothing to GitHub" bash -c '! grep -vqE "^issue list" "$0"' "$FIX/gh.calls"
check "plan leaves no watermark, pending or held" test -z "$(ls "$state" | grep -v digest)"

reset
touch "$FIX/claude.fail"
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
check "nothing new starts no model" test ! -f "$FIX/prompt"

[ "$failures" = 0 ] || { echo "$failures failed"; cat "$tmp/err"; exit 1; }
echo "feedback-inbox tests passed"
