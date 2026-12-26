"""The table's two steps around Kuro.java: `words <ipadic> <words.txt>` and `table <ipadic> <readings.tsv> <out>`."""

import collections
import csv
import glob
import re
import struct
import sys
import unicodedata
import zlib

KANA = "のをがはにとへもなでやいくるしっれきえかみけせりちたびめまつうさわんらよこそげじぶむねばぎ"
# The reader never matches a longer prefix.
MAX_KEY = 12
# Every BLOCK-th entry is written whole, so the reader can binary search without unpacking the table.
BLOCK = 16


def nfkc(s):
    return unicodedata.normalize("NFKC", s).strip()


def hiragana(s):
    s = unicodedata.normalize("NFKC", s)
    s = "".join(chr(ord(c) - 0x60) if 0x30A1 <= ord(c) <= 0x30F6 else c for c in s)
    return re.sub(r"[^\u3041-\u3096ー]", "", s)


def is_kanji(c):
    return "\u4e00" <= c <= "\u9fff" or "\u3400" <= c <= "\u4dbf" or c == "々"


def ipadic_words(ipadic):
    words = set()
    for path in sorted(glob.glob(ipadic + "/*.csv")):
        with open(path, encoding="euc_jp", newline="") as f:
            for row in csv.reader(f):
                word = nfkc(row[0])
                if word and hiragana(row[11]) and is_kanji(word[0]) and row[5] != "接尾" and row[6] != "接尾":
                    words.add(word)
    if not words:
        sys.exit("no IPADIC words in " + ipadic)
    return words


def common_followers(words):
    """The kanji that most often come second in a word."""
    counts = collections.Counter(w[1] for w in words if len(w) > 1 and is_kanji(w[1]))
    return [k for k, _ in sorted(counts.items(), key=lambda item: (-item[1], item[0]))[:12]]


def write_words(ipadic, out):
    words = ipadic_words(ipadic)
    followers = common_followers(words)
    firsts = {w[0] for w in words}
    contexts = {k + c for k in firsts for c in [*KANA, *followers]} | firsts
    with open(out, "w", encoding="utf8", newline="\n") as f:
        f.writelines(w + "\n" for w in sorted(words | contexts))


def look(table, s):
    for i in range(min(len(s), MAX_KEY), 0, -1):
        if s[:i] in table:
            return table[s[:i]]


def build(words, readings):
    followers = common_followers(words)
    table = {}
    # A kanji's own entry is what it mostly reads as before another character; `$` holds its reading on its own.
    for k in sorted({w[0] for w in words}):
        votes = collections.Counter(readings[k + x] for x in followers if k + x in readings and k + x not in words)
        votes[readings.get(k, "")] += 0.5
        value = votes.most_common(1)[0][0]
        if value:
            table[k] = value
        if readings.get(k, value) != value:
            table[k + "$"] = readings[k]
    # Longer words are kept only where the prefixes already in the table get them wrong.
    for w in sorted(readings, key=len):
        if 1 < len(w) <= MAX_KEY and not (w not in words and is_kanji(w[1])) and look(table, w) != readings[w]:
            table[w] = readings[w]
    return table


def encode(table):
    raw = bytearray()
    previous = ""
    for i, key in enumerate(sorted(table)):
        assert max(key) <= "\uffff" and len(key) <= MAX_KEY, key
        shared = 0
        if i % BLOCK:
            while shared < min(len(key), len(previous)) and key[shared] == previous[shared]:
                shared += 1
        value = table[key]
        assert all("\u3041" <= c <= "\u3096" or c == "ー" for c in value), value
        raw.append(shared << 4 | len(key) - shared)
        raw += key[shared:].encode("utf-16-le")
        # Both bytes are the low byte of a U+30xx code point; 0 pads a one-kana reading.
        raw += bytes(ord(c) & 0xFF for c in value).ljust(2, b"\0")
        previous = key
    return struct.pack(">I", len(raw)) + zlib.compress(bytes(raw), 9)


def write_table(ipadic, readings_path, out):
    with open(readings_path, encoding="utf8") as f:
        pairs = (line.rstrip("\n").split("\t") for line in f)
        readings = {word: hiragana(reading)[:2] for word, reading in pairs if hiragana(reading)}
    table = build(ipadic_words(ipadic), readings)
    data = encode(table)
    with open(out, "wb") as f:
        f.write(data)
    print(f"{len(table)} entries, {struct.unpack('>I', data[:4])[0]} bytes raw, {len(data)} bytes written to {out}")


if __name__ == "__main__":
    {"words": write_words, "table": write_table}[sys.argv[1]](*sys.argv[2:])
