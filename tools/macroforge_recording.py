"""Split a recording of a run played by hand into taps, holds, flicks and turning swipes.

The app's recorder (docs/recording.md) keeps the user's touches on the phone. Claude reads them
with the connector's ``read_recording`` and saves that JSON to a file (never into a repository:
the frames and the touches are the user's account). This module reads that file:

    python tools/macroforge_recording.py summary recording.json     one line per move
    python tools/macroforge_recording.py steps recording.json       the same as JSON (``--timeline`` adds banner lines)
    python tools/macroforge_recording.py legs recording.json        the run cut into legs, each with its time
    python tools/macroforge_recording.py compare recording.json run.json --map names.json
                                                                     manual time against a macro run, leg by leg

recording.json (version 2)::

    {"version": 2, "name": "dungeon-map-1", "screen": [2400, 1080], "end_ms": 61000,
     "gestures": [{"i": 0, "down_ms": 1830, "gap_ms": 1830, "dur_ms": 70, "label": "Open",
                   "frame": "frames/f0001500.jpg", "points": [[0, 0.4121, 0.0611], [70, 0.4121, 0.0611]]}, ...],
     "lines": [{"ms": 9100, "text": "Obtained a thing", "x": 0.5, "y": 0.3}],
     "map_views": [{"ms": 20400, "frame": "frames/f0020500.jpg"}]}

``points`` are ``[ms since the press, x, y]`` with x, y as fractions of the screen. ``gap_ms`` is
the pause before the move, ``label`` the text under a tap (OCR on the phone), ``lines`` the text
lines that matched the game profile's ``recording.text`` with the time they showed.

What this module makes of it:

- :func:`moves`: each gesture classified as tap / long press / walk / flick / swipe.
- :func:`timeline`: the moves and the banner lines in time order.
- :func:`legs`: the run cut into legs, each ending at a labelled tap or a banner, with its time.
- :func:`compare`: those legs beside the timed parts of a macro run (names mapped by the game side).

Walk moves use the notation "R 1180" / "L 2950" = hold right/left that many ms, "U" / "D" = flick
up/down. A swipe that turns without lifting adds "+U 400" / "+L 720": keep the finger down and
turn that way for that long (already walking, so no ramp-up). A "+D" / "+U" with no ms ends such
a hold: a quick slide down/up just before lifting. A long hold up/down alone is "D 5220". A
recorded hold is counted from the press, so it matches a table of holds when the party was
standing still when the finger went down (after a tap, a flick or a pause).
"""
from __future__ import annotations

import argparse
import json
import math
import re
import sys
from dataclasses import dataclass, field
from pathlib import Path

# a tap stays within this distance (fraction of the screen width) and is short
TAP_MAX_MOVE = 0.012
TAP_MAX_MS = 500
# a flick is quick; a hold this long or longer is a walk
FLICK_MAX_MS = 450
FLICK_MIN_MOVE = 0.015
# hold times are rounded to this many ms
ROUND_MS = 10
# the virtual stick: how far from the press the finger must be to count as a direction,
# and how long a direction must be held to count (shorter is the finger passing through a turn)
STICK_DEAD = 0.012
TURN_MIN_MS = 150


@dataclass
class Move:
    i: int
    kind: str                      # tap, long_press, walk, flick, swipe
    start: tuple[float, float]
    end: tuple[float, float]
    dur_ms: int
    gap_ms: int
    down_ms: int = 0
    label: str | None = None
    direction: str | None = None   # R/L for walks, U/D for flicks, R/L/U/D for swipes
    frame: str | None = None       # the screen just before the move (frames/....jpg in the recording)
    points: list[list[float]] = field(default_factory=list)
    # a walk that turns without lifting the finger: one route move per direction
    turns: list[str] = field(default_factory=list)

    @property
    def tokens(self) -> list[str]:
        """The hold moves ("R 1180", "U"); empty for taps and swipes."""
        if self.kind == "walk":
            return self.turns or [f"{self.direction} {_ms(self.dur_ms)}"]
        if self.kind == "flick":
            return [self.direction or ""]
        return []

    @property
    def token(self) -> str | None:
        return " ".join(f"{t}," for t in self.tokens).rstrip(",") or None

    def describe(self) -> str:
        x0, y0 = self.start
        x1, y1 = self.end
        where = f"({x0:.4f}, {y0:.4f})"
        text = {
            "tap": f"tap {where}",
            "long_press": f"long press {where} {self.dur_ms} ms",
            "walk": f"walk {self.token}  {where} -> ({x1:.4f}, {y1:.4f})",
            "flick": f"flick {self.direction}  {where} -> ({x1:.4f}, {y1:.4f})",
            "swipe": f"swipe {self.direction} {self.dur_ms} ms  {where} -> ({x1:.4f}, {y1:.4f})",
        }[self.kind]
        if self.label:
            text += f"  '{self.label}'"
        return text

    def as_dict(self) -> dict:
        return {
            "i": self.i, "kind": self.kind, "down_ms": self.down_ms, "gap_ms": self.gap_ms, "dur_ms": self.dur_ms,
            "start": [round(v, 4) for v in self.start], "end": [round(v, 4) for v in self.end],
            "direction": self.direction, "tokens": self.tokens, "label": self.label, "frame": self.frame,
        }


@dataclass
class Recording:
    name: str
    screen: tuple[int, int]
    gestures: list[dict]
    end_ms: int = 0
    lines: list[dict] = field(default_factory=list)
    map_views: list[dict] = field(default_factory=list)

    @property
    def aspect(self) -> float:
        """Height over width: turns a y distance into width units."""
        w, h = self.screen
        return h / w if w else 0.45


def parse(data: dict, name: str = "recording") -> Recording:
    """A recording from the JSON the connector's read_recording returns."""
    if "error" in data:
        raise ValueError(str(data["error"]))
    if data.get("version", 1) not in (1, 2):
        raise ValueError(f"unsupported recording version {data.get('version')}")
    screen = data.get("screen") or [2400, 1080]
    return Recording(
        name=data.get("name") or name,
        screen=(int(screen[0]), int(screen[1])),
        gestures=list(data.get("gestures", [])),
        end_ms=int(data.get("end_ms", 0)),
        lines=list(data.get("lines", [])),
        map_views=list(data.get("map_views", [])),
    )


def load(path: str | Path) -> Recording:
    """Load a recording saved from read_recording (a recording.json file)."""
    p = Path(path)
    return parse(json.loads(p.read_text(encoding="utf-8")), p.parent.name)


def _ms(ms: float) -> int:
    return int(round(ms / ROUND_MS) * ROUND_MS)


def stick_runs(pts: list, aspect: float) -> list[tuple[str, int, int]]:
    """Walking is a virtual stick: the party goes where the finger is from the press point.

    Returns the directions held, as (R/L/U/D, from ms, to ms), the first from the press.
    Moments shorter than TURN_MIN_MS (the finger passing through on a turn) are dropped.
    """
    x0, y0 = pts[0][1], pts[0][2]
    runs: list[list] = []
    for t, x, y in pts:
        dx, dy = x - x0, (y - y0) * aspect
        if math.hypot(dx, dy) < STICK_DEAD:
            continue
        d = ("R" if dx > 0 else "L") if abs(dx) >= abs(dy) else ("D" if dy > 0 else "U")
        if runs and runs[-1][0] == d:
            continue
        runs.append([d, int(t)])
    end = int(pts[-1][0])
    out = [(d, start, runs[k + 1][1] if k + 1 < len(runs) else end) for k, (d, start) in enumerate(runs)]
    out = [r for r in out if r[2] - r[1] >= TURN_MIN_MS]
    merged: list[tuple[str, int, int]] = []
    for d, a, b in out:
        if merged and merged[-1][0] == d:
            merged[-1] = (d, merged[-1][1], b)
        else:
            merged.append((d, a, b))
    if merged:
        merged[0] = (merged[0][0], 0, merged[0][2])   # a hold counts from the press
    return merged


def _end_flick(pts: list, aspect: float, runs: list) -> str | None:
    """U/D when the finger ends up/down of the press after the last held direction, too briefly to be a hold."""
    if not runs or runs[-1][0] in ("U", "D"):
        return None
    x0, y0 = pts[0][1], pts[0][2]
    dx, dy = pts[-1][1] - x0, (pts[-1][2] - y0) * aspect
    if math.hypot(dx, dy) < STICK_DEAD or abs(dy) <= abs(dx):
        return None
    return "D" if dy > 0 else "U"


def classify(g: dict, aspect: float = 0.45) -> Move:
    pts = g["points"]
    t_end = int(pts[-1][0])
    x0, y0 = pts[0][1], pts[0][2]
    x1, y1 = pts[-1][1], pts[-1][2]
    dx = x1 - x0
    dy = (y1 - y0) * aspect
    far = max(math.hypot(p[1] - x0, (p[2] - y0) * aspect) for p in pts)
    dur = int(g.get("dur_ms", t_end))
    turns: list[str] = []
    runs = stick_runs(pts, aspect) if dur >= FLICK_MAX_MS and far >= TAP_MAX_MOVE else []
    end_flick = _end_flick(pts, aspect, runs)
    if far < TAP_MAX_MOVE:
        kind = "tap" if dur < TAP_MAX_MS else "long_press"
        direction = None
    elif dur < FLICK_MAX_MS and abs(dy) > abs(dx) and abs(dy) >= FLICK_MIN_MOVE:
        kind, direction = "flick", ("U" if dy < 0 else "D")
    elif runs and end_flick:
        # held a direction, then a quick up/down at the very end (onto stairs) before lifting
        kind, direction = "walk", runs[0][0]
        turns = [("+" if k else "") + f"{d} {_ms(b - a)}" for k, (d, a, b) in enumerate(runs)] + [f"+{end_flick}"]
    elif len(runs) > 1:
        # turned without lifting the finger: one move per direction held, all with their ms.
        # Only the first starts from rest; "+" marks a turn made while already walking
        # (no flick, no ramp-up: the party keeps its speed)
        kind, direction = "walk", runs[0][0]
        turns = [("+" if k else "") + f"{d} {_ms(b - a)}" for k, (d, a, b) in enumerate(runs)]
    elif runs:
        # one direction held: a walk (an up/down hold is the party going along stairs)
        kind, direction = "walk", runs[0][0]
    elif dur >= FLICK_MAX_MS and abs(dx) >= abs(dy):
        kind, direction = "walk", ("R" if dx > 0 else "L")
    else:
        kind = "swipe"
        direction = ("R" if dx > 0 else "L") if abs(dx) >= abs(dy) else ("U" if dy < 0 else "D")
    return Move(
        i=int(g.get("i", 0)),
        kind=kind,
        start=(x0, y0),
        end=(x1, y1),
        dur_ms=dur,
        gap_ms=int(g.get("gap_ms", 0)),
        down_ms=int(g.get("down_ms", 0)),
        label=(g.get("label") or None),
        direction=direction,
        frame=(g.get("frame") or None),
        points=pts,
        turns=turns,
    )


def moves(rec: Recording) -> list[Move]:
    return [classify(g, rec.aspect) for g in rec.gestures]


def summary(rec: Recording) -> str:
    lines = [f"{rec.name}: {len(rec.gestures)} moves over {rec.end_ms / 1000:.0f}s ({rec.screen[0]}x{rec.screen[1]})"]
    for m in moves(rec):
        lines.append(f"  {m.i + 1:3d}. +{m.gap_ms / 1000:5.1f}s  {m.describe()}")
    return "\n".join(lines)


def moves(rec: Recording) -> list[Move]:
    return [classify(g, rec.aspect) for g in rec.gestures]


def summary(rec: Recording) -> str:
    lines = [f"{rec.name}: {len(rec.gestures)} moves over {rec.end_ms / 1000:.0f}s ({rec.screen[0]}x{rec.screen[1]})"]
    for m in moves(rec):
        lines.append(f"  {m.i + 1:3d}. +{m.gap_ms / 1000:5.1f}s  {m.describe()}")
    for b in rec.lines:
        lines.append(f"  banner at {b['ms'] / 1000:.1f}s: {b['text']!r}")
    for v in rec.map_views:
        lines.append(f"  map view at {v['ms'] / 1000:.1f}s")
    return "\n".join(lines)


def timeline(rec: Recording) -> list[dict]:
    """The moves, the banner lines and the map views in time order (each with ``t`` ms since the start)."""
    items = [dict(m.as_dict(), t=m.down_ms, type="move") for m in moves(rec)]
    items += [{"type": "banner", "t": int(b["ms"]), "text": b["text"], "at": [b.get("x"), b.get("y")]} for b in rec.lines]
    items += [{"type": "map_view", "t": int(v["ms"]), "frame": v.get("frame")} for v in rec.map_views]
    return sorted(items, key=lambda it: (it["t"], 0 if it["type"] == "move" else 1))


# a leg shorter than this folds into the next one (a tap and its banner come within a moment)
LEG_MIN_MS = 2000


@dataclass
class Leg:
    """One stretch of the run: from the previous cut to a labelled tap or a banner."""
    name: str                       # what ended it: the tap's label or the banner's text (joined with " + " when folded)
    start_ms: int
    end_ms: int
    moves: list[str] = field(default_factory=list)   # the hold tokens and taps in it, e.g. "L 1800", "U", "tap"

    @property
    def ms(self) -> int:
        return self.end_ms - self.start_ms

    def as_dict(self) -> dict:
        return {"name": self.name, "start_ms": self.start_ms, "end_ms": self.end_ms, "ms": self.ms, "moves": self.moves}


def legs(rec: Recording, min_ms: int = LEG_MIN_MS) -> list[Leg]:
    """Cut the run into legs.

    A cut is a tap with a label (the text under it) or a banner line; a map view is no cut. A leg
    shorter than ``min_ms`` folds into the next one, so a tap and its banner make one leg. What is
    left after the last cut (the walk out, the results) is a last leg named "end".
    """
    ms = moves(rec)
    cuts: list[tuple[int, str]] = []
    for m in ms:
        if m.kind in ("tap", "long_press") and m.label:
            cuts.append((m.down_ms + m.dur_ms, m.label))
    for b in rec.lines:
        cuts.append((int(b["ms"]), str(b["text"])))
    cuts.sort(key=lambda c: c[0])
    out: list[Leg] = []
    start = 0
    names: list[str] = []
    for t, name in cuts:
        names.append(name)
        if t - start < min_ms:
            continue
        out.append(Leg(" + ".join(names), start, t))
        start, names = t, []
    end = max(rec.end_ms, start)
    if names or end > start:
        out.append(Leg(" + ".join(names) or "end", start, end))
    for leg in out:
        for m in ms:
            if leg.start_ms <= m.down_ms < leg.end_ms:
                leg.moves += m.tokens or (["tap"] if m.kind == "tap" else [m.kind])
    return out


def run_parts(data: dict) -> dict[str, tuple[int, int]]:
    """The timed parts of a macro run as {path: (ms, n)}: a run report's ``times`` or the bare mapping."""
    raw = data.get("times") or data.get("parts") or data
    out: dict[str, tuple[int, int]] = {}
    for k, v in raw.items():
        if isinstance(v, (list, tuple)) and v and isinstance(v[0], (int, float)):
            out[str(k)] = (int(v[0]), int(v[1]) if len(v) > 1 else 1)
    return out


def _part_ms(parts: dict[str, tuple[int, int]], name: str) -> int | None:
    """The time of the parts called ``name`` (their last path name), not counting a part inside another that matched."""
    sep = " \u203a "
    hits = [p for p in parts if p.split(sep)[-1].strip().lower() == name.strip().lower()]
    if not hits:
        return None
    top = [p for p in hits if not any(q != p and p.startswith(q + sep) for q in hits)]
    return sum(parts[p][0] for p in top)


def compare(rec: Recording, parts: dict[str, tuple[int, int]], names: dict[str, str], min_ms: int = LEG_MIN_MS) -> list[dict]:
    """Manual time against a macro run, per part.

    ``names`` maps a regular expression (case ignored, matched against a leg's name) to the name of a
    timed part of the run (its last path name). Legs that map to the same part add up. Returns one
    row per part (``part``, ``manual_ms``, ``macro_ms``, ``ratio``, ``legs``), the biggest loss first,
    then the legs no name matched (``part`` None) so nothing silently drops out.
    """
    rx = [(re.compile(k, re.IGNORECASE), v) for k, v in names.items()]
    rows: dict[str, dict] = {}
    unmapped: list[dict] = []
    for leg in legs(rec, min_ms):
        part = next((v for r, v in rx if r.search(leg.name)), None)
        if part is None:
            unmapped.append({"part": None, "legs": [leg.name], "manual_ms": leg.ms, "macro_ms": None, "ratio": None})
            continue
        row = rows.setdefault(part, {"part": part, "legs": [], "manual_ms": 0, "macro_ms": _part_ms(parts, part), "ratio": None})
        row["legs"].append(leg.name)
        row["manual_ms"] += leg.ms
    for row in rows.values():
        if row["macro_ms"] is not None and row["manual_ms"] > 0:
            row["ratio"] = round(row["macro_ms"] / row["manual_ms"], 2)
    ordered = sorted(rows.values(), key=lambda r: -((r["macro_ms"] or 0) - r["manual_ms"]))
    return ordered + unmapped


def legs_text(items: list[Leg]) -> str:
    lines = [f"{len(items)} legs, {sum(l.ms for l in items) / 1000:.0f}s"]
    for i, leg in enumerate(items, 1):
        lines.append(f"  {i:2d}. {leg.ms / 1000:5.1f}s  {leg.name}  [{' '.join(leg.moves)}]")
    return "\n".join(lines)


def compare_text(rows: list[dict]) -> str:
    def secs(v):
        return "   -  " if v is None else f"{v / 1000:5.1f}s"
    lines = ["  manual   macro  x     part (legs)"]
    for r in rows:
        ratio = "  - " if r["ratio"] is None else f"{r['ratio']:3.1f}"
        lines.append(f"  {secs(r['manual_ms'])} {secs(r['macro_ms'])} {ratio}  {r['part'] or '(no part named)'}  ({'; '.join(r['legs'])})")
    return "\n".join(lines)


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description="Split a recording (read_recording JSON) into taps, holds, flicks and turns.")
    ap.add_argument("command", choices=["summary", "steps", "legs", "compare"])
    ap.add_argument("recording", help="the recording.json saved from read_recording")
    ap.add_argument("run", nargs="?", help="compare: a macro run's timed parts as JSON (a run report's \"times\")")
    ap.add_argument("--map", help="compare: JSON file {\"leg name regex\": \"timed part name\"}; the game side keeps it")
    ap.add_argument("--json", action="store_true", help="legs, compare: print JSON")
    ap.add_argument("--min-leg", type=float, default=LEG_MIN_MS / 1000, help="legs, compare: shorter legs fold into the next, seconds")
    ap.add_argument("--timeline", action="store_true", help="steps: include banner lines and map views, in time order")
    args = ap.parse_args(argv)
    rec = load(args.recording)
    min_ms = int(args.min_leg * 1000)
    if args.command == "legs":
        items = legs(rec, min_ms)
        print(json.dumps([l.as_dict() for l in items], indent=1) if args.json else legs_text(items))
    elif args.command == "compare":
        if not args.run:
            ap.error("compare needs the run's timed parts (a JSON file)")
        names = json.loads(Path(args.map).read_text(encoding="utf-8")) if args.map else {}
        rows = compare(rec, run_parts(json.loads(Path(args.run).read_text(encoding="utf-8"))), names, min_ms)
        print(json.dumps(rows, indent=1) if args.json else compare_text(rows))
    elif args.command == "summary":
        print(summary(rec))
    else:
        out = timeline(rec) if args.timeline else [m.as_dict() for m in moves(rec)]
        print(json.dumps(out, indent=1))
    return 0


if __name__ == "__main__":
    sys.exit(main())
