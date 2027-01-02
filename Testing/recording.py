#!/usr/bin/env python3
"""Reads the recordings Testing/record.sh makes (format: network/server/recording/Recording.java, in the game's tests), and the
traces of the local player and of bodies (player/trace/PlayerTrace.java, BodyTrace.java; they go by frames instead of ticks).

  recording.py compare A B [--near METRES]   exit 0 when they are the same; else say where they part, in readable numbers; A and B
                                             can be folders: a line for each file both have, and what is missing in one
  recording.py show FILE [TICK] [--text]     the recording, or one tick of it, with its numbers readable; --text: packets as the text that is in them
  recording.py seen FILE...                  what happened in it: kinds, what they did and for how long, effects, deaths, packets, who came and went
"""

import argparse
import os
import re
import struct
import sys
from itertools import zip_longest

# Words of these lines that are numbers written as IEEE bits: everything else stays as it is.
NUMBERS = {"world": range(2, 3), "player": range(2, 6), "entity": range(3, 12), "body": range(2, 6),
           "living": (4, 8, 9, 10, 11), "drop": (4, 5)}
# StatusEffectType, by bit
EFFECTS = ("BURNING STUNNED ARMOR_BREAK BLEED ROOT EXPOSED CRIPPLE AMPLIFIED SPELLMARKED SHAKEN REVEALED FLAT_FOOTED VEILED "
           "SMOKESCREEN EYES_DARK BLIGHTED SOAKED").split()


CHANNEL = re.compile(r"(in|out)\d*")  # in, in2, in3, ...: one for each connection

trace = False  # a trace has no words that only look like numbers


def number(word):
    if len(word) == 16:
        return struct.unpack(">d", bytes.fromhex(word))[0]
    return struct.unpack(">f", bytes.fromhex(word))[0]


def is_number(line, i, word):
    return (trace or i in NUMBERS.get(line[0], ())) and re.fullmatch(r"[0-9a-f]{8}|[0-9a-f]{16}", word)


def readable(text):
    words = text.split(" ")
    return " ".join(f"{number(w):.6g}" if is_number(words, i, w) else w for i, w in enumerate(words))


def as_text(line):
    """A packet with its bytes as text: a dot for what is none."""
    words = line.split(" ")
    if len(words) != 3 or not CHANNEL.fullmatch(words[0]) or not re.fullmatch(r"([0-9a-f]{2})+", words[2]):
        return line
    return f"{words[0]} {words[1]} " + "".join(chr(b) if 32 <= b < 127 else "." for b in bytes.fromhex(words[2]))


def ticks(path):
    """[(title, [lines])]: what comes before the first tick, then each tick."""
    global trace
    parts = [("start", [])]
    with open(path) as f:
        for i, raw in enumerate(f):
            line = raw.rstrip("\n")
            if i == 0:
                trace = not line.startswith("recording ")
            if line.startswith(("tick ", "frame ")):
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
            kind = " ".join((x or y).split(" ")[: 2 if CHANNEL.fullmatch((x or y).split(" ")[0]) else 1])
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


def seen(path):
    """Counts over a recording, so that one can tell whether a scene shows what it is for."""
    kinds, kind_of, packets, blocks, players, calls, doors = {}, {}, {}, 0, {}, {}, []
    last = {}
    for title, lines in ticks(path):
        for line in lines:
            w = line.split(" ")
            if w[0] == "entity":
                n, k = w[1], kinds.setdefault(w[2], {"n": set(), "states": {}, "doing": {}, "effects": {}, "wet": 0, "air": 0, "hurt": 0, "dead": 0,
                                                     "y": [1e9, -1e9], "riding": 0, "visual": {}, "count": 1})
                kind_of[n] = k
                k["n"].add(n)
                k["states"][w[13]] = k["states"].get(w[13], 0) + 1
                k["air"] += w[12] == "0"
                y, health = number(w[4]), number(w[10])
                k["y"] = [min(k["y"][0], y), max(k["y"][1], y)]
                k["hurt"] += n in last and health < last[n]
                last[n] = health
            elif w[0] == "body":
                k = kind_of[w[1]]
                k["wet"] += w[6] == "1"
                k["dead"] += w[7] == "0"
                k["riding"] += w[10] != "-"
                if len(k["visual"]) < 12:
                    k["visual"][w[12]] = k["visual"].get(w[12], 0) + 1
            elif w[0] == "living":
                k = kind_of[w[1]]
                for i, effect in enumerate(EFFECTS):
                    if int(w[2], 16) >> i & 1:
                        k["effects"][effect] = k["effects"].get(effect, 0) + 1
                k["doing"][w[5]] = k["doing"].get(w[5], 0) + 1
            elif w[0] == "drop":
                kind_of[w[1]]["count"] = max(kind_of[w[1]]["count"], int(w[3]))
            elif w[0] == "player":
                p = players.setdefault(w[1], {"health": [1e9, -1e9], "held": 0, "boat": 0})
                h = number(w[5])
                p["health"] = [min(p["health"][0], h), max(p["health"][1], h)]
            elif w[0] in ("held", "boat"):
                players[w[1]][w[0]] += 1
            elif w[0] == "block":
                blocks += 1
            elif w[0] == "closed" or w[:2] == ["in", "do"] and w[2] in ("connect", "close"):
                doors.append(f"{title}: {' '.join(w)}".replace(": in do ", ": "))
            elif w[:2] in (["in", "do"], ["in", "set"]):
                calls[" ".join(w[1:3]) if w[1] == "do" else "set"] = calls.get(" ".join(w[1:3]) if w[1] == "do" else "set", 0) + 1
            elif CHANNEL.fullmatch(w[0]):
                packets[w[0] + " " + w[1]] = packets.get(w[0] + " " + w[1], 0) + 1

    def counts(d):
        return " ".join(f"{k}:{n}" for k, n in sorted(d.items(), key=lambda e: -e[1]))
    print(f"== {path}: {blocks} cells changed")
    for i, p in players.items():
        print(f"player {i}: health {p['health'][0]:.1f}..{p['health'][1]:.1f}, held {p['held']} ticks, in a boat {p['boat']}")
    for name, k in kinds.items():
        print(f"{name} x{len(k['n'])}: y {k['y'][0]:.1f}..{k['y'][1]:.1f}, in the air {k['air']}, in water {k['wet']}, hurt {k['hurt']}x, "
              f"dead {k['dead']}, riding {k['riding']}" + (f", up to {k['count']} in one" if k["count"] > 1 else ""))
        if set(k["states"]) != {"-"}:
            print("   states ", counts(k["states"]))
            print("   doing  ", counts(k["doing"]))
        if k["effects"]:
            print("   effects", counts(k["effects"]))
        elif set(k["states"]) == {"-"} and set(k["visual"]) != {"-"}:
            print("   visual ", counts(k["visual"]))
    if doors:
        print("came and went", "; ".join(doors))
    print("calls", counts(calls))
    print("packets", counts(packets))


def compare_folders(a, b, near):
    ours, theirs = (sorted(f for f in os.listdir(d) if f.endswith(".txt")) for d in (a, b))
    bad = 0
    for name in [f for f in ours if f in theirs]:
        with open(os.path.join(a, name), "rb") as x, open(os.path.join(b, name), "rb") as y:
            same = x.read() == y.read()
        if same:
            print(f"{name}: same")
            continue
        print(f"{name}:")
        bad += compare(os.path.join(a, name), os.path.join(b, name), near)
    for title, names in (("only in " + a, set(ours) - set(theirs)), ("only in " + b, set(theirs) - set(ours))):
        if names:
            print(title + ":", " ".join(sorted(names)))
    return 1 if bad else 0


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
    s.add_argument("--text", action="store_true", help="packets as the text that is in them")
    e = sub.add_parser("seen")
    e.add_argument("file", nargs="+")
    args = parser.parse_args()
    if args.command == "seen":
        for path in args.file:
            seen(path)
        return
    if args.command == "compare" and os.path.isdir(args.a):
        sys.exit(compare_folders(args.a, args.b, args.near))
    if args.command == "compare":
        sys.exit(compare(args.a, args.b, args.near))
    for title, lines in ticks(args.file):
        if args.tick is None or title.split(" ")[:2] in (["tick", args.tick], ["frame", args.tick]):
            print(title, *map(as_text if args.text else readable, lines), sep="\n")


if __name__ == "__main__":
    main()
