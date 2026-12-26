#!/usr/bin/env python3
"""Shallow size by class of an Android heap dump's app heap (zygote and image objects are left out).

Usage: hprof-histogram.py <dump.hprof> [rows]
"""
import mmap
import struct
import sys
from collections import Counter

# hprof basic types: object, boolean, char, float, double, byte, short, int, long
SIZES = {2: 4, 4: 1, 5: 2, 6: 4, 7: 8, 8: 1, 9: 2, 10: 4, 11: 8}
NAMES = {4: "boolean[]", 5: "char[]", 6: "float[]", 7: "double[]", 8: "byte[]", 9: "short[]", 10: "int[]", 11: "long[]"}
# Sub-records that are only roots or markers: tag -> length
ROOTS = {0xFF: 4, 0x01: 8, 0x02: 12, 0x03: 12, 0x04: 8, 0x05: 4, 0x06: 8, 0x07: 4, 0x08: 12,
         0x89: 4, 0x8A: 4, 0x8B: 4, 0x8C: 4, 0x8D: 4, 0x8E: 12, 0x90: 4}
ARRAY_HEADER = 12


def main():
    path, rows = sys.argv[1], int(sys.argv[2]) if len(sys.argv) > 2 else 25
    with open(path, "rb") as f:
        data = mmap.mmap(f.fileno(), 0, access=mmap.ACCESS_READ)
    u4 = lambda at: struct.unpack_from(">I", data, at)[0]
    u2 = lambda at: struct.unpack_from(">H", data, at)[0]
    pos = data.find(b"\0") + 1
    if u4(pos) != 4:
        sys.exit("expected 4-byte ids")
    pos += 12

    strings, class_names, instance_sizes = {}, {}, {}
    counts, sizes = Counter(), Counter()
    app = True

    def add(key, size):
        if app:
            counts[key] += 1
            sizes[key] += size

    while pos < len(data):
        tag, length = data[pos], u4(pos + 5)
        pos += 9
        end = pos + length
        if tag == 0x01:
            strings[u4(pos)] = data[pos + 4:end].decode("utf-8", "replace")
        elif tag == 0x02:
            class_names[u4(pos + 4)] = u4(pos + 12)
        elif tag in (0x0C, 0x1C):
            while pos < end:
                sub = data[pos]
                pos += 1
                if sub in ROOTS:
                    pos += ROOTS[sub]
                elif sub == 0xFE:
                    app = strings.get(u4(pos + 4)) == "app"
                    pos += 8
                elif sub == 0x20:
                    instance_sizes[u4(pos)] = u4(pos + 32)
                    at = pos + 36
                    for _ in range(u2(at)):
                        at += 3 + SIZES[data[at + 4]]
                    at += 2
                    statics = u2(at)
                    at += 2
                    for _ in range(statics):
                        at += 5 + SIZES[data[at + 4]]
                    pos = at + 2 + u2(at) * 5
                elif sub == 0x21:
                    cls = u4(pos + 8)
                    add(cls, instance_sizes.get(cls, 0))
                    pos += 16 + u4(pos + 12)
                elif sub == 0x22:
                    n, cls = u4(pos + 8), u4(pos + 12)
                    add(cls, ARRAY_HEADER + 4 * n)
                    pos += 16 + 4 * n
                elif sub in (0x23, 0xC3):
                    n, kind = u4(pos + 8), data[pos + 12]
                    add(NAMES[kind], ARRAY_HEADER + SIZES[kind] * n)
                    pos += 13 + (SIZES[kind] * n if sub == 0x23 else 0)
                else:
                    sys.exit(f"unknown heap sub-record 0x{sub:02x} at {pos - 1}")
        pos = end

    total = sum(sizes.values())
    print(f"app heap, shallow: {total / 1048576:.1f} MB in {sum(counts.values())} objects")
    print(f"{'MB':>7}  {'objects':>9}  class")
    for key, size in sizes.most_common(rows):
        name = key if isinstance(key, str) else strings.get(class_names.get(key), hex(key))
        print(f"{size / 1048576:7.2f}  {counts[key]:9d}  {name}")


if __name__ == "__main__":
    main()
