# Names the first check a model-proposed item fails, or prints nothing. Takes --slurpfile issues (the list the script
# fetched), --rawfile digest and --slurpfile names, with -L <this directory>. Addresses are checked by the script.
include "feedback-inbox-names";

def words: ascii_downcase | gsub("['’]"; "") | [scan("[\\p{L}\\p{N}]+")];
def runs: words as $w | range(0; ($w | length) - 6) | $w[.:. + 7] | join(" ");
# Each message is one block of quoted lines.
def messages:
  ($digest | split("\n## Discord\n") | .[1:] | join("\n")) | split("\n")
  | reduce .[] as $l ([""]; if ($l | startswith(">")) then .[-1] += " " + $l[1:] else . + [""] end);

def allowed_url: "https://github\\.com/timusus/Shuttle2/[A-Za-z0-9_/#-]+([.][A-Za-z0-9_/#-]+)*";
# Anything GitHub could turn into a link or an image elsewhere.
def foreign_link:
  gsub("\\]\\(" + allowed_url + "\\)"; "]") | gsub(allowed_url; "")
  | test("://|www\\.|mailto:|xmpp:|\\]\\(|\\]:[ \t]*\\S|<[A-Za-z!/]|(^|[^A-Za-z0-9])//[A-Za-z0-9-]+\\."; "i");

def issue($n): $issues[0][] | select(.number == $n);

(.title // "") as $title | (.body // "") as $body
| if (.action | IN("create", "comment") | not) then "unknown action"
  elif (.source | IN("play", "discord") | not) then "source is not play or discord"
  elif ($title | type) != "string" or ($body | type) != "string" then "title or body is not text"
  # Parts of names count only against the item's own source.
  elif ($names[0] as $n | [(.source // ("play", "discord")) as $s | $n[$s | tostring] // []] as $parts
      | $title + "\n" + $body | holds_name($n.all + ($parts | add)))
    then "holds a name"
  elif ($body | test("\\S") | not) then "empty body"
  elif .action == "create" and ($title | test("\\S") | not) then "empty title"
  elif ($title | test("[\\x00-\\x1f]")) then "title is not one line"
  elif ($title | length) > 120 then "title over 120 characters"
  elif ($body | length) > 4000 then "body over 4000 characters"
  elif ($title + "\n" + $body | contains("@")) then "contains @"
  elif ($title + "\n" + $body | foreign_link) then "link outside the repository"
  # Every item, so that calling a Discord quote "play" gets it nowhere.
  elif ([messages[] | runs] | map({(.): true}) | add // {}) as $said
       | any($title, $body; any(runs; $said[.])) then "quotes a Discord message"
  elif .action == "comment" and ([issue(.number) | select(.state == "OPEN" and .author == "timusus")] == [])
    then "comment target is not an open issue by timusus"
  elif .action == "create" and (.follows // 0) != 0 and ([issue(.follows)] == []) then "follows an unknown issue"
  else empty
  end
