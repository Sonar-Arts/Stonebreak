#!/usr/bin/env python3
"""Reads the recordings Testing/record.sh makes (format: network/server/recording/Recording.java, in the game's tests).

  recording.py compare A B [--near METRES]   exit 0 when they are the same; else say where they part, in readable numbers
  recording.py show FILE [TICK]              the recording, or one tick of it, with its numbers readable
"""

import argparse
import re
import struct
import sys
from itertools import zip_longest

# Words of these lines that are numbers written as IEEE bits: everything else stays as it is.
NUMBERS = {"world": range(2, 3), "player": range(2, 6), "entity": range(3, 12)}


def number(word):
    if len(word) == 16:
        return struct.unpack(">d", bytes.fromhex(word))[0]
    return struct.unpack(">f", bytes.fromhex(word))[0]


def is_number(line, i, word):
    return i in NUMBERS.get(line[0], ()) and re.fullmatch(r"[0-9a-f]{8}|[0-9a-f]{16}", word)


def readable(text):
    words = text.split(" ")
    return " ".join(f"{number(w):.6g}" if is_number(words, i, w) else w for i, w in enumerate(words))


def ticks(path):
    """[(title, [lines])]: what comes before the first tick, then each tick."""
    parts = [("start", [])]
    with open(path) as f:
        for raw in f:
            line = raw.rstrip("\n")
            if line.startswith("tick "):
                parts.append((line, []))
            else:
                parts[-1][1].append(line)
    return parts


def far(a, b, near):
    """Whether two lines differ by more than ``near`` in some number, or in anything that is not a number."""
    a, b = a.split(" "), b.split(" ")
    if len(a) != len(b):
        return True
    for i, (x, y) in enumerate(zip(a, b)):
        if x != y and not (is_number(a, i, x) and is_number(b, i, y) and abs(number(x) - number(y)) <= near):
            return True
    return False


def compare(path_a, path_b, near):
    a, b = ticks(path_a), ticks(path_b)
    kinds, first, bad_ticks = {}, None, 0
    for (title, la), (_, lb) in zip_longest(a, b, fillvalue=("(missing)", [])):
        pairs = [(x, y) for x, y in zip_longest(la, lb, fillvalue="") if x != y and (near is None or far(x, y, near))]
        if not pairs:
            continue
        bad_ticks += 1
        for x, y in pairs:
            kind = " ".join((x or y).split(" ")[: 2 if (x or y).startswith(("out", "in")) else 1])
            kinds[kind] = kinds.get(kind, 0) + 1
        first = first or (title, pairs)
    if len(a) != len(b):
        print(f"{len(a) - 1} ticks against {len(b) - 1}")
    if first is None and len(a) == len(b):
        print(f"same: {len(a) - 1} ticks")
        return 0
    if first:
        print(f"first difference at {first[0]}:")
        for x, y in first[1][:10]:
            print(f"  < {readable(x)[:300]}\n  > {readable(y)[:300]}")
        print(f"{bad_ticks} of {max(len(a), len(b)) - 1} ticks differ: "
              + ", ".join(f"{n} {k}" for k, n in sorted(kinds.items(), key=lambda e: -e[1])))
    return 1


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="command", required=True)
    c = sub.add_parser("compare")
    c.add_argument("a")
    c.add_argument("b")
    c.add_argument("--near", type=float, help="let numbers differ by this much")
    s = sub.add_parser("show")
    s.add_argument("file")
    s.add_argument("tick", nargs="?")
    args = parser.parse_args()
    if args.command == "compare":
        sys.exit(compare(args.a, args.b, args.near))
    for title, lines in ticks(args.file):
        if args.tick is None or title == f"tick {args.tick}":
            print(title, *map(readable, lines), sep="\n")


if __name__ == "__main__":
    main()
