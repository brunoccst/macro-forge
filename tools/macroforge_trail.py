"""Read the trail of a macro run (docs/run-trails.md).

The app keeps one trail file per macro run on the phone. Claude reads one with the connector's
``read_trail`` and saves the JSON lines to a file (never into a repository: it holds the user's
positions and log). This module reads such a file, plain or gzipped:

    python tools/macroforge_trail.py summary trail.jsonl[.gz]     start, end, legs per map, fallbacks, time per part
    python tools/macroforge_trail.py fallbacks trail.jsonl[.gz]   the fallbacks with their fields, one JSON line each
    python tools/macroforge_trail.py compare a.jsonl b.jsonl      two runs of one macro, part by part

One event per line: ``{"t": ms since the run started, "k": kind, ...fields}``. The core writes the
kinds ``start``, ``log``, ``status``, ``tap``, ``drag``, ``hold``, ``move``, ``back``, ``screen``,
``part`` (``{"in": path}`` entering, ``{"out": path, "ms": n}`` leaving), ``fallback``, ``fixed``
and ``end``; a game adds its own kinds.
"""
from __future__ import annotations

import argparse
import gzip
import json
import sys
from collections import Counter
from pathlib import Path
from typing import Iterable


def load(path: str | Path) -> list[dict]:
    """The events of a trail file (a line that is not JSON is skipped)."""
    p = Path(path)
    opener = gzip.open if p.suffix == ".gz" else open
    events = []
    with opener(p, "rt", encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line:
                continue
            try:
                events.append(json.loads(line))
            except ValueError:
                continue
    return events


def parts(events: Iterable[dict]) -> dict[str, dict]:
    """Time per timed part: ``{path: {"ms": total, "n": times}}`` (from the "out" events)."""
    out: dict[str, dict] = {}
    for e in events:
        if e.get("k") == "part" and "out" in e:
            d = out.setdefault(e["out"], {"ms": 0, "n": 0})
            d["ms"] += int(e.get("ms", 0))
            d["n"] += 1
    return out


def fallbacks(events: Iterable[dict]) -> list[dict]:
    return [e for e in events if e.get("k") == "fallback"]


def summary(events: list[dict]) -> str:
    start = next((e for e in events if e.get("k") == "start"), {})
    end = next((e for e in reversed(events) if e.get("k") == "end"), {})
    kinds = Counter(e.get("k") for e in events)
    lines = [f"macro: {start.get('macro', '?')}  source: {start.get('source', '?')}",
             f"length: {end.get('t', events[-1].get('t', 0) if events else 0) / 1000:.0f} s  outcome: {end.get('outcome', '?')}  reason: {end.get('reason', '?')}",
             "events: " + ", ".join(f"{k} {n}" for k, n in kinds.most_common())]
    legs = Counter((e.get("map"), e.get("name")) for e in events if e.get("k") == "leg")
    if legs:
        lines.append(f"legs: {sum(legs.values())}")
    fb = fallbacks(events)
    lines.append(f"fallbacks: {len(fb)}")
    for e in fb:
        extra = {k: v for k, v in e.items() if k not in ("t", "k", "what", "key")}
        lines.append(f"  at {e.get('t', 0) / 1000:.0f} s: {e.get('what')} {json.dumps(extra, sort_keys=True) if extra else ''}".rstrip())
    top = sorted(parts(events).items(), key=lambda kv: -kv[1]["ms"])[:8]
    if top:
        lines.append("time per part (including the parts inside):")
        lines += [f"  {v['ms'] / 1000:7.1f} s  x{v['n']}  {k}" for k, v in top]
    return "\n".join(lines)


def compare(a: list[dict], b: list[dict]) -> str:
    pa, pb = parts(a), parts(b)
    rows = []
    for k in sorted(set(pa) | set(pb), key=lambda k: -(pa.get(k, {"ms": 0})["ms"] + pb.get(k, {"ms": 0})["ms"])):
        ma, mb = pa.get(k, {"ms": 0})["ms"], pb.get(k, {"ms": 0})["ms"]
        rows.append(f"{ma / 1000:8.1f} s {mb / 1000:8.1f} s {(mb - ma) / 1000:+8.1f} s  {k}")
    return "\n".join([f"{'A':>10} {'B':>10} {'B-A':>10}  part"] + rows[:40])


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    sub = ap.add_subparsers(dest="cmd", required=True)
    sub.add_parser("summary").add_argument("trail")
    sub.add_parser("fallbacks").add_argument("trail")
    c = sub.add_parser("compare")
    c.add_argument("a")
    c.add_argument("b")
    args = ap.parse_args(argv)
    if args.cmd == "summary":
        print(summary(load(args.trail)))
    elif args.cmd == "fallbacks":
        for e in fallbacks(load(args.trail)):
            print(json.dumps(e, sort_keys=True))
    else:
        print(compare(load(args.a), load(args.b)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
