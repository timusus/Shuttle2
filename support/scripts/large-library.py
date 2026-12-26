#!/usr/bin/env python3
"""The large test library: uniquely tagged MP3s that share one set of encoded frames, and database rows for more of them.

Usage: large-library.py tar <frames.mp3> <count> <out.tar>
           writes tracks 0 to <count>, to be unpacked in <ROOT><DIR>/0
       large-library.py rows <song.db> <count>
           adds rows to the debug app's database, in which the tracks of a tar are imported, until it has <count> songs

Track i is the same whatever the count, so a bigger library is a superset of a smaller one. A row past the imported
tracks has its own tags, and a path that differs only in case from an imported file's: shared storage ignores case, so it
plays that file.
"""
import io
import random
import sqlite3
import struct
import sys
import tarfile

ROOT = "/storage/emulated/0/"
DIR = "Music/s2-seed/large"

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


def case_variant(text, n):
    """text with the case of its letters swapped where n has a bit set."""
    chars = list(text)
    for bit, at in enumerate(i for i, char in enumerate(chars) if char.isalpha()):
        if n >> bit & 1:
            chars[at] = chars[at].swapcase()
    return "".join(chars)


def copy_blocking_hash(album, disc, track):
    """The app's stored SongCopyMatcher hash (FNV-1a 64), for albums that normalising only lowercases."""
    value = 0xCBF29CE484222325
    for byte in f"{album.lower()}\0{disc}\0{track}".encode():
        value = (value ^ byte) * 0x100000001B3 % 2**64
    return value - 2**64 if value >= 2**63 else value


def add_rows(path, count):
    db = sqlite3.connect(path)
    db.row_factory = sqlite3.Row
    imported = {row["path"]: dict(row) for row in db.execute("SELECT * FROM songs")}
    originals = []
    while (row := imported.get(f"{ROOT}{DIR}/0/t{len(originals):05d}.mp3")) is not None:
        originals.append(row)
    if not originals:
        sys.exit("large-library: no imported tracks to copy")
    rows = []
    for i, (name, tags) in enumerate(tracks(len(imported), count), len(imported)):
        row = dict(originals[i % len(originals)])
        tags = dict(tags)
        genre_count = len(row["genres"].split(";"))
        track = int(tags[b"TRCK"].split("/")[0])
        row.update(
            id=None,
            name=tags[b"TIT2"],
            track=track,
            year=int(tags[b"TYER"]),
            genres=";".join([tags[b"TCON"]] * genre_count),
            path=f"{ROOT}{case_variant(DIR, i // len(originals))}/0/t{i % len(originals):05d}.mp3",
            albumArtist=tags[b"TPE2"],
            artists=tags[b"TPE1"],
            album=tags[b"TALB"],
            artistDisplay=tags[b"TPE1"],
            albumArtistDisplay=tags[b"TPE2"],
            externalId=str(1_000_000 + i),
            copyBlockingHash=copy_blocking_hash(tags[b"TALB"], row["disc"], track),
        )
        rows.append(row)
    if rows:
        columns = list(rows[0])
        db.executemany(
            f"INSERT INTO songs ({','.join(columns)}) VALUES ({','.join('?' * len(columns))})",
            [[row[column] for column in columns] for row in rows],
        )
        db.commit()
    total = db.execute("SELECT COUNT(*) FROM songs").fetchone()[0]
    db.close()
    if total != count:
        sys.exit(f"large-library: the database has {total} of {count} songs")


def write_tar(frames_path, count, out):
    with open(frames_path, "rb") as f:
        frames = f.read()
    with tarfile.open(out, "w") as tar:
        for name, tags in tracks(0, count):
            data = id3(tags) + frames
            info = tarfile.TarInfo(name)
            info.size = len(data)
            info.mtime = 1_700_000_000
            tar.addfile(info, io.BytesIO(data))


def main():
    command, args = sys.argv[1], sys.argv[2:]
    if command == "tar":
        write_tar(args[0], int(args[1]), args[2])
    elif command == "rows":
        add_rows(args[0], int(args[1]))
    else:
        sys.exit(__doc__)


if __name__ == "__main__":
    main()
