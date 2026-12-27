#!/usr/bin/env python3
"""Byte-wise diff of two NemuriLink session JSON exports (calibration tool).

Usage: dump_diff.py OLD.json NEW.json [--max-ranges N]

Mirrors the in-app DumpDiff: tap -> change one thing -> tap again -> see
which byte ranges moved. Only positions valid in both dumps are compared;
positions valid in only one side are reported as changed ('--' hex).
"""
import argparse
import json
import sys


def load(path):
    with open(path, encoding="utf-8") as f:
        s = json.load(f)
    dump = bytes.fromhex(s.get("dumpHex") or "")
    valid_raw = bytes.fromhex(s.get("validHex") or "")
    valid = [b != 0 for b in valid_raw]
    return s, dump, valid


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("old")
    ap.add_argument("new")
    ap.add_argument("--max-ranges", type=int, default=60)
    args = ap.parse_args()

    old_s, a, av = load(args.old)
    new_s, b, bv = load(args.new)
    print(f"old: {old_s.get('id')} {old_s.get('date')} knownAnswers={old_s.get('knownAnswers')}")
    print(f"new: {new_s.get('id')} {new_s.get('date')} knownAnswers={new_s.get('knownAnswers')}")
    if old_s.get("dumpBaseAddress") != new_s.get("dumpBaseAddress"):
        print("WARNING: dumpBaseAddress differs; comparing by dump offset")

    n = max(len(a), len(b))

    def ok(valid, i):
        return i < len(valid) and valid[i]

    def differs(i):
        ao, bo = ok(av, i), ok(bv, i)
        if ao and bo:
            return a[i] != b[i]
        return ao != bo

    compared = sum(1 for i in range(n) if ok(av, i) and ok(bv, i))
    ranges = []
    i = 0
    while i < n:
        if not differs(i):
            i += 1
            continue
        start = i
        while i < n and differs(i):
            i += 1
        ranges.append((start, i - start))

    changed = sum(length for _, length in ranges)
    print(f"compared {compared} bytes / changed {changed} bytes / {len(ranges)} ranges")
    for offset, length in ranges[: args.max_ranges]:
        def side(data, valid):
            return " ".join(
                f"{data[j]:02X}" if ok(valid, j) else "--"
                for j in range(offset, offset + length)
            )
        print(f"offset {offset} (0x{offset:x}) len {length}")
        print(f"  old: {side(a, av)[:200]}")
        print(f"  new: {side(b, bv)[:200]}")
    if len(ranges) > args.max_ranges:
        print(f"... and {len(ranges) - args.max_ranges} more ranges")
    if not ranges:
        print("no changes in valid range")
    return 0


if __name__ == "__main__":
    sys.exit(main())
