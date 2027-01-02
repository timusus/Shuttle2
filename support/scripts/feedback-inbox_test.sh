#!/usr/bin/env bash
# Tests feedback-inbox on made-up fixtures with every outside command stubbed. Each t_* function is a group with
# its own HOME; groups run a few at a time. Name groups to run only those: feedback-inbox_test.sh t_retry t_lock
# shellcheck disable=SC2010,SC2016 # File names are the script's own, and stub bodies expand later.
set -uo pipefail

here=$(cd "$(dirname "$0")" && pwd)
root=$(mktemp -d)
trap 'rm -rf "$root"' EXIT
real_timeout=$(command -v timeout)
unset CLAUDE_CODE_OAUTH_TOKEN

stub() { printf '#!/usr/bin/env bash\n%s\n' "$2" > "$bin/$1"; chmod +x "$bin/$1"; }

setup() { # group
tmp="$root/$1"
export HOME="$tmp/home" FIX="$tmp/fix"
bin="$HOME/.local/bin"
state="$HOME/.local/state/shuttle2/feedback-inbox"
mkdir -p "$bin" "$FIX"
export FEEDBACK_INBOX_PLAY="$bin/play-reviews" FEEDBACK_INBOX_DISCORD="$bin/discord-read" FEEDBACK_INBOX_HOUSTON="$bin/houston"
stub houston 'printf "%s\n" "$@" >> "$FIX/houston.args"; [ ! -f "$FIX/houston.fail" ]'
stub secret 'echo "$*" >> "$FIX/secret.args"; [ ! -f "$FIX/secret.fail" ] && echo invented-login'
stub timeout 'echo "$1 $2 $3" >> "$FIX/timeout.calls"; exec '"$real_timeout"' "$@"'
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
# Entries no item names are added to the first skip, unless $FIX/nofill says to leave them out.
stub claude 'cat > "$FIX/prompt"; printf "%s\n" "$@" > "$FIX/claude.args"; [ ! -f "$FIX/claude.fail" ] || exit 1
echo "${CLAUDE_CODE_OAUTH_TOKEN:-}" > "$FIX/claude.token"
[ ! -f "$FIX/meanwhile" ] || bash "$FIX/meanwhile" > "$FIX/meanwhile.log" 2>&1
err=false; [ ! -f "$FIX/error.fail" ] || err=true
refs=$(grep -oE "^(### Play review p|m)[0-9]+[, ]" "$FIX/prompt" | grep -oE "[pm][0-9]+" | jq -Rn "[inputs]")
[ ! -f "$FIX/nofill" ] || refs="[]"
jq --argjson refs "$refs" "($refs - [.[].reports? | arrays[]]) as \$left
  | if length == 0 or \$left == [] then .
    elif any(.[]; .action == \"skip\") then ([.[].action] | index(\"skip\")) as \$i | .[\$i].reports += \$left
    else . + [{action: \"skip\", reason: \"rest\", reports: \$left}] end
  | {is_error: $err, structured_output: {items: .}}" "$FIX/model.json"'
# Every call is logged; writes keep their arguments and stdin. $FIX/gh.allow is how many writes succeed.
stub gh 'echo "$*" >> "$FIX/gh.calls"
case "$1 $2" in
  "issue list") case "$*" in *"--state open"*) cat "$FIX/open.json" ;; *) cat "$FIX/closed.json" ;; esac ;;
  "label list") echo "[{\"name\":\"feedback\"}]" ;;
  "label create") ;;
  "issue view") [ ! -f "$FIX/view.fail" ] && cat "$FIX/comments.json" ;;
  "issue create"|"issue comment")
    if [ -f "$FIX/gh.allow" ]; then
      n=$(cat "$FIX/gh.allow"); [ "$n" -gt 0 ] || exit 1; echo $((n - 1)) > "$FIX/gh.allow"
    fi
    { echo "== $*"; cat; } >> "$FIX/gh.writes"
    [ -f "$FIX/gh.mute" ] || echo "https://github.com/timusus/Shuttle2/issues/$((100 + $(grep -c "^== " "$FIX/gh.writes")))" ;;
  *) exit 9 ;;
esac'
old=2000-01-01T00:00:00Z future=2099-01-01T00:00:00Z
issue() { # number title state author createdAt closedAt
  jq -nc --argjson n "$1" --arg t "$2" --arg s "$3" --arg a "$4" --arg c "$5" --arg x "${6:-}" \
    '{number: $n, title: $t, state: $s, author: {login: $a}, createdAt: $c, closedAt: (if $x == "" then null else $x end)}'
}
{ issue 10 'Widget is blank' OPEN timusus $old; issue 11 'Outside report' OPEN someone $old
  issue 12 'Filed since' OPEN timusus $future; } | jq -s . > "$FIX/open.json"
{ issue 7 'Old crash' CLOSED timusus $old $old; issue 8 'Fixed since' CLOSED timusus $old $future; } \
  | jq -s . > "$FIX/closed.json"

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
}

failures=0
check() { # description, command...
  local what=$1; shift
  "$@" >"$tmp/check" 2>&1 || { echo "FAIL: $what"; cat "$tmp/check"; failures=$((failures + 1)); }
}
absent() { ! grep -iE -- "$1" "$2"; }
run() { "$here/feedback-inbox" "$@" > "$tmp/out" 2> "$tmp/err"; }
fails() { ! run "$@"; }
skipped_item='{"action":"skip","reason":"chat"}'
reset() {
  rm -rf "$state" "$FIX/prompt" "$FIX/claude.args" "$FIX"/gh.* "$FIX"/*.fail "$FIX/nofill" "$FIX"/{houston,secret}.args "$FIX/timeout.calls"
  echo "[$skipped_item]" > "$FIX/model.json"
  echo '{"comments":[]}' > "$FIX/comments.json"
}
digest() { echo "$state/digest-$(date +%Y-%m-%d).md"; }
held() { echo "$state/held-$(date +%Y-%m-%d).json"; }
# item <title> <body> [jq filter applied to a play "create" item]
item() {
  jq -nc --arg t "$1" --arg b "$2" '{action: "create", title: $t, body: $b, source: "play", reports: ["p1"], reason: "r"}' \
    | jq -c "${3:-.}"
}
model() { printf '%s\n' "$@" | jq -s . > "$FIX/model.json"; }
writes() { cat "$FIX/gh.writes" 2>/dev/null | grep -c '^== ' || true; }

t_digest() {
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
check "a dry run with a failed source fails" fails --dry-run
check "the other sources are still read" grep -q '0 play, 4 discord-music' "$tmp/out"
check "skip is reported" grep -q 'play fetch failed' "$tmp/err"
check "the failed source is named at the end" bash -c 'tail -1 "$0" | grep -q "could not read play"' "$tmp/err"
check "a dry run sends no notification" test ! -f "$FIX/houston.args"
}

t_drops() {
reset
cat > "$tmp/leaky.jq" <<'EOF'
[ {ref: "m1", text: "m1\n> mail priya@example.com"}, {ref: "m2", text: "m2\n> hello Barnaby"}, {ref: "m3", text: "m3\n> all fine"} ]
| map(. + {source: "discord", channel: "music", group: 1, heading: "### #music", ts: "2026-01-01T00:00:00Z"})
EOF
check "a leaking entry does not stop the run" env FEEDBACK_INBOX_RENDER="$tmp/leaky.jq" "$here/feedback-inbox" --dry-run
check "leaking entries are left out" bash -c 'grep -q "all fine" "$0" && ! grep -iqE "priya|barnaby" "$0"' "$(digest)"
reset
cp "$FIX/play.json" "$FIX/play.keep"
jq '.[0].device = "10.0.0.1"' "$FIX/play.keep" > "$FIX/play.json"
check "an entry the redactor misses is dropped" run
check "the drop is counted" grep -q 'dropped 1,' "$tmp/out"
check "the drop is logged by ref, source and time" grep -qE 'dropped p1 \(play, 20[0-9T:-]+Z\)' "$tmp/err"
check "the log holds no text" absent 'crashes on shuffle|10\.0\.0\.1' "$tmp/err"
check "the dropped entry is not sent" absent '10\.0\.0\.1|### Play review' "$FIX/prompt"
check "watermarks pass a dropped entry" test -f "$state/watermark-play" -a -f "$state/watermark-discord-music"
mv "$FIX/play.keep" "$FIX/play.json"

reset
cp "$FIX/general.json" "$FIX/general.keep"
printf '[%s,%s]' "$(msg 555 dots 'see <#!5> and <#&123> here' ',"global_name":"..."')" "$(msg 556 xm 'it stops....... then')" \
  > "$FIX/general.json"
check "odd mentions and punctuation names run" run --dry-run
d=$(digest)
check "channel mentions of every form go" bash -c 'grep -q "see .redacted. and .redacted. here" "$0"' "$d"
check "a punctuation name matches nothing" grep -q 'it stops\.\.\.\.\.\.\. then' "$d"
check "nothing dropped for them" grep -q 'dropped 0,' "$tmp/out"

printf '[%s,%s,%s,%s]' "$(msg 601 john_smith 'x' ',"global_name":"JS"')" "$(msg 602 kate.jones99 'x')" \
  "$(msg 603 mary-ann 'x')" "$(msg 604 js 'John Smith, smith, Kate Jones, Mary and the 1999 music')" > "$FIX/general.json"
reset
check "joined names run" run --dry-run
check "parts of joined names go" absent 'john|smith|kate|jones|mary' "$(digest)"
check "numbers and ordinary words stay" grep -q 'the 1999 music' "$(digest)"
model "$(item t 'Smith reports it' '.source = "discord" | .reports = ["m1"]')"
check "parts of joined names hold output" bash -c '! "$0"' "$here/feedback-inbox"
check "held for the part" test "$(jq -r '.[].check' "$(held)")" = "holds a name"
mv "$FIX/general.keep" "$FIX/general.json"

# The oldest entries fill the cap, and the watermarks stop where the rest begin.
reset
cp "$FIX/general.json" "$FIX/general.keep"
at() { msg 333 zebedee "$2" | sed "s/$recent/$1/"; }
printf '[%s,%s]' "$(at 2026-01-02T00:00:00 "$(printf '語%.0s' {1..300})")" \
  "$(at 2026-01-03T00:00:00 "$(printf '語%.0s' {1..300})")" > "$FIX/general.json"
check "capped digest runs" env FEEDBACK_INBOX_MAX_BYTES=1500 "$here/feedback-inbox"
check "the digest is within the cap in bytes" test "$(wc -c < "$(digest)")" -le 1500
check "the oldest entry is sent" grep -q '2026-01-02' "$(digest)"
check "the watermark stops at what was not sent" test "$(cat "$state/watermark-discord-general")" = 2026-01-03T00:00:00Z
check "a channel with nothing sent keeps its place" test "$(cat "$state/watermark-discord-music")" = "${recent}Z"
mv "$FIX/general.keep" "$FIX/general.json"
}

t_triage() {
# A failed jq (a full disk) must not empty the pending file.
reset
real_jq=$(command -v jq)
stub jq 'if [ -f "$FIX/jq.fail" ]; then case "$*" in *".done = true"*) exit 1 ;; esac; fi
exec '"$real_jq"' "$@"'
model "$(item One b)"
touch "$FIX/jq.fail"
check "failed pending write fails the run" bash -c '! "$0"' "$here/feedback-inbox"
check "pending survives" test -s "$state/pending.json"
check "watermarks stay" test -z "$(ls "$state" | grep watermark)"
rm "$bin/jq"

reset
model "$(item 'Shuffle crashes' 'Crashes on shuffle, 1.2.3.' '.follows = 7')" \
  "$(item 'x' 'Also on 1.2.3.' '.action = "comment" | .number = 10 | .reports = ["m1"] | del(.source)')" \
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
check "comment carries no prefix" grep -qx 'Also on 1.2.3.' "$FIX/gh.writes"
check "model sees issue dates" grep -q '"createdAt":.*"closedAt":' "$FIX/prompt"
check "model sees entry refs" grep -q '^### Play review p1,' "$FIX/prompt"
check "model has safe mode" grep -qx -- --safe-mode "$FIX/claude.args"
check "model has no slash commands" grep -qx -- --disable-slash-commands "$FIX/claude.args"
fence=$(grep -o '^<digest-.*>' "$FIX/prompt")
reset
check "second triage run succeeds" run
check "the fence is random" test -n "$fence" -a "$fence" != "$(grep -o '^<digest-.*>' "$FIX/prompt")"
check "skips are saved with a reason" test "$(jq -r .why "$state/skipped-$(date +%Y-%m-%d).jsonl")" = chat
reset
model "$(item 'Shuffle crashes' 'Crashes on shuffle, 1.2.3.' '.follows = 7')" \
  "$(item 'x' 'Also on 1.2.3.' '.action = "comment" | .number = 10 | .reports = ["m1"] | del(.source)')" \
  "$(item '' '' '.action = "skip"')"
check "triage run succeeds again" run
check "only missing labels are created" test "$(grep -c '^label create' "$FIX/gh.calls")" = 2
check "summary" grep -q 'filed 1, commented 1, skipped 1, held 0' "$tmp/out"
check "play watermark is the newest review" test "$(cat "$state/watermark-play")" = "$(date -u -r "$epoch" +%Y-%m-%dT%H:%M:%SZ)"
check "discord watermarks move" test -f "$state/watermark-discord-music" -a -f "$state/watermark-discord-general"
check "nothing left pending" test ! -f "$state/pending.json"
check "a clean run sends no notification" test ! -f "$FIX/houston.args"
check "every gh call has a time limit" test "$(grep -c '^60 gh ' "$FIX/timeout.calls")" = "$(wc -l < "$FIX/gh.calls" | tr -d ' ')"
}

# held_for <failed check> <item> queues an item; held_run runs them as one answer, where each must be held for its
# own reason, in order, and nothing is written.
reasons=() queued=()
held_for() { reasons+=("$1"); queued+=("$2"); }
held_run() {
  reset
  model "${queued[@]}"
  check "held run fails" fails
  check "each is held for its reason" diff <(printf '%s\n' "${reasons[@]}") <(jq -r '.[].check' "$(held)")
  check "none is filed" test "$(writes)" = 0
  check "all are counted" grep -q "held ${#queued[@]} items" "$tmp/err"
  check "watermarks still move" test -f "$state/watermark-play"
  reasons=() queued=()
}

t_patterns() {
cases() { jq -nr -L "$here" "$@" -f "$here/feedback-inbox_patterns_test.jq"; }
cases --arg mode cases --argjson blocks '[]' > "$tmp/cases"
check "cases render" bash -c 'jq -L "$0" --arg owner "" --arg mode digest -f "$0/feedback-inbox.jq" "$1" > "$1.out"' "$here" "$tmp/cases"
cases --arg mode check --slurpfile blocks "$tmp/cases.out" > "$tmp/patterns" 2>&1 || echo "pattern test failed to run" >> "$tmp/patterns"
check "credentials, links and addresses go, ordinary text stays" bash -c 'cat "$0"; [ ! -s "$0" ]' "$tmp/patterns"
}

# 200 messages from 60 people, where one pattern a name takes over a minute.
t_busy() {
reset
jq -n --arg ts "$recent" '[range(200) as $i | ($i % 60) as $p | ([65 + $p / 26, 65 + $p % 26] | map(floor) | implode) as $c
  | {type: 0, timestamp: "\($ts).000000+00:00", author: {id: "\(5000 + $p)", username: "\($c)ovelda.brisko\($p)", global_name: "\($c)ovelda \($c)umrick"},
     content: ("the queue stalls when shuffle is on and the screen goes dark, " * 10)}]
  | .[7].content = "I'"'"'m Orlinda, I am Perrick, my name is Quenby, I'"'"'m Crashing" | .[8].content = "Crashing says orlinda"' > "$FIX/general.json"
start=$SECONDS
check "a busy day renders" run --dry-run
check "a busy day is quick" test $((SECONDS - start)) -lt 20
check "names still go" absent 'orlinda|perrick|quenby|ovelda|umrick' "$(digest)"
check "one message introduces only a few names" grep -q '> Crashing says .name.' "$(digest)"
}

t_sign_in() {
reset
check "a run with a stored token" run
check "the stored token reaches the model" grep -qx invented-login "$FIX/claude.token"
check "it is read like the worker does" grep -qx 'get devtools CLAUDE_CODE_OAUTH_TOKEN' "$FIX/secret.args"
check "the token is not printed or kept" bash -c '! grep -r invented-login "$@"' _ "$tmp/out" "$tmp/err" "$state" "$FIX/claude.args"
reset
check "a run with a token already set" env CLAUDE_CODE_OAUTH_TOKEN=from-outside "$here/feedback-inbox"
check "that token is kept" grep -qx from-outside "$FIX/claude.token"
check "the store is not read" test ! -f "$FIX/secret.args"
reset
touch "$FIX/secret.fail"
check "no stored token falls back to the ambient login" run
check "none is made up" grep -qx '' "$FIX/claude.token"
}

t_held_private() {
private="holds an address, id, phone number or credential"
held_for "$private" "$(item t 'mail someone@example.com')"
held_for "$private" "$(item 'at 10.1.22.33' b)"
held_for "$private" "$(item t 'sent X-Plex-Token=inventedvalue')"
held_for "$private" "$(item t 'key 9f86d081884c7d659a2feaa0c55ad015')"
held_for "holds a name" "$(item t 'as Barnaby says')"
held_run
cp "$FIX/general.json" "$FIX/general.json.whole"
printf '[%s,%s,%s]' "$(msg 333 zebedee 'crossfade never works')" "$(msg 333 zebedee '音が飛びます')" "$(msg 333 zebedee 'same here')" \
  > "$FIX/general.json"
held_for "quotes a Discord message" "$(item t 'They say crossfade never works.')"
held_for "quotes a Discord message" "$(item 'Crossfade: never works' b)"
held_for "quotes a Discord message" "$(item t '画面で音が飛びますと言う')"
held_run
reset
model "$(item t 'Same here on a tablet; crossfade works never, 音が飛')"
check "a common short message holds nothing" run
mv "$FIX/general.json.whole" "$FIX/general.json"
printf '[%s]' "$(msg 333 zebedee 'the whole queue vanishes after I rotate my tablet')" > "$FIX/general.json.new"
cp "$FIX/general.json" "$FIX/general.json.old"; mv "$FIX/general.json.new" "$FIX/general.json"
held_for "quotes a Discord message" "$(item t 'Apparently the whole queue vanishes after I rotate my device.' '.source = "discord"')"
held_for "quotes a Discord message" "$(item 'the whole queue vanishes after I rotate my' b)"
held_for "quotes a Discord message" "$(item t 'They say whole queue vanishes after I rotate my tablet.')"
held_run
reset
model "$(item t 'The whole queue vanishes after I rotate, they say.')"
check "seven shared words pass" run
printf '[%s]' "$(msg 333 zebedee 'shuffle forgets its order after a call')" > "$FIX/general.json"
held_for "quotes a Discord message" "$(item t 'They say shuffle forgets its order after a call.')"
held_run
printf '[%s,%s]' "$(msg 333 zebedee 'songs skip when the screen locks')" \
  "$(msg 333 zebedee '画面を回転すると再生キューが全部消えてしまいます')" > "$FIX/general.json"
held_for "quotes a Discord message" "$(item 'songs skip when the screen locks' 'songs skip when the screen locks' '.source = "discord" | .reports = ["m1"]')"
held_for "quotes a Discord message" "$(item t '回転すると再生キューが全部消えて' '.source = "discord" | .reports = ["m1"]')"
held_run
cp "$FIX/play.json" "$FIX/play.keep"
jq '.[0].text = "songs skip when the screen locks"' "$FIX/play.keep" > "$FIX/play.json"
reset
model "$(item 'songs skip when the screen locks' 'songs skip when the screen locks')"
check "play text may be quoted" run
check "the play quote is filed" test "$(writes)" = 1
mv "$FIX/play.keep" "$FIX/play.json"
mv "$FIX/general.json.old" "$FIX/general.json"
}

t_held_shape() {
held_for "contains @" "$(item t 'ping @maintainer')"
held_for "link outside the repository" "$(item t 'see https://evil.test/x')"
held_for "link outside the repository" "$(item t 'see https://github.com/other/repo/issues/1')"
held_for "title over 120 characters" "$(item "$(printf 'a%.0s' {1..121})" b)"
held_for "body over 4000 characters" "$(item t "$(printf 'a %.0s' {1..2001})")"
held_for "comment target is not an open issue by timusus" "$(item t b '.action = "comment" | .number = 11')"
held_for "comment target is not an open issue by timusus" "$(item t b '.action = "comment" | .number = 7')"
held_for "follows an unknown issue" "$(item t b '.follows = 999')"
for filter in 'del(.reports)' '.reports = []' '.reports = ["p9"]' '.reports = "p1"'; do
  held_for "unknown or empty reports" "$(item t b "$filter")"
done
for text in '#10' 'issue #10' 'GH-10' 'https://github.com/timusus/Shuttle2/issues/10'; do
  held_for "marks a duplicate" "$(item t "duplicate of $text")"
done
held_for "contains @" "$(item t 'ping ＠maintainer')"
held_run
}

t_held_links() {
for text in 'see someone#12' 'discord.com/channels/1/2' 'cdn.discordapp.com/x' 'Discord.gg/abc' 'dsc.gg/abc' \
  'https://github.com/timusus/Shuttle2/../../evil/x' 'see other/repo#1' '[x]: \\/\\/evil' 'a \\/evil'; do
  held_for "link outside the repository" "$(item t "$text")"
done
held_for "hidden or encoded characters" "$(item t b '.body = "a\u200bb"')"
for text in '&#64;someone' '&commat;someone' 'see &#35;1'; do
  held_for "hidden or encoded characters" "$(item t "$text")"
done
held_run
check "held run ends on the count and file" bash -c 'tail -1 "$0" | grep -q "held 13 items, see $1"' "$tmp/err" "$(held)"
check "a held run notifies with the file" bash -c 'grep -q "held 13 items, see $1" "$0"' "$FIX/houston.args" "$(held)"
check "the notification is for this project" bash -c 'grep -A1 -x -- --project "$0" | grep -qx music' "$FIX/houston.args"
check "the notification has a title" grep -qx -- --title "$FIX/houston.args"
check "the notification holds no item text" absent 'see &#35;1' "$FIX/houston.args"
check "a held run does not push" grep -qx -- --no-push "$FIX/houston.args"
}

t_push() {
# sent <run description> <quiet | push>: the one message of a failed run.
sent() {
  rm -f "$FIX/houston.args"
  check "$1 fails" fails
  check "$1 sends one message" test "$(grep -cx -- send "$FIX/houston.args")" = 1
  if [ "$2" = push ]; then check "$1 pushes" absent '^--no-push$' "$FIX/houston.args"
  else check "$1 does not push" grep -qx -- --no-push "$FIX/houston.args"
  fi
}
reset
touch "$FIX/play.fail"
sent "a first failure" quiet
sent "a second failure" push
sent "a third failure" quiet
rm "$FIX/play.fail"
check "a run that works" run
touch "$FIX/play.fail"
sent "a failure after recovery" quiet
touch "$FIX/houston.fail"
sent "a push that cannot be sent" push
rm "$FIX/houston.fail"
sent "the next failure" push

reset
model "$(item t 'mail someone@example.com')"
sent "a held run" quiet
sent "a second held run" quiet

reset
touch "$FIX/play.fail"
sent "a failure before a held run" quiet
rm "$FIX/play.fail"
model "$(item t 'mail someone@example.com')"
# The held run must have something new to read.
rm "$state"/watermark-* "$state/play-seen.json"
sent "a held run after a failure" quiet
touch "$FIX/play.fail"
sent "a failure after a held run" quiet
sent "a second one after it" push

reset
touch "$FIX/play.fail"
sent "a failure before a dry run" quiet
check "a failed dry run" fails --dry-run
sent "the failure after the dry run" push
}

t_handled() {
# Reports the named issue already covers are dropped, whatever the model says.
handled=("$(item t b '.follows = 8')" "$(item t b '.action = "comment" | .number = 12')" "$(item t b '.follows = 10')")
reset
model "${handled[@]}"
check "handled run succeeds" run
check "handled reports are not filed" test "$(writes)" = 0
check "handled reports are recorded" test "$(grep -c 'already handled' "$state/skipped-$(date +%Y-%m-%d).jsonl")" = 3
reset
model "${handled[@]}"
check "handled plan succeeds" run --plan
check "plan names the covering issue" grep -q 'already handled by #8' "$tmp/out"

# A handled item is never posted, so its text is not checked; any other is, whatever it comments on.
cp "$FIX/general.json" "$FIX/general.keep"
printf '[%s]' "$(msg 333 zebedee 'shuffle forgets its order after a call')" > "$FIX/general.json"
quote='Shuffle forgets its order after a call.' named='Zebedee says so.'
held_for "quotes a Discord message" "$(item t "$quote")"
held_for "holds a name" "$(item t "$named" '.source = "discord" | .reports = ["m1"]')"
held_for "comment target is not an open issue by timusus" "$(item t "$quote" '.action = "comment" | .number = 11')"
held_for "comment target is not an open issue by timusus" "$(item t "$quote" '.action = "comment" | .number = 999')"
held_for "follows an unknown issue" "$(item t "$quote" '.follows = 999')"
held_run
reset
model "$(item t "$quote" '.follows = 8')" "$(item t "$quote" '.action = "comment" | .number = 12')" \
  "$(item t "$named" '.follows = 10 | .source = "discord" | .reports = ["m1"]')" \
  "$(item t "$named" '.action = "comment" | .number = 12 | .reports = ["m1"]')"
check "handled items that fail a text check run" run --plan
check "their text is not printed" absent 'forgets its order|zebedee says' "$tmp/out"
check "they are skipped" test "$(grep -c '^skipped .*, already handled by #' "$tmp/out")" = 4
check "none is held" absent '^held ' "$tmp/out"
mv "$FIX/general.keep" "$FIX/general.json"

reset
model "$(item t 'See timusus/Shuttle2#10.')"
check "own repo shorthand run" run
check "own repo shorthand is filed" test "$(writes)" = 1

reset
model
check "empty answer fails" bash -c '! "$0"' "$here/feedback-inbox"
check "empty answer moves nothing" test -z "$(ls "$state" | grep watermark)"
reset
touch "$FIX/error.fail"
check "is_error fails" bash -c '! "$0"' "$here/feedback-inbox"
check "is_error moves nothing" test -z "$(ls "$state" | grep watermark)"
}

# On our own issues only the ledger says a report is handled, never the issue's dates.
t_ledger() {
cp "$FIX/open.json" "$FIX/open.keep"; cp "$FIX/closed.json" "$FIX/closed.keep"
on101() { item t "$1" ".action = \"comment\" | .number = 101 | .reports = $2"; }
reset
model "$(item 'Filed here' b '.reports = ["m1"]')"
check "first run files" run
check "the ledger holds one report" test "$(jq '.["101"] | length' "$state/filed.json")" = 1
check "the ledger holds no id or name" jq -e '[.[][]] | length > 0 and all(test("^[0-9a-f]{64}$"))' "$state/filed.json"
issue 101 'Filed here' OPEN timusus $future | jq -s --slurpfile o "$FIX/open.keep" '$o[0] + .' > "$FIX/open.json"
model "$(on101 'Another voice.' '["p1"]')"
check "an unseen older report run" run --since 1970-01-01
check "an unseen report older than our issue is filed" test "$(writes)" = 2
model "$(on101 'Another voice, reworded.' '["p1"]')" "$(on101 'The first voice.' '["m1"]')"
check "replay run" run --since 1970-01-01
check "a replay never comments twice for a report" test "$(writes)" = 2
model "$(on101 'Seen before and not.' '["m1", "m3"]')"
check "a mix of filed and new reports is not lost" fails --since 1970-01-01
check "the mix is held" jq -e 'map(.check) == ["mixes new reports with ones already filed there"] or error(tojson)' "$(held)"
check "the mix is not posted" test "$(writes)" = 2
issue 101 'Filed here' CLOSED timusus $old $future | jq -s . > "$FIX/closed.json"
cp "$FIX/open.keep" "$FIX/open.json"
model "$(item 'Again' b '.follows = 101 | .reports = ["m1"]')" "$(item 'Unseen' b '.follows = 101 | .reports = ["m3"]')"
check "follows run" run --since 1970-01-01
check "only the unseen report follows our closed issue" bash -c 'grep -q -- "--title Unseen" "$0" && ! grep -q -- "--title Again" "$0"' "$FIX/gh.writes"
cp "$FIX/closed.keep" "$FIX/closed.json"

reset
model "$(item t 'Same words.' '.action = "comment" | .number = 10 | .reports = ["m1"]')" \
  "$(item t 'Same words.' '.action = "comment" | .number = 10 | .reports = ["m3"]')"
check "identical comments run" run
check "a merged comment records both reports" test "$(jq '.["10"] | length' "$state/filed.json")" = 2
}

# Every digest entry ends up in an item, a logged skip or the held file.
t_accounting() {
reset
touch "$FIX/nofill"
model "$(item One b)" '{"action":"skip","reason":"chat","reports":["m1"]}' '{"action":"skip","reason":"no refs"}'
check "a run that leaves entries out fails" fails
check "the entries left out are held" test "$(jq -c '[.[] | select(.check == "no item accounts for it") | .item.ref] | sort' "$(held)")" = '["m3","m4","m5"]'
check "held entries carry source, time and text" jq -e 'all(.[].item; .source == "discord" and .ts and (.text | length > 0))' "$(held)"
check "the maintainer's own message is logged instead" jq -se 'any(.[]; .item.reports == ["m2"])' "$state/skipped-$(date +%Y-%m-%d).jsonl"
check "logged skips say which entry" jq -se 'any(.[]; .item.entries == [{ref: "m1", source: "discord", ts: .item.entries[0].ts}])' \
  "$state/skipped-$(date +%Y-%m-%d).jsonl"
check "watermarks move past held entries" test -f "$state/watermark-play"
check "skips must name reports too" grep -q '"required":\["action","reason","reports"\]' "$FIX/claude.args"
rm -rf "$state"
check "a plan reports them" run --plan
check "the plan counts them" grep -q 'hold 3$' "$tmp/out"

# The same window failing three times is held, so later runs go on.
reset
touch "$FIX/claude.fail"
check "model failure 1" fails
check "a model failure notifies" grep -q 'triage model failed' "$FIX/houston.args"
rm "$FIX/claude.fail"; touch "$FIX/error.fail"
check "model failure 2" fails
check "nothing moves before the third" test ! -f "$state/watermark-play" -a ! -f "$(held)"
check "a plan does not count" fails --plan
check "a replay does not count" fails --since 1970-01-01
check "still nothing held" test ! -f "$(held)"
check "model failure 3" fails
check "the third holds every entry" test "$(jq length "$(held)")" = 6
check "the third moves the watermarks" test -f "$state/watermark-play" -a -f "$state/watermark-discord-music"
check "the third clears the count" test ! -f "$state/model-failures"

reset
touch "$FIX/claude.fail"
check "failure before a success" fails
check "the count is kept" test -f "$state/model-failures"
rm "$FIX/claude.fail"
check "success" run
check "a success clears the count" test ! -f "$state/model-failures"
}

t_lock() {

reset
mkdir -p "$state/lock"
bash -c 'exec -a feedback-inbox sleep 60' &
runner=$!
sleep 1
echo "$runner" > "$state/lock/pid"
check "a held lock stops the run" bash -c '! "$0"' "$here/feedback-inbox"
check "a held lock is kept" test -d "$state/lock"
check "a held lock stops the model" test ! -f "$FIX/prompt"
check "plan ignores the lock" run --plan
bash -c 'echo $$' > "$state/lock/pid"
check "a dead holder's lock is taken" run
check "the lock is released" test ! -e "$state/lock"
kill "$runner"
mkdir -p "$state/lock"
echo $$ > "$state/lock/pid"
check "a lock whose pid is some other process is taken" run
}

t_retry() {
reset
model "$(item t 'Also here.' '.action = "comment" | .number = 10')"
echo 0 > "$FIX/gh.allow"
check "failed comment fails the run" bash -c '! "$0"' "$here/feedback-inbox"
rm "$FIX/gh.allow"
touch "$FIX/view.fail"
check "unreadable comments stop the retry" bash -c '! "$0"' "$here/feedback-inbox"
rm "$FIX/view.fail"
echo '{"comments":[{"body":"Also here.\r\n"}]}' > "$FIX/comments.json"
model "$(item '' '' '.action = "skip"')"
check "retry of a posted comment succeeds" run
check "a posted comment is not repeated" test "$(writes)" = 0
check "a comment found posted is in the ledger" jq -e '.["10"] | length == 1' "$state/filed.json"

reset
model "$(item t 'Also here.' '.action = "comment" | .number = 10')"
echo 0 > "$FIX/gh.allow"
check "comment on a vanished issue, try 1" fails
rm "$FIX/gh.allow"; touch "$FIX/view.fail"
model "$(item '' '' '.action = "skip"')"
check "comment on a vanished issue, try 2" fails
check "not held before the third try" test ! -f "$(held)"
check "comment on a vanished issue, try 3" fails
check "an unreadable issue ends held" test "$(jq -r '.[].check' "$(held)")" = "cannot read the issue's comments"
check "it stops blocking" test -f "$state/watermark-play" -a ! -f "$state/pending.json"

# GitHub trims titles, and an older issue may share one.
reset
cp "$FIX/open.json" "$FIX/open.keep"
model "$(item ' Twice ' b '.reports = ["p1"]')" "$(item 'Widget is blank' b)" "$(item 'Twice' b2)"
echo 0 > "$FIX/gh.allow"
check "create fails" fails
rm "$FIX/gh.allow"
issue 90 'Twice' OPEN timusus $future | jq -s --slurpfile o "$FIX/open.keep" '$o[0] + .' > "$FIX/open.json"
model "$(item '' '' '.action = "skip"')"
check "title retry succeeds" run
check "an old issue's title does not count as filed" grep -q -- '--title Widget is blank ' "$FIX/gh.writes"
check "one issue stands in for one item" test "$(grep -c -- '--title Twice ' "$FIX/gh.writes")" = 1
check "a create found filed is in the ledger" jq -e '.["90"] | length == 1' "$state/filed.json"
mv "$FIX/open.keep" "$FIX/open.json"

reset
model "$(item Numberless b)"
touch "$FIX/gh.mute"
check "a create without a number is retried" fails
check "it is still pending" test -f "$state/pending.json"
}

t_caps() {
reset
items=()
for i in $(seq 1 31); do items+=("$(item t "Note $i" '.action = "comment" | .number = 10')"); done
model "${items[@]}" "${items[0]}"
check "over the comment cap fails" bash -c '! "$0"' "$here/feedback-inbox"
check "at most 30 comments" test "$(writes)" = 30
check "one held, the identical one dropped" test "$(jq -r '.[].check' "$(held)")" = "over 30 comments in one run"
}

t_stuck() {
reset
model "$(item Stuck b)"
echo 0 > "$FIX/gh.allow"
for try in 1 2; do check "try $try fails" bash -c '! "$0"' "$here/feedback-inbox"; done
check "nothing held before the third try" test ! -f "$(held)"
model "$(item '' '' '.action = "skip"')"
check "third try ends held" bash -c '! "$0"' "$here/feedback-inbox"
check "held after three tries" test "$(jq -r '.[].check' "$(held)")" = "gh failed 3 times"
check "third try moves watermarks" test -f "$state/watermark-play" -a ! -f "$state/pending.json"

reset
cp "$FIX/play.json" "$FIX/play.keep"; cp "$FIX/closed.json" "$FIX/closed.keep"
jq --arg long "$(printf 'word %.0s' {1..2000})" '.[0].text = $long' "$FIX/play.keep" > "$FIX/play.json"
jq -n '[range(600) | {number: (1000 + .), title: ("x" * 400), state: "CLOSED", author: {login: "timusus"},
  createdAt: "2000-01-01T00:00:00Z", closedAt: "2000-01-01T00:00:00Z"}]' > "$FIX/closed.json"
check "large day succeeds" run
check "a long entry is cut" bash -c 'grep -q " \[cut\]$" "$0" && [ "$(wc -c < "$0")" -lt 5000 ]' "$(digest)"
check "the issue list is capped, open ones kept" bash -c 'sed -n "/^<issues-/{n;p;}" "$0" |
  jq -e "length == 500 and ([.[].number] | index(10)) != null and all(.[]; .title | length <= 150)"' "$FIX/prompt"
mv "$FIX/play.keep" "$FIX/play.json"; mv "$FIX/closed.keep" "$FIX/closed.json"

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
check "hostile run ends held" bash -c '! "$0"' "$here/feedback-inbox"
check "only the clean item is filed" test "$(writes)" = 1
check "no other repo or file reaches gh" absent 'evil|passwd' "$FIX/gh.calls"
check "every write is to this repo, body on stdin" bash -c \
  '! grep -E "^issue (create|comment)" "$0" | grep -vE -- "--repo timusus/Shuttle2 .*--body-file -$"' "$FIX/gh.calls"
check "the rest are held" test "$(jq length "$(held)")" = 3
}

t_caps_new() {
reset
items=()
for i in $(seq 1 17); do items+=("$(item "Report $i" b)"); done
model "${items[@]}"
check "capped run ends held" bash -c '! "$0"' "$here/feedback-inbox"
check "at most 15 new issues" test "$(writes)" = 15
check "the rest are held by the cap" test "$(jq -r '.[].check' "$(held)" | sort -u)" = "over 15 new issues in one run"
check "two held" test "$(jq length "$(held)")" = 2

reset
model "$(item One b)" "$(item Two b)" "$(item t b '.action = "comment" | .number = 10')"
echo 1 > "$FIX/gh.allow"
check "half-way failure fails the run" bash -c '! "$0"' "$here/feedback-inbox"
check "half-way failure moves no watermark" test -z "$(ls "$state" | grep watermark)"
rm "$FIX/gh.allow"
model "$(item '' '' '.action = "skip"')"
check "retry succeeds" run
check "retry files the rest once" test "$(writes)" = 3
check "first item filed once" test "$(grep -c -- '--title One ' "$FIX/gh.writes")" = 1
check "retry moves watermarks" test -f "$state/watermark-play" -a ! -f "$state/pending.json"
}

t_plan() {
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
check "run with a failed channel fails" fails
check "the other sources are filed" test -f "$state/watermark-play" -a -f "$state/watermark-discord-music"
check "failed channel keeps its watermark" test ! -f "$state/watermark-discord-general"
check "the notification names the failed channel" grep -q 'could not read discord-general' "$FIX/houston.args"
touch "$FIX/houston.fail" "$FIX/play.fail" "$FIX/music.fail"
check "a failed notification changes nothing" fails
check "all failed sources are named" grep -q 'could not read play, discord-music, discord-general' "$FIX/houston.args"
rm "$FIX/houston.args"
check "a usage error exits 2" bash -c '"$0" --nope 2>/dev/null; [ $? = 2 ]' "$here/feedback-inbox"
check "a usage error sends nothing" test ! -f "$FIX/houston.args"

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
}

# A dry run takes no lock, so it can finish while a real run waits for its model.
t_overlap() {
reset
printf '[%s]' "$(msg 333 zebedee 'the whole queue vanishes after I rotate my tablet')" > "$FIX/general.json"
cat > "$FIX/meanwhile" <<EOF
for f in music general 777; do echo '[]' > "$FIX/\$f.json"; done
"$here/feedback-inbox" --dry-run
EOF
model "$(item t 'The whole queue vanishes after I rotate my tablet.' '.source = "discord" | .reports = ["m1"]')"
check "a quote is held despite the other run" fails
check "the other run finished" grep -q '0 discord-general' "$FIX/meanwhile.log"
check "nothing is filed" test "$(writes)" = 0
}

t_refiled() {
reset
model "$(item 'First title' b '.reports = ["m1"]')"
check "the report is filed" run
model "$(item 'Second title' b '.reports = ["m1"]')"
check "a replay runs" run --since 1970-01-01
check "one issue in total" test "$(writes)" = 1
check "the replay is logged" jq -se 'any(.[]; .why == "already handled")' "$state/skipped-$(date +%Y-%m-%d).jsonl"
check "a plan replay runs" run --plan --since 1970-01-01
check "the plan says it is handled" grep -qx 'skipped create, already handled' "$tmp/out"
model "$(item 'Third title' b '.reports = ["m1", "m3"]')"
check "a partly filed create fails the run" fails --since 1970-01-01
check "it is held" jq -e 'map(.check) == ["mixes new reports with ones already filed"]' "$(held)"
check "it is not filed" test "$(writes)" = 1
}

t_versions() {
reset
printf '[%s,%s,%s]' "$(msg 333 zebedee '1.0.10')" "$(msg 333 zebedee 'Pixel 8 Pro')" "$(msg 333 zebedee 'same here')" \
  > "$FIX/general.json"
model "$(item 'Crash on 1.0.10' 'Seen on a Pixel 8 Pro.' '.source = "discord" | .reports = ["m1"]')"
check "a version or device alone holds nothing" run
check "it is filed" test "$(writes)" = 1
}

t_own_only() {
reset
printf '[%s]' "$(msg 900 timhandle 'fixed in the next one')" > "$FIX/music.json"
echo '[]' > "$FIX/general.json"; echo '[]' > "$FIX/777.json"; echo '[]' > "$FIX/play.json"
model
check "a window of only the maintainer's messages runs" run
check "no model is started" test ! -f "$FIX/prompt"
check "the entry is logged" jq -se 'any(.[]; .item.reports == ["m1"])' "$state/skipped-$(date +%Y-%m-%d).jsonl"
check "the watermarks move" test -f "$state/watermark-discord-music" -a ! -f "$state/pending.json"
}

t_cut() {
reset
# The cut falls three characters into the placeholder.
printf '[%s]' "$(msg 333 zebedee "$(printf 'x%.0s' {1..1487}) password=hunter22 and more")" > "$FIX/general.json"
check "a long message with a credential renders" run --dry-run
check "it is kept" grep -q 'password= \[cut\]$' "$(digest)"
check "nothing is dropped" grep -q 'dropped 0,' "$tmp/out"

printf '[%s,%s,%s]' "$(msg 601 Cut 'x')" "$(msg 602 Redacted 'x' ',"global_name":"Host"')" \
  "$(msg 333 zebedee 'the cut host was redacted')" > "$FIX/general.json"
check "members named like placeholders run" run --dry-run
check "their names leave others' words alone" grep -q 'the cut host was redacted' "$(digest)"
}

t_forwarded() {
reset
printf '[{"type":0,"timestamp":"%s.000000+00:00","author":{"id":"333","username":"zebedee"},"content":"",
  "message_snapshots":[{"message":{"content":"forwarded crackle from <@123456789012345678>, says Corwin",
  "mentions":[{"id":"777","username":"Corwin"}]}}]}]' "$recent" > "$FIX/general.json"
check "a forwarded message renders" run --dry-run
check "its text is read and scrubbed" grep -q '> forwarded crackle from .mention., says .name.' "$(digest)"
}

t_placeholder_quote() {
reset
printf '[%s]' "$(msg 333 zebedee 'The queue <:sad:123456789012345678> resets on every single cold launch today')" > "$FIX/general.json"
model "$(item t 'The queue resets on every single cold launch.' '.source = "discord" | .reports = ["m1"]')"
check "a quote across a placeholder is held" fails
check "for quoting" jq -e 'map(.check) == ["quotes a Discord message"]' "$(held)"
}

# A review can reach the API after a newer one, or share its second.
t_late_review() {
reset
review() { jq -nc --arg id "$1" --arg at "$2" --arg text "$3" '{reviewId: $id, lastEdited: $at, starRating: 3, text: $text}'; }
model "$skipped_item"
check "the first review is taken" run
mark=$(cat "$state/watermark-play")
jq --argjson a "$(review r-same "$epoch" 'same second')" --argjson b "$(review r-late $((epoch - 3600)) 'arrived late')" \
  '. + [$a, $b]' "$FIX/play.json" > "$FIX/play.new" && mv "$FIX/play.new" "$FIX/play.json"
check "a second run" run
check "late and same-second reviews are read" bash -c 'grep -q "same second" "$0" && grep -q "arrived late" "$0"' "$(digest)"
check "a seen review is not read again" absent 'crashes on shuffle' "$(digest)"
check "the watermark never goes back" test "$(cat "$state/watermark-play")" = "$mark"
check "a third run" run
check "skipped reviews stay seen" grep -q '^0 Play reviews' "$(digest)"
check "the seen list holds only hashes and times" jq -e \
  'length == 3 and all((keys == ["key", "ts"]) and (.key | test("^[0-9a-f]{64}$")))' "$state/play-seen.json"
jq --argjson c "$(review r-new $((epoch + 90000)) 'much newer')" '. + [$c]' "$FIX/play.json" > "$FIX/play.new" \
  && mv "$FIX/play.new" "$FIX/play.json"
check "a newer review run" run
check "the seen list is trimmed to the overlap" jq -e 'length == 1' "$state/play-seen.json"
}

t_install() {
# A stalled Play connection would hold the lock for ever; google-auth is faked, as only urlopen is under test.
check "play requests time out" python3 -I - "$here/play-reviews" <<'EOF'
import io, sys, types, urllib.request
from importlib.machinery import SourceFileLoader
for name in ("google", "google.auth", "google.auth.transport", "google.auth.transport.requests", "google.oauth2"):
    sys.modules[name] = types.ModuleType(name)
sys.modules["google.auth.transport.requests"].Request = object
sys.modules["google.oauth2"].service_account = None
sys.dont_write_bytecode = True
module = types.ModuleType("play_reviews")
SourceFileLoader("play_reviews", sys.argv[1]).exec_module(module)
seen = []
urllib.request.urlopen = lambda req, timeout=None: seen.append(timeout) or io.BytesIO(b"{}")
module.api_request(types.SimpleNamespace(token="t"), "GET", "https://example.invalid/")
assert seen == [30], seen
EOF

# The installer never reaches the real launchd here: launchctl is a stub and HOME is temporary.
stub launchctl 'echo "$*" >> "$FIX/launchctl.calls"'
git init -q "$tmp/checkout"
mkdir -p "$tmp/checkout/support/scripts"
cp -R "$here/launchd" "$tmp/checkout/support/scripts/launchd"
install() { PATH="$bin:$PATH" bash "$tmp/checkout/support/scripts/launchd/install-feedback-inbox.sh"; }
check "install refuses a checkout without the script" bash -c '! "$@" 2>"$0"' "$tmp/err" \
  env PATH="$bin:$PATH" bash "$tmp/checkout/support/scripts/launchd/install-feedback-inbox.sh"
check "the refusal says why" grep -q 'has no support/scripts/feedback-inbox' "$tmp/err"
check "nothing is loaded" test ! -f "$FIX/launchctl.calls"
cp "$here/feedback-inbox" "$tmp/checkout/support/scripts/"
check "install succeeds once it is there" install
check "the job is loaded" grep -q '^bootstrap ' "$FIX/launchctl.calls"
}

# shellcheck disable=SC2046 # One argument a group.
[ $# -gt 0 ] || set -- $(declare -F | awk '$3 ~ /^t_/ { print $3 }')
for group in "$@"; do
  # Groups mostly wait for processes to start, so this keeps few cores busy.
  while [ "$(jobs -rp | wc -l)" -ge 8 ]; do sleep 0.1; done
  ( setup "$group"; "$group"; echo "$failures" > "$root/$group.failures"; echo "$group ${SECONDS}s" >> "$root/times" ) \
    > "$root/$group.log" 2>&1 &
done
wait
paste -sd ' ' "$root/times"
total=0
for group in "$@"; do
  # A group that died before its count is a failure too.
  count=$(cat "$root/$group.failures" 2>/dev/null) || count=1
  total=$((total + count))
  [ "$count" = 0 ] || { echo "== $group: $count failed"; cat "$root/$group.log" "$root/$group/err"; }
done
[ "$total" = 0 ] || { echo "$total failed"; exit 1; }
echo "feedback-inbox tests passed"
