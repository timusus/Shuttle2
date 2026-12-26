#!/usr/bin/env python3
"""Writes a tar of uniquely tagged MP3s, tracks <start> to <end>, that share one set of encoded frames.

Usage: large-library.py <frames.mp3> <start> <end> <out.tar>

Track i is the same whatever the range, so a bigger library is a superset of a smaller one.
"""
import io
import random
import struct
import sys
import tarfile

TRACKS_PER_ALBUM = 10
ALBUMS_PER_ARTIST = 4
WORDS = (
    "amber atlas autumn bright canyon cedar circle clouds coastal copper distant drifting echo ember evening fading "
    "field frost garden glass golden harbour hollow horizon island lantern late letters light meadow midnight mirror "
    "morning mountain night ocean orchard paper quiet rain river road salt shadow silver slow south spring station "
    "stone summer tide valley violet water western window winter"
).split()
NON_ASCII = ["Café", "Ångström", "Señor", "Über", "Straße", "Déjà", "Ōkami", "Björk", "Жизнь", "東京", "서울", "Ελπίδα"]
GENRES = ["Ambient", "Rock", "Jazz", "Folk", "Electronic", "Classical", "Hip-Hop", "Pop", "Soul", "Metal"]


def phrase(rng, shortest, longest):
    words = [rng.choice(WORDS).capitalize() for _ in range(rng.randint(shortest, longest))]
    if rng.random() < 0.12:
        words[rng.randrange(len(words))] = rng.choice(NON_ASCII)
    return " ".join(words)


def frame(name, text):
    body = b"\x01" + text.encode("utf-16")
    return name + struct.pack(">I", len(body)) + b"\x00\x00" + body


def id3(tags):
    body = b"".join(frame(name, text) for name, text in tags)
    size = bytes((len(body) >> shift) & 0x7F for shift in (21, 14, 7, 0))
    return b"ID3\x03\x00\x00" + size + body


def tracks(start, end):
    for i in range(start, end):
        album = i // TRACKS_PER_ALBUM
        artist = album // ALBUMS_PER_ARTIST
        number = i % TRACKS_PER_ALBUM + 1
        artist_rng, album_rng, song_rng = (random.Random(f"{kind}-{n}") for kind, n in (("artist", artist), ("album", album), ("song", i)))
        artist_name = f"{phrase(artist_rng, 1, 3)} {artist + 1}"
        length = 12 if song_rng.random() < 0.05 else 6
        yield f"t{i:05d}.mp3", [
            (b"TIT2", f"{phrase(song_rng, 1, length)} {i + 1}"),
            (b"TPE1", artist_name),
            (b"TPE2", artist_name),
            (b"TALB", f"{phrase(album_rng, 1, 4)} {album + 1}"),
            (b"TRCK", f"{number}/{TRACKS_PER_ALBUM}"),
            (b"TPOS", "1/1"),
            (b"TYER", str(1960 + album_rng.randrange(65))),
            (b"TCON", album_rng.choice(GENRES)),
        ]


def main():
    frames_path, start, end, out = sys.argv[1], int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
    with open(frames_path, "rb") as f:
        frames = f.read()
    with tarfile.open(out, "w") as tar:
        for name, tags in tracks(start, end):
            data = id3(tags) + frames
            info = tarfile.TarInfo(name)
            info.size = len(data)
            info.mtime = 1_700_000_000
            tar.addfile(info, io.BytesIO(data))


if __name__ == "__main__":
    main()
