# What identifies someone, shared so the redactor and the checks on what goes out agree.

# Addresses, Discord ids and mentions, IPs and phone numbers.
def leak:
  "[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}|<[@#][!&]?[0-9]+>|[0-9]{15,}|([0-9]{1,3}\\.){3}[0-9]{1,3}"
  + "|\\+[0-9][0-9 ().-]{7,}[0-9]|\\(?[0-9]{3}\\)?[ .-][0-9]{3}[ .-][0-9]{4}";

# A name of punctuation alone would match inside ordinary text.
def matchable: [.[] | select(test("[\\p{L}\\p{N}]"))];
def escape_re: gsub("(?<c>[\\\\^$.|?*+()\\[\\]{}])"; "\\" + .c);
# A whole word, where "_" does not count, so markdown emphasis cannot hide a name.
def name_re: "(?<p>^|[^\\p{L}\\p{M}\\p{N}])" + escape_re + "(?![\\p{L}\\p{M}\\p{N}])";
def redact_names($names):
  reduce ($names | matchable | unique | sort_by(-length))[] as $n (.; gsub($n | name_re; .p + "[name]"; "i"));
def holds_name($names): . as $text | any(($names | matchable)[]; . as $n | $text | test($n | name_re; "i"));
