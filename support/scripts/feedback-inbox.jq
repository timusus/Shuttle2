# Renders the feedback digest from {play: [reviews], discord: [{channel, thread, msgs}]}.
# The digest feeds public issues, so only message text, stars, version, device and time leave here.
# With `--arg mode names`, prints the names that must not survive instead: {all, play, discord}, where
# play and discord hold parts of names, matched only against their own source. Needs -L <this directory>.
include "feedback-inbox-names";

# Words that would gut the text (or the placeholders) if treated as somebody's name.
def common: ["a google user", "google", "user", "tim", "name", "email", "phone", "number", "link", "mention", "channel",
  "emoji", "attachment", "cut", "redacted", "ip", "host", "the", "app", "music", "shuttle", "android", "play", "fan"];
def discord_people:
  (.discord[].msgs[]
   | (.author, (.mentions // [])[], (.referenced_message.author // empty))
   | select(.id != $owner)
   | .username, .global_name),
  # Server nicknames, and names people give themselves in the text: a few a message, as any capitalised word can
  # follow "I'm" and each one is then taken out of every entry.
  (.nicks // [])[],
  (.discord[].msgs[] | .content // ""
   | limit(3; scan("(?:[Ii][’']?m|[Ii] am|[Mm]y name is|[Nn]ame[’']s) {1,5}(\\p{Lu}\\p{Ll}{2,30})(?!\\p{Ll})")) | .[0]);
# Two characters are a whole name in some scripts.
def usable:
  (length >= 3 or (length == 2 and test("[^\\x00-\\x7f]"))) and (ascii_downcase as $n | common | index($n) | not);
def whole: [.[] | strings | gsub("^\\s+|\\s+$"; "") | select(usable)] | unique;
def trimmed: gsub("^[^\\p{L}\\p{N}]+|[^\\p{L}\\p{N}]+$"; "");
# Handles join names with punctuation or digits: john_smith, john.smith, john99. Bare numbers are not names.
def pieces:
  splits("[\\s()\\[\\]{}|/,]+") | trimmed
  | ., (gsub("(?<a>\\p{L})(?=\\p{N})"; .a + " ") | gsub("(?<b>\\p{N})(?=\\p{L})"; .b + " ")
        | splits("[\\s_.\\-]+") | trimmed);
def parts: [.[] | strings | pieces | select(test("\\p{L}") and usable)] | unique;
def names:
  [.play[] | .authorName] as $play | [discord_people] as $discord
  | {all: (($play + $discord) | whole), play: ($play | parts), discord: ($discord | parts)};

def redact:
  gsub("<a?:[A-Za-z0-9_]+:[0-9]+>"; "[emoji]")
  | gsub("<#[0-9]+>"; "[channel]")
  | gsub("<(@[!&]?|/[^<>:]*:)[0-9]+>"; "[mention]")
  | gsub(authorization("?<k>"); .k + "[redacted]")
  | gsub(credential("?<k>"); .k + "[redacted]")
  | gsub(bearer("?<k>"); .k + "[redacted]")
  | gsub("[\\p{L}\\p{N}._%+-]+[@＠][\\p{L}\\p{N}.-]+\\.\\p{L}{2,}"; "[email]")
  | gsub("(?:https?://|www\\.|" + discord_link + ")[^\\s>)]+"; "[link]"; "i")
  | gsub(home_path("?<k>"); .k + "[name]")
  | gsub("(?<p>^|[^\\p{L}\\p{N}])[@＠][\\p{L}\\p{N}_][\\p{L}\\p{N}_.]+"; .p + "[mention]")
  | gsub("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"; "[number]"; "i")
  | gsub("([0-9]{1,3}\\.){2}([0-9]{1,3}|[nx*]{1,3})\\.([0-9]{1,3}|[nx*]{1,3})"; "[ip]")
  | gsub("[A-Za-z0-9*.-]+\\.(plex\\.direct|synology\\.me|duckdns\\.org|ddns\\.net|ts\\.net)(:[0-9]+)?"; "[host]")
  | gsub("\\+[0-9][0-9 ().-]{7,}[0-9]"; "[phone]")
  | gsub("\\(?[0-9]{3}\\)?[ .-][0-9]{3}[ .-][0-9]{4}"; "[phone]")
  | gsub("(?<p>^|[^0-9.])0[0-9]{2,4}[ -][0-9]{3,4}[ -]?[0-9]{3,4}(?![0-9.])"; .p + "[phone]")
  | gsub("[0-9]{9,}"; "[number]")
  # Whatever the guard would still reject.
  | gsub(leak; "[redacted]");

# Cut after redacting, so a cut cannot leave half a name.
def quoted($names_re):
  redact | redact_names($names_re)
  # Half a placeholder would not be read as one by the leak check.
  | (if length > 1500 then (.[0:1500] | sub("\\[[a-z]{0,12}$"; "")) + " [cut]" else . end)
  | split("\n") | map("> " + .) | join("\n");
def meta($label): if . == null or . == "" then "" else ", " + $label + " " + (tostring | gsub("[\n\r]"; " ")) end;

names as $names
| if $mode == "names" then $names
  else
    # One block an entry, so that the assembly can leave any one out.
    # "user N" follows order of first appearance, shared by every channel.
    ($names.all + $names.play | names_re) as $play_names
    | ($names.all + $names.discord | names_re) as $discord_names
    | (reduce (.discord[].msgs[] | .author.id | select(. != $owner)) as $id
       ({}; if has($id) then . else .[$id] = "user \(length + 1)" end)) as $who
    | [ (.play[]
         | {ref, source: "play", channel: "play", group: 0, ts,
            text: ([ "### Play review \(.ref), \(.ts), \(.starRating) stars" + (.appVersionName | meta("version"))
                       + (.device | meta("device")),
                     (.text // "" | gsub("\t"; " ") | gsub("^\\s+|\\s+$"; "") | quoted($play_names)) ]
                   | join("\n"))}),
        (.discord | to_entries[] | .key as $group | .value
         | .channel as $channel | ("### #\($channel)" + (if .thread then " (thread)" else "" end)) as $heading
         | .msgs[]
         | (.attachments // [] | length) as $files
         | {ref, source: "discord", channel: $channel, group: ($group + 1), heading: $heading,
            ts: (.timestamp[0:19] + "Z"),
            text: ([ "\(.ref) \(.timestamp[0:16])Z " + (if .author.id == $owner then "Tim" else $who[.author.id] end)
                       + (if $files > 0 then " (\($files) attachment\(if $files > 1 then "s" else "" end))" else "" end),
                     (.content // "" | quoted($discord_names)) ]
                   | join("\n"))}) ]
  end
