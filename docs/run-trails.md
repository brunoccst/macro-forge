# Run trails

Every macro run keeps a **trail**: a lasting record of the steps it took, saved on the phone
(`files/trails/`, never uploaded). The app log keeps only the last 600 lines in memory and the
Statistics page one summary per run; a trail keeps the path itself, so a failure or a fallback can be
diagnosed days later and fixed routes can be built from real runs.

## How to use

### Reading trails

Connector tools:

- `list_trails(macro, limit)`: the kept trails, newest first.
- `read_trail(run, kinds, find, from, limit)`: one run, paged and filtered.
- `list_fallbacks(macro)`: the open fallbacks of the kept trails, grouped by macro and `key`, most
  often first; a fallback leaves the list when a later run wrote `fixed` for its key.

`python tools/macroforge_trail.py summary|fallbacks|compare` reads a trail file saved from
`read_trail` (or pulled from the phone). Never commit a trail: it holds the user's positions and log.

## Reference

**Missing-item screenshots.** `ctx.fallback(...)` and `ctx.missing(what, fields, key)` (something expected on screen is not there and the macro does not search for it) save the screen as a "missing" shot: at most 8 per run, once per key per run, newest 60 kept, never evicting stuck shots. The shot's name goes in the log line, the trail event (`shot` field of a `fallback` or `missing` event), the outcome and `list_fallbacks`. `stuck_screenshot` takes `kind` (`stuck` or `missing`).

### What is in a trail

One file per run, `<start>-<macro>.jsonl.gz`: one JSON line per event, `t` = ms since the run
started, `k` = the kind. While the run goes the file is plain (a crash loses nothing); when it ends it
is gzipped and a line goes to `trails/index.jsonl`.

The core writes these for every macro (no game code needed):

| Kind | Fields |
|---|---|
| `start` / `end` | macro, source, routine / reason, outcome, fallbacks, shot |
| `log`, `status` | `m` the line (the full log, not only 600 lines) |
| `tap` | `x`, `y` (screen fractions), `on` the template, `exact` |
| `drag`, `hold`, `move` | `from`, `to`, planned `ms`, `held`, `stopped`, `cancelled`, `tap` |
| `back`, `screen` | the screen's `name` |
| `part` | `{"in": path}` entering and `{"out": path, "ms": n}` leaving a timed part ([Timings]) |

A game adds its own kinds with `ctx.trail(kind, fields)` (positions, map reads, legs, pickups).

### Fallbacks

`ctx.fallback(what, fields, key)` marks a **fallback**: the macro used discovery where a fixed path
or stored spot should have worked. It logs "FALLBACK (discovery): ...", adds a line to the run's
outcome ("saved for fixing"), and writes a `fallback` event. `fields` say what was expected and what
was found, so the stored spot can be fixed afterwards. `ctx.fixed(key)` writes a `fixed` event: the
fixed path for that `key` worked this time.

## How it works

The runner writes a trail for every macro run, and a game adds its own kinds with `ctx.trail`. See *What is in a trail* under Reference for the file format and when it is gzipped.

## Limits

### Keeping it small

Trails older than 90 days go, then the oldest ones until the rest fit 100 MB (`RunTrail.MAX_DAYS`,
`RunTrail.MAX_BYTES`). One run keeps at most 400,000 events. A write that fails never stops a run.
