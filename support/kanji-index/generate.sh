#!/usr/bin/env bash
# Rebuilds the kanji reading table (README.md). Downloads and work files stay under build/kanji-index.
set -euo pipefail

cd "$(dirname "$0")/../.."
here="$PWD/support/kanji-index"
work="$PWD/build/kanji-index"
out="$PWD/android/domain/src/commonMain/resources/com/simplecityapps/shuttle/sorting/kanji-readings.bin"
maven=https://repo1.maven.org/maven2/com/atilika/kuromoji
ipadic=mecab-ipadic-2.7.0-20070801

# fetch <url> <sha256>
fetch() {
    local file="$work/dl/${1##*/}"
    [[ -f "$file" ]] || curl -fsSL -o "$file" "$1"
    echo "$2  $file" | shasum -a 256 -c - >/dev/null
}

mkdir -p "$work/dl" "$(dirname "$out")"
fetch "$maven/kuromoji-core/0.9.0/kuromoji-core-0.9.0.jar" 9dec317cab2879474d39bffea4f3f481288d87952c9b5e19d6897b0d5e0d3613
fetch "$maven/kuromoji-ipadic/0.9.0/kuromoji-ipadic-0.9.0.jar" 24909fd751c0b439f7af5131b080eb65bc85062f0c4977ca4a71c76abe74e0b6
fetch "https://downloads.sourceforge.net/project/mecab/mecab-ipadic/2.7.0-20070801/$ipadic.tar.gz" b62f527d881c504576baed9c6ef6561554658b175ce6ae0096a60307e49e3523
tar -xzf "$work/dl/$ipadic.tar.gz" -C "$work/dl"

python3 -I "$here/generate.py" words "$work/dl/$ipadic" "$work/words.txt"
java -cp "$work/dl/kuromoji-core-0.9.0.jar:$work/dl/kuromoji-ipadic-0.9.0.jar" "$here/Kuro.java" "$work/words.txt" "$work/readings.tsv"
python3 -I "$here/generate.py" table "$work/dl/$ipadic" "$work/readings.tsv" "$out"
