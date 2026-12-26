# Renders the feedback digest from {play: [reviews], discord: [{channel, thread, msgs}]}.
# The digest feeds public issues, so only message text, stars, version, device and time leave here.
# With `--arg mode names`, prints the names that must not survive instead.

# Words that would gut the text (or the placeholders) if treated as somebody's name.
def common: ["a google user", "google", "user", "tim", "name", "email", "phone", "number", "link", "mention", "channel",
  "emoji", "attachment", "the", "app", "music", "shuttle", "android", "play", "fan"];
def people:
  (.play[] | .authorName),
  (.discord[].msgs[]
   | (.author, (.mentions // [])[], (.referenced_message.author // empty))
   | select(.id != $owner)
   | .username, .global_name),
  # Server nicknames, and names people give themselves in the text.
  (.nicks // [])[],
  (.discord[].msgs[] | .content // ""
   | scan("(?:[Ii][’']?m|[Ii] am|[Mm]y name is|[Nn]ame[’']s) +(\\p{Lu}\\p{Ll}{2,})") | .[0]);
def names:
  [ people | strings | gsub("^\\s+|\\s+$"; "") | ., (split(" ") | .[0] // empty)
    | select(length >= 3 and (ascii_downcase as $n | common | index($n) | not)) ]
  | unique | sort_by(-length);

def escape_re: gsub("(?<c>[\\\\^$.|?*+()\\[\\]{}])"; "\\" + .c);
def redact($names):
  gsub("<a?:[A-Za-z0-9_]+:[0-9]+>"; "[emoji]")
  | gsub("<#[0-9]+>"; "[channel]")
  | gsub("<(@[!&]?|/[^<>:]*:)[0-9]+>"; "[mention]")
  | gsub("[\\p{L}\\p{N}._%+-]+@[\\p{L}\\p{N}.-]+\\.\\p{L}{2,}"; "[email]")
  | gsub("(https?://|www\\.|discord\\.gg/)[^\\s>)]+"; "[link]"; "i")
  | gsub("(?<p>^|[^\\p{L}\\p{N}])@[\\p{L}\\p{N}_][\\p{L}\\p{N}_.]+"; .p + "[mention]")
  | gsub("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"; "[number]"; "i")
  | gsub("([0-9]{1,3}\\.){2}([0-9]{1,3}|[nx*]{1,3})\\.([0-9]{1,3}|[nx*]{1,3})"; "[ip]")
  | gsub("[A-Za-z0-9*.-]+\\.(plex\\.direct|synology\\.me|duckdns\\.org|ddns\\.net|ts\\.net)(:[0-9]+)?"; "[host]")
  | gsub("\\+[0-9][0-9 ().-]{7,}[0-9]"; "[phone]")
  | gsub("\\(?[0-9]{3}\\)?[ .-][0-9]{3}[ .-][0-9]{4}"; "[phone]")
  | gsub("(?<p>^|[^0-9.])0[0-9]{2,4}[ -][0-9]{3,4}[ -]?[0-9]{3,4}(?![0-9.])"; .p + "[phone]")
  | gsub("[0-9]{9,}"; "[number]")
  | reduce $names[] as $n (.;
      gsub("(?<p>^|[^\\p{L}\\p{N}_])" + ($n | escape_re) + "(?![\\p{L}\\p{N}_])"; .p + "[name]"; "i"));

def quoted($names): redact($names) | split("\n") | map("> " + .) | join("\n");
def meta($label): if . == null or . == "" then "" else ", " + $label + " " + (tostring | gsub("[\n\r]"; " ")) end;

names as $names
| if $mode == "names" then $names[]
  else
    # "user N" follows order of first appearance, shared by every channel.
    (reduce (.discord[].msgs[] | .author.id | select(. != $owner)) as $id
       ({}; if has($id) then . else .[$id] = "user \(length + 1)" end)) as $who
    | "## Play reviews",
      "",
      (if .play == [] then "None.", "" else
        (.play[]
         | "### Play review, \(.ts), \(.starRating) stars" + (.appVersionName | meta("version")) + (.device | meta("device")),
           (.text // "" | gsub("\t"; " ") | gsub("^\\s+|\\s+$"; "") | quoted($names)),
           "") end),
      "## Discord",
      "",
      (if all(.discord[]; .msgs == []) then "None.", "" else
        (.discord[] | select(.msgs != [])
         | "### #\(.channel)" + (if .thread then " (thread)" else "" end),
           (.msgs[]
            | (.attachments // [] | length) as $files
            | "\(.timestamp[0:16])Z \(if .author.id == $owner then "Tim" else $who[.author.id] end)"
              + (if $files > 0 then " (\($files) attachment\(if $files > 1 then "s" else "" end))" else "" end),
              (.content // "" | quoted($names))),
           "") end)
  end
