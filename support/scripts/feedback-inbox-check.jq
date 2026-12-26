# Names the first check a model-proposed item fails, or prints nothing. Takes --slurpfile issues (the list the script
# fetched), --rawfile digest, --slurpfile names, --slurpfile refs (ref -> {ts, source, key}) and --slurpfile
# ledger (issue number -> keys filed there), with -L <this directory>.
# "handled" means an issue already covers the reports.
include "feedback-inbox-names";

# A dotted number, such as a version, is one word.
def words: ascii_downcase | gsub("['’]|(?<=[0-9])[.](?=[0-9])"; "") | [scan("[\\p{L}\\p{N}]+")];
# Scripts written without spaces, where a sentence is one "word".
def unspaced:
  [scan("[\\p{Han}\\p{Hiragana}\\p{Katakana}\\p{Thai}\\p{Lao}\\p{Khmer}\\p{Myanmar}ー々]")] | join("");
def runs:
  (words as $w | range(0; ($w | length) - 7) | $w[.:. + 8] | join(" ")),
  (unspaced as $c | range(0; ($c | length) - 11) | $c[.:. + 12]);
# Each message is one block of quoted lines.
def messages:
  split("\n") | reduce .[] as $l ([""]; if ($l | startswith(">")) then .[-1] += " " + $l[1:] else . + [""] end);
# A message too short for a run is a quote when the whole of it appears. Under 3 words without digits (which versions
# and device names have), or under 5 unspaced characters, are too common to count. What the redactor left behind is not part of what was said.
def spaced: " " + (words | join(" ")) + " ";
def short_messages:
  messages[] | gsub(placeholder; " ")
  | (select(words | length <= 7 and (map(select(test("\\p{N}") | not)) | length >= 3)) | {spaced: spaced}),
    (unspaced | select(length >= 5 and length <= 11) | {unspaced: .});
def holds_short($m): if $m.spaced then spaced | contains($m.spaced) else unspaced | contains($m.unspaced) end;
def set: map({(.): true}) | add // {};
# A placeholder, such as an emoji's, must not hide the words either side of it.
def said_runs: runs, (gsub(placeholder; " ") | runs);
def section: $digest | split("\n## Discord\n");

def allowed_url: "https://github\\.com/timusus/Shuttle2/[A-Za-z0-9_/#-]+([.][A-Za-z0-9_/#-]+)*";
# Anything GitHub could turn into a link or an image elsewhere.
def foreign_link:
  # A path that climbs or is encoded can leave the repository.
  test("https://github\\.com/timusus/Shuttle2/\\S*(\\.\\.|%|\\\\)"; "i")
  or (gsub("\\]\\(" + allowed_url + "\\)"; "]") | gsub(allowed_url; "")
    | gsub("(?<![A-Za-z0-9_./-])timusus/shuttle2#(?=[0-9])"; "#"; "i")
    # owner/repo#n and owner#n link to another repository.
    | test("://|www\\.|mailto:|xmpp:|\\]\\(|\\]:\\s*\\S|\\\\[/.:]|<[A-Za-z!/]|(^|[^A-Za-z0-9])//[A-Za-z0-9-]+\\."
           + "|[A-Za-z0-9_.-]#[0-9]|" + discord_link; "i"));
# GitHub acts on this text by marking the issue a duplicate.
def marks_duplicate: test("duplicate\\W{1,10}of\\W{1,10}(?:issue\\W{1,5})?(?:#|gh-|https?:|timusus/)"; "i");
# Invisible characters and entities get past the checks above and still render.
def disguised: test("\\p{Cf}|&(#[0-9]+|#[xX][0-9a-fA-F]+|[A-Za-z][A-Za-z0-9]*);");

def issue($n): $issues[0][] | select(.number == $n);
def known_reports: (.reports | type) == "array" and (.reports | length) > 0
  and all(.reports[]; type == "string" and $refs[0][.] != null);
def newest_report: [.reports[] | $refs[0][.].ts] | max;
def follows: .follows // 0;
# The item's reports already filed at one of our own issues, or null for an issue this script never wrote to.
def filed_at($n): $ledger[0][$n | tostring] as $keys
  | if $keys == null then null else [.reports | unique[] | select($refs[0][.].key | IN($keys[]))] end;
# The ledger decides for our own issues: their dates say nothing about a report no run has seen. For the rest the
# timestamps decide, not the model. An open issue has no closedAt and covers every report.
def handled:
  newest_report as $newest
  | (if .action == "comment" then .number else follows end) as $target
  | if $target == 0 then false
    else filed_at($target) as $filed
      | if $filed != null then $filed == (.reports | unique)
        elif .action == "comment" then issue($target) | $newest <= .createdAt
        else issue($target) | .closedAt == null or $newest <= .closedAt
        end
    end;
# Whether each report was filed at any issue: a replayed window must not open a second one.
def in_ledger: [$ledger[0][][]] as $all | [.reports | unique[] | $refs[0][.].key | IN($all[])];

(.title // "") as $title | (.body // "") as $body
| if (.action | IN("create", "comment") | not) then "unknown action"
  elif .action == "create" and (.source | IN("play", "discord") | not) then "source is not play or discord"
  elif ($title | type) != "string" or ($body | type) != "string" then "title or body is not text"
  elif known_reports | not then "unknown or empty reports"
  elif .action == "comment" and ([issue(.number) | select(.state == "OPEN" and .author == "timusus")] == [])
    then "comment target is not an open issue by timusus"
  elif .action == "create" and follows != 0 and ([issue(follows)] == []) then "follows an unknown issue"
  # A handled item is never posted, so the text checks come after. The target is known to exist by here: an unknown one
  # would leave `handled` empty, which passes.
  elif .action == "create" and (in_ledger | all) then "handled"
  elif .action == "create" and (in_ledger | any) then "mixes new reports with ones already filed"
  elif handled then "handled"
  elif .action == "comment" and (filed_at(.number) // [] | length) > 0
    then "mixes new reports with ones already filed there"
  elif ($title + "\n" + $body | test(leak)) then "holds an address, id, phone number or credential"
  # Parts of names count only against the item's own source.
  elif ($names[0] as $n | ([.reports[] | $refs[0][.].source] + [.source] | map(strings) | unique) as $from
      | $title + "\n" + $body | holds_name($n.all + [$from[] | $n[.] // [] | .[]] | names_re))
    then "holds a name"
  elif ($title + "\n" + $body | disguised) then "hidden or encoded characters"
  elif ($body | test("\\S") | not) then "empty body"
  elif .action == "create" and ($title | test("\\S") | not) then "empty title"
  elif ($title | test("[\\x00-\\x1f]")) then "title is not one line"
  elif ($title | length) > 120 then "title over 120 characters"
  elif ($body | length) > 4000 then "body over 4000 characters"
  elif ($title + "\n" + $body | test("[@＠]")) then "contains @"
  elif ($title + "\n" + $body | foreign_link) then "link outside the repository"
  elif ($title + "\n" + $body | marks_duplicate) then "marks a duplicate"
  # Every item, so that calling a Discord quote "play" gets it nowhere.
  elif (section[1:] | join("\n")) as $private
       # Play reviews are public, so words they share with a message may be quoted from them.
       | (if .source != "discord" and all(.reports[]; $refs[0][.].source == "play") then section[0] else "" end) as $public
       | ([$private | messages[] | said_runs] | set) as $said
       | ([$public | messages[] | said_runs] | set) as $open
       | any($title, $body; any(runs; $said[.] and ($open[.] | not)))
         or any($private | short_messages; . as $m
                | any($title, $body; holds_short($m)) and ($public | holds_short($m) | not))
    then "quotes a Discord message"
  else empty
  end
