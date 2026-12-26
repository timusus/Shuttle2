# Name matching, shared so the redactor and the checks on what goes out agree.

def escape_re: gsub("(?<c>[\\\\^$.|?*+()\\[\\]{}])"; "\\" + .c);
# A whole word, where "_" does not count, so markdown emphasis cannot hide a name.
def name_re: "(?<p>^|[^\\p{L}\\p{M}\\p{N}])" + escape_re + "(?![\\p{L}\\p{M}\\p{N}])";
def redact_names($names):
  reduce ($names | unique | sort_by(-length))[] as $n (.; gsub($n | name_re; .p + "[name]"; "i"));
def holds_name($names): . as $text | any($names[]; . as $n | $text | test($n | name_re; "i"));
