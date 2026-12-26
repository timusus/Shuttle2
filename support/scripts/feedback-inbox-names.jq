# What identifies someone, shared so the redactor and the checks on what goes out agree.

# Patterns below that keep part of what they match take the opening of that group: "?<k>" to name it, "?:" not to.
# Repeats are bounded, as strangers choose the text.
# What the redactor leaves behind, such as [redacted] or [email].
def placeholder: "\\[[a-z]{2,12}\\]";
# A value after a word such as token or password: k=v, k: v, "k":"v", k%3Dv, and "k is v" where v has a digit.
def credential($keep):
  "(\($keep)(?i:(?:api[ _-]?key|token|pass(?:word|wd|phrase|code)|pwd|secret|bearer)s?)"
  + "(?:\\\\{0,3}[\"'`]?[ \\t]{0,20}(?:=>?|:|%3[Dd])[ \\t]{0,20}"
  + "|[ \\t]{1,5}(?i:is|was)[ \\t]{1,5}(?=\\S{0,40}[0-9])(?=\\S{6})))"
  + "(?:\\\\{0,3}(?<q>[\"'`])(?!" + placeholder + ")(?:(?!\\k<q>)[^\\n]){1,1000}"
  + "|(?!\\\\{0,3}[\"'`]|[ \\t]|" + placeholder + ")\\S{1,1000})";
# The scheme comes before the secret here, so the rest of the line goes.
def authorization($keep):
  "(\($keep)(?i:authorization)\\\\{0,3}[\"'`]?[ \\t]{0,20}(?:=>?|:|%3[Dd])[ \\t]{0,20})(?![ \\t]|" + placeholder + ")[^\\n]{1,1000}";
def bearer($keep):
  "(\($keep)(?i:bearer)[ \\t]{1,5})(?:(?=[A-Za-z0-9._~+/=-]{0,200}[0-9])[A-Za-z0-9._~+/=-]{6,1000}|[A-Za-z0-9._~+/=-]{16,1000})";
# 20 or more letters and digits mixed as no class name, file name or slug mixes them.
def key_run:
  "(?:v[78]a|m4[ab])(?![a-z0-9])|[a-z]{1,30}[0-9]{0,6}|[0-9]{1,20}[a-z]{0,4}(?![a-z0-9])" as $lower
  | "Mp[34]|M4[ab]|Ac[34]|Id3|[A-Z]{1,8}(?:[a-z]{2,30}[0-9]{0,4}|[0-9]{1,4}|(?![a-z0-9]))" as $word
  | "(?>(?:\($lower))?(?:\($word)){0,20})" as $part
  | "(?<![A-Za-z0-9_-])(?!(?>(?:\($part)[_-]{1,5}){0,40})\($part)(?![A-Za-z0-9_-]))"
    + "(?=[A-Za-z0-9_-]{0,200}[0-9])(?=[A-Za-z0-9_-]{0,200}[A-Za-z])[A-Za-z0-9_-]{20,}";
def home_path($keep): "(\($keep)[/\\\\](?:Users|home)[/\\\\]{1,2})(?!" + placeholder + ")[^/\\\\\\s]{1,64}";
def ipv6:
  "[0-9A-Fa-f]{1,4}" as $h
  | "(?<![0-9A-Za-z:.])(?:(?:\($h):){5,7}\($h)|(?=[0-9A-Fa-f:]{0,45}[0-9])\($h)(?::\($h)){0,6}::(?:\($h)(?::\($h)){0,6})?)"
    + "(?![0-9A-Za-z:])";

# Addresses, Discord ids and mentions, IPs, phone numbers, credentials and home folders.
def leak:
  "[A-Za-z0-9._%+-]+[@＠][A-Za-z0-9.-]+\\.[A-Za-z]{2,}|<[@#][!&]?[0-9]+>|[0-9]{15,}|([0-9]{1,3}\\.){3}[0-9]{1,3}"
  + "|\\+[0-9][0-9 ().-]{7,}[0-9]|\\(?[0-9]{3}\\)?[ .-][0-9]{3}[ .-][0-9]{4}"
  + "|" + ([credential("?:"), authorization("?:"), bearer("?:"), key_run, home_path("?:"), ipv6] | join("|"));

# Discord links without a scheme, which the usual link patterns miss.
def discord_link: "(?:[a-z0-9-]{1,30}\\.){0,3}(?:discord(?:app)?\\.(?:com|net|gg)|dsc\\.gg)/";

# A name of punctuation alone would match inside ordinary text.
def matchable: [.[] | select(test("[\\p{L}\\p{N}]"))];
def escape_re: gsub("(?<c>[\\\\^$.|?*+()\\[\\]{}])"; "\\" + .c);
# One pattern for a whole list of names, longest first, so that a part never wins over the full name. A name counts as a
# whole word, where "_" does not count, so markdown emphasis cannot hide it. No names give a pattern that never matches.
# Letters of varying folded length are not allowed in a look-behind that ignores case, hence (?-i:).
def names_re:
  matchable | unique | sort_by(-length) | map(escape_re)
  | if . == [] then "(?!)" else "(?-i:(?<![\\p{L}\\p{M}\\p{N}]))(?:" + join("|") + ")(?![\\p{L}\\p{M}\\p{N}])" end;
def redact_names($re): gsub($re; "[name]"; "i");
def holds_name($re): test($re; "i");
