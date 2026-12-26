# Builds the digest from the renderer's blocks. Takes --slurpfile names, --argjson max (digest bytes),
# --arg now and --arg day, with -L <this directory>. Outputs {digest, refs, counts, dropped, dropped_entries,
# deferred, marks}.
include "feedback-inbox-names";

($names[0] | {play: ((.all // []) + (.play // []) | names_re), discord: ((.all // []) + (.discord // []) | names_re)}) as $n
# The last line of defence, as issues are public: an entry that still identifies someone is left out, never the run.
| def identifies:
    . as $b
    | ($b.text | test(leak))
      or ($b.text | split("\n") | map(select(startswith("> "))) | join("\n")
          | holds_name($n[$b.source]));
  map(. + {bad: identifies}) as $blocks
| [ $blocks[] | select(.bad | not) ] as $clean
# Oldest first until the next would not fit; the headings are counted for every entry, to stay under.
| (reduce ($clean | sort_by(.ts))[] as $b ({size: 300, sent: [], later: []};
     (($b.text | utf8bytelength) + (($b.heading // "") | utf8bytelength) + 4) as $cost
     | if .later == [] and (.sent == [] or .size + $cost <= $max)
       then .size += $cost | .sent += [$b.ref]
       else .later += [$b] end)) as $cut
| [ $clean[] | select(.ref | IN($cut.sent[])) ] as $sent
| def waiting($channel): [ $cut.later[] | select(.channel == $channel) | .ts ] | min;
  def count($channel): [ $sent[] | select(.channel == $channel) ] | length;
  { digest: ([ "# Shuttle Music feedback digest \($day)", "",
               "\(count("play")) Play reviews, \(count("music")) #music messages, \(count("general")) #general messages.",
               "", "## Play reviews", "" ]
             + ([ $sent[] | select(.source == "play") | .text, "" ] | if . == [] then ["None.", ""] else . end)
             + [ "## Discord", "" ]
             + ([ $sent[] | select(.source == "discord") ] | group_by(.group)
                | map(.[0].heading, .[].text, "") | if . == [] then ["None.", ""] else . end)
             | join("\n") + "\n"),
    refs: ([ $sent[] | {(.ref): {ts, source}} ] | add // {}),
    counts: {play: count("play"), music: count("music"), general: count("general")},
    dropped: ([ $blocks[] | select(.bad) ] | length),
    dropped_entries: [ $blocks[] | select(.bad)
                       | {ref, ts, source: (if .channel == "play" then "play" else "discord-" + .channel end)} ],
    deferred: ($cut.later | length),
    # Play takes its newest review's time rather than the clock, as a review can reach the API after the time it
    # carries. A channel with entries left over stops at the oldest of them.
    marks: ({ play: (waiting("play") as $w
                     | [ $blocks[] | select(.channel == "play" and ($w == null or .ts < $w)) | .ts ] | max),
              "discord-music": (waiting("music") // $now),
              "discord-general": (waiting("general") // $now) }
            | with_entries(select(.value != null))) }
