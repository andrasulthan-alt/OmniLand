#!/usr/bin/env python3
"""Counts album-art coloured pixels inside the island on a screenshot.

    python3 scripts/art-check.py <screenshot.png> <left> <top> <right> <bottom>

The stand-in music player's album art is an orange-to-purple gradient, a colour
nothing else on the idle island has (it is black with white icons). Prints the
number of such pixels in the box; exits 0 when there are enough to say the art
(or the music view coloured from it) is showing, 1 otherwise.

Plain Python (no Pillow): reads the 8-bit RGB/RGBA PNGs `screencap -p` writes.
"""

import struct
import sys
import zlib

MIN_PIXELS = 40


def read_png(path):
    with open(path, "rb") as f:
        data = f.read()
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError("not a PNG")
    pos, idat, width, height, ctype = 8, b"", 0, 0, 0
    while pos < len(data):
        length, kind = struct.unpack(">I4s", data[pos : pos + 8])
        body = data[pos + 8 : pos + 8 + length]
        if kind == b"IHDR":
            width, height, depth, ctype, _, _, interlace = struct.unpack(">IIBBBBB", body)
            if depth != 8 or ctype not in (2, 6) or interlace:
                raise ValueError("unsupported PNG format")
        elif kind == b"IDAT":
            idat += body
        elif kind == b"IEND":
            break
        pos += 12 + length
    bpp = 4 if ctype == 6 else 3
    raw = zlib.decompress(idat)
    stride = width * bpp
    rows, prev = [], bytearray(stride)
    i = 0
    for _ in range(height):
        f = raw[i]
        line = bytearray(raw[i + 1 : i + 1 + stride])
        i += 1 + stride
        for x in range(stride):
            a = line[x - bpp] if x >= bpp else 0
            b = prev[x]
            c = prev[x - bpp] if x >= bpp else 0
            if f == 1:
                line[x] = (line[x] + a) & 255
            elif f == 2:
                line[x] = (line[x] + b) & 255
            elif f == 3:
                line[x] = (line[x] + ((a + b) >> 1)) & 255
            elif f == 4:
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                pr = a if pa <= pb and pa <= pc else (b if pb <= pc else c)
                line[x] = (line[x] + pr) & 255
        rows.append(line)
        prev = line
    return width, height, bpp, rows


def art_like(r, g, b):
    # Orange (255,106,0) to purple (138,43,226): red well above green, never grey.
    return r >= 120 and r - g >= 60 and g <= 150


def main():
    path = sys.argv[1]
    left, top, right, bottom = (int(v) for v in sys.argv[2:6])
    width, height, bpp, rows = read_png(path)
    left, top = max(0, left), max(0, top)
    right, bottom = min(width, right), min(height, bottom)
    count = 0
    for y in range(top, bottom):
        row = rows[y]
        for x in range(left, right):
            o = x * bpp
            if art_like(row[o], row[o + 1], row[o + 2]):
                count += 1
    print(count)
    return 0 if count >= MIN_PIXELS else 1


if __name__ == "__main__":
    sys.exit(main())
