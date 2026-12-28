# Recording a run played by hand

Instead of working a route out tap by tap, the user plays it once by hand while the app records
it. An agent then reads the recording through the phone connector and turns it into a fixed
macro or route (the game app's own converter does that; macro-forge only records and splits).

It also covers run trails: the record the app keeps of every macro run. Read it to diagnose a failed run or a fallback.

## How to use

### One-time setup: pair the app with Wireless debugging

Android doesn't let an app see touches meant for another app. ADB's shell can read the
touchscreen (`getevent`) without getting in the way, so the app has its own ADB client
(libadb-android) and pairs with Android's Wireless debugging once, like Shizuku or LADB do. No
PC, no root.

1. Settings → About phone → tap **Build number** 7 times (unlocks Developer options).
2. Settings → Developer options → turn on **Wireless debugging** (needs Wi-Fi, not internet).
3. In the app: **System → Setup → Recording → Set up recording → Show pairing notification**.
4. In Wireless debugging, tap **Pair device with pairing code**. Pull the notification down (the
   code dialog stays open), tap **Enter code** and type the six digits.
5. **Test the connection** shows the port and the touchscreen it found. If it can't find the
   port, type the one under **IP address & Port** (the number after the colon).

The setup page's **Open Wireless debugging** button opens Developer options with the Wireless debugging row
highlighted (long-pressing the Wireless debugging quick tile opens its page directly). The pairing shows under the
app's name (`adb_name` in `game.yaml`, default `app_name`); a pairing made under an older name stays until you Forget
it there and pair again.

After a restart or a Wi-Fi change Android turns Wireless debugging off. The app says so (System →
Setup → Recording, and when recording fails): turn it back on in Developer options; the pairing
stays.

When a macro needs ADB (force close of a commercial) and Wireless debugging is off, the log says
"ADB not ready: couldn't connect: Wireless debugging is off. Turn it on: Settings → Developer options → Wireless debugging" and nothing else changes. When ADB can't be
reached once in a run, later force closes in the same run skip the search and log "ADB not ready earlier in
this run".

### Recording

- On the phone: tap the **camera button** on the floating buttons, play, tap the same button again (now showing a stop square), name it.
- From the connector: `start_recording`, the user plays, `stop_recording` with a name. While a
  recording runs, the connector's tap and swipe tools are refused.
- Then `list_recordings`, `read_recording` (JSON; `frame_ms` or `map_view` for a picture) and
  `delete_recording`.

### Replaying a recording

A saved recording also shows in the app's **My macros** tab as a "Recorded run" (the macro
`replay-<recording>`), and the connector starts it like any macro. It runs the generic `replay: <recording>`
step (`logic/Replay.kt`, part of the logic pack):

- Every recorded tap, hold and swipe is played through the accessibility service along the same finger
  path with the same timing; long holds are chained as strokes. The wait between moves is the recorded gap
  (at most 60 s; the first at most 2 s).
- Before a tap that landed on a word the recorder saw (the move's `label`), it waits until that word shows
  near the same spot (up to 20 s). If it never shows, the run stops (`failed: the word ... never showed near ...`)
  and says which move and where. Option **Wait for labels** (on).
- If a battle starts that isn't in the recording, it fights the battle with `replay.battle_macro` and then plays
  the walk it cut off again from its start. A battle counts as in the recording when one of the recorded frames
  near that time shows `replay.battle_screen`. Without the `replay:` section in `game.yaml`, or with option
  **Fight battles** off, the run stops at such a battle. Option **Fight battles** (on).
- Option **Repeat** plays the run N times in a row.
- Every tap goes through the purchase guard, and the run stops if the shop or a purchase popup is on screen.
- A move made with more than one finger is played with one.

[![A run is recorded while the user plays it by hand, given a name, and played back from My macros](media/recording.webp)](https://brunoccst.github.io/macro-forge/#recording)

[▶ Play it with sound](https://brunoccst.github.io/macro-forge/#recording)

| Play it by hand | Name it | Replayed | The outcome |
|---|---|---|---|
| ![Play it by hand](media/recording-1.jpg) | ![Name it](media/recording-2.jpg) | ![Replayed](media/recording-3.jpg) | ![The outcome](media/recording-4.jpg) |

### Run trails

#### Reading trails

Connector tools:

- `list_trails(macro, limit)`: the kept trails, newest first.
- `read_trail(run, kinds, find, from, limit)`: one run, paged and filtered.
- `list_fallbacks(macro)`: the open fallbacks of the kept trails, grouped by macro and `key`, most
  often first; a fallback leaves the list when a later run wrote `fixed` for its key.

`python tools/macroforge_trail.py summary|fallbacks|compare` reads a trail file saved from
`read_trail` (or pulled from the phone). Never commit a trail: it holds the user's positions and log.

A macro that does not find what it expected saves a screenshot and reports it:

[![The chest is not at its stored spot: the macro saves a screenshot, searches for it and says so in the outcome](media/missing-element.webp)](https://brunoccst.github.io/macro-forge/#missing-element)

[▶ Play it with sound](https://brunoccst.github.io/macro-forge/#missing-element)

| At the stored spot | The screenshot | The search | The report |
|---|---|---|---|
| ![At the stored spot](media/missing-element-1.jpg) | ![The screenshot](media/missing-element-2.jpg) | ![The search](media/missing-element-3.jpg) | ![The report](media/missing-element-4.jpg) |

## Reference

### What is recorded

- **Touches**: every tap, hold and swipe, with the finger's own path and timing (taps, long
  holds, and swipes that turn without lifting). The game gets every touch as usual.
- **Frames**: a screenshot of the game every `recording.frame_ms` (default 500 ms).
- **Text lines**: the text on each frame is read (OCR); lines that match a pattern from
  `recording.text` (default: obtained, received, acquired) are kept with the time they showed.
  Games use it for the banner that shows an item was picked up.
- **Map views**: frames whose text matches `recording.map_views` (default: area map, world map),
  or that show one of the templates in `recording.map_view_templates` (for a map that shows no
  words, only a mark: capture a small crop of the mark), are listed as map views: the area map the
  player opened, to check positions against.

Everything stays **on the phone** (the app's external files folder, `recordings/<name>/`). The frames
are screenshots of an account: never commit them. An agent gets the moves, lines and map views as
JSON with `read_recording`, and single frames as pictures when it asks for them.

### From recording to steps

`tools/macroforge_recording.py` splits the JSON into taps, long presses, holds ("walks"),
flicks and swipes that turn without lifting (notation in the file's docstring):

```
python tools/macroforge_recording.py summary recording.json
python tools/macroforge_recording.py steps recording.json --timeline
```

#### Legs and compare

`legs` cuts the run into stretches that each end at a tap with a label or at a banner line, with
the time of each. A stretch shorter than `--min-leg` seconds (default 2) folds into the next, so
a tap and the banner it brings make one leg.

```
python tools/macroforge_recording.py legs recording.json
python tools/macroforge_recording.py compare recording.json run.json --map names.json
```

`compare` puts the legs beside a macro run: `run.json` is the run's timed parts (the `times` of a
run report, `{"path": [ms, n]}`), `names.json` maps a regular expression for a leg's name to the
last name of a timed part (`{"shop|exchange": "shop"}`; the game side keeps this file). Legs that
map to the same part add up; an inner part is not counted twice. The table lists manual time,
macro time and the ratio, the biggest loss first, and the legs no name matched.

### Par times

A timed part can carry a par, the time one run of it should take: `ctx.timed("map 2", parMs = n) { ... }`
(logic code) or `Timings.timed(label, parMs, block)`. The par is saved with the run. The run's
outcome adds an "Over par:" line naming the parts whose run took more than 1.5 times their par
(with by how much), and Statistics lists them under "Parts over their par". Game apps take the
pars from their recordings.

The procedure is `.claude/skills/record-run/SKILL.md`.

### Game profile

`recording:` in `game.yaml` (see `game-profile.md`). Without it the defaults above apply.

### Run trails

**Missing-item screenshots.** `ctx.fallback(...)` and `ctx.missing(what, fields, key)` (something expected on screen is not there and the macro does not search for it) save the screen as a "missing" shot: at most 8 per run, once per key per run, newest 60 kept, never evicting stuck shots. The shot's name goes in the log line, the trail event (`shot` field of a `fallback` or `missing` event), the outcome and `list_fallbacks`. `stuck_screenshot` takes `kind` (`stuck` or `missing`).

#### What is in a trail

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

#### Fallbacks

`ctx.fallback(what, fields, key)` marks a **fallback**: the macro used discovery where a fixed path
or stored spot should have worked. It logs "FALLBACK (discovery): ...", adds a line to the run's
outcome ("saved for fixing"), and writes a `fallback` event. `fields` say what was expected and what
was found, so the stored spot can be fixed afterwards. `ctx.fixed(key)` writes a `fixed` event: the
fixed path for that `key` worked this time.

## How it works

The app has its own ADB client (libadb-android) paired with Android's Wireless debugging, reads the touchscreen with `getevent` and takes a screenshot every `recording.frame_ms`. Replaying plays the recorded strokes through the accessibility service (`logic/Replay.kt`). The one-time setup under How to use explains the pairing.

### Run trails

The runner writes a trail for every macro run, and a game adds its own kinds with `ctx.trail`. See *What is in a trail* under Reference for the file format and when it is gzipped.

## Limits

- Everything stays on the phone (`recordings/<name>/`). The frames are screenshots of an account: never commit them.
- While a recording runs, the connector's tap and swipe tools are refused.
- A replayed move made with more than one finger is played with one.

### Run trails

#### Keeping it small

Trails older than 90 days go, then the oldest ones until the rest fit 100 MB (`RunTrail.MAX_DAYS`,
`RunTrail.MAX_BYTES`). One run keeps at most 400,000 events. A write that fails never stops a run.
