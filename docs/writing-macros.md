# Writing macros

A macro is a small YAML file that the app runs on the phone. This page covers how the app runs
one, the format, "How it works", inner macros' options and templates. A game app keeps its
macros, their groups and its game notes in its own repository.

## How to use

### Where a macro lives

- **Library macros** are `macros/<group>/<name>.yaml` in the game app's repository (`group:`
  must match the folder, and be one of game.yaml's `groups:`). The app's CI packs them with their
  templates and data into a `macros-<branch>` pre-release (`tools/macroforge_pack.py --root
  <game repo>`, which first checks every macro), and phones pick up the pack by themselves.
- **Custom macros** are drafts that Claude saves on the phone through the connector
  (`save_macro`). Once one works and fits a group, it moves into `macros/<group>/` with a pull
  request and the phone copy is deleted (`delete_macro`).

The easiest way to make one: in a Claude chat with the phone connector, ask for it ("make a
macro that ..."). Claude looks at the screens, captures templates, writes the YAML, runs it and
fixes it from the stop reason.

[![The starter macro's file beside the game: each line lights up as the app runs it](media/writing-a-macro.webp)](https://brunoccst.github.io/macro-forge/#writing-a-macro)

[▶ Play it with sound](https://brunoccst.github.io/macro-forge/#writing-a-macro)

| The options | The game's own step | It repeats | It stops |
|---|---|---|---|
| ![The options](media/writing-a-macro-1.jpg) | ![The game's own step](media/writing-a-macro-2.jpg) | ![It repeats](media/writing-a-macro-3.jpg) | ![It stops](media/writing-a-macro-4.jpg) |

## Reference

### The format

```yaml
# Collect the shop's free daily gift.
name: shop-gift
description: One line shown in the app.
group: daily
picture_folders: [shop]               # folders of saved screen pictures besides "common" (the user's own are always there)
params:                               # its own options (the inner macros' come along by themselves)
  max_gifts: {default: 3, help: "gifts to collect at most"}
  # option kinds: choices: [...] = drop-down; type: bool = switch (beside: <option> draws the
  # switch on the side of that option's box); type: number = number box; type: search + choices: =
  # a box that opens the choices as a list with a filter (for long lists); anything else = text box
  # show_if: <option> = shown only while that switch (or on/off choice) is on
  # section: <title> = inside a folded section of that title; without it the option always shows
  # help: stays hidden until the (i) beside the option's name is tapped
  # global: <key> = the option follows that global parameter (game.yaml globals:, set on
  # System → Settings → Global parameters): it gets a "Global" choice, its default unless it gives
  # another one, and while set to it the run uses the global's value
screens: [shop, home]                 # priority order: specific screens first
define_screens:
  my_screen: {require: [my_template], reject: [other_template]}
unknown_timeout_s: 45
max_visits: {home: 5}               # loop guard: home may come back 5 times; the 6th stops the run as stuck
setup: []                             # actions, once at the start
handlers:
  home:
    - tap: home_shop_button
  shop:
    - tap: shop_gift_button
    - wait: 3
    - run: {macro: watch-ad, until: [shop]}   # the shop counts once it stays ~3 s; its options (watch-ad.*) come along by themselves
    - stop: "the gift: {result}"
unknown: [{wait: 1}]
```

Actions (one key each):

| Action | |
|---|---|
| `tap: name` / `tap: {x: expr, y: expr}` / `tap_exact: {...}` | tap a template where it was found, or a point |
| `drag: {from: [x, y], to: [x, y], ms: expr}` | press, slide, hold |
| `walk: {dir: expr, ms: expr}` | walk (-1 left, 1 right, `up`, `down`) with the shared stick gesture (`Stick`: press (0.5, 0.65), slide 0.1), the same as the connector's `walk` tool and a game's logic |
| `back: true`, `wait: s`, `launch: package` | |
| `home: true`, `leave_ad: true` | Android Home; leave a commercial that won't close (no X, Back ignored): the game's own screen (CLEAR_TOP), which closes the commercial's activity (never tap inside a commercial) |
| `force_close: true` | the last resort for such a commercial: force-close the game with the app's own ADB link (`am force-stop`, then checks the process is gone); sets `closed`; first saves a screenshot and the screen's text (`stuck_screenshot` lists it). Needs the one-time ADB pairing and Wireless debugging on; if not ready it logs "ADB not ready: ...", sets `closed` false and does nothing else (no swipe, no Home) |
| `press_key: page_down` | send one list key to the game over the app's own ADB link: `page_up`, `page_down`, `wheel_up` or `wheel_down` (the wheel needs Android 14). No other key can be sent. Sets `pressed`; with ADB not ready it logs why, sets `pressed` false and does nothing. A game may ignore these keys: check that the screen moved |
| `log: "text {expr}"`, `status: "text {expr}"` | write to the log; `status` also shows on the live log line |
| `set: {var: expr}`, `count: stat`, `stop: "reason"` | variables, counters, end the run (`stop: "failed: why"` ends it as failed, like getting stuck: see Routines) |
| `got: "reward text {expr}"` or `got: {item: "Name", n: expr}` | what the macro got (the items a reward text names, "Gold Coin x5"): shown in the outcome message at the end and kept on the Statistics page |
| `if: expr` + `then:` / `else:`, `repeat: {times: expr, do: [...]}` | control flow |
| `replay: recording` | play a recorded run again (taps, holds and swipes with their timing); options `repeat`, `wait_for_labels`, `fight_battles`; see [recording.md](recording.md#replaying-a-recording). Recordings get this macro by themselves |
| `run: macro` / `run: {macro, params, until}` | run another macro (basic macros are made for this), sets `result`. A run reads the macro files once, at its first lookup of another macro: a macro saved or updated after that is used from the next run |
| any step of the game plugin | the game's own steps, written in Kotlin (game.yaml `plugin:`, see [game-profile.md](game-profile.md)) |

Expressions can use the params, variables and `found('t')`, `captured('t')`, `text_has('s')`,
`screen_text(y0, y1)`, `text_after('marker', y0, y1)` (the text after a marker, e.g. a mail's rewards without its title), `text_x('s', x0, y0, x1, y1)` / `text_y(...)` (the centre, 0..1, of the line saying `s` inside that box of the screen, -1 when there is none: `tap: {x: text_x(...), y: text_y(...)}` taps it), `game_in_front()` (the game's window is the top app window: false when this app's own screen or another app is in front, when Android doesn't say which, or when the frame is portrait), `ad_in_front()` (also true when the game's package shows a portrait frame),  `game_screen()` (the game's own
activity in front: no commercial), `on_wifi()` (the phone is on Wi-Fi or another unmetered network), `view_moved()`, `now()`, `pick(i, a, b, ...)`, and three
signs that a commercial has played to its end, so a macro can close it then instead of after a
fixed time (logic/AdSigns.kt):

- `ad_left()`: seconds until the commercial is over by its own signs, 0 = over, -1 = no sign. It
  follows a thin progress bar along the top or bottom of the picture (two flat colours whose split
  moves steadily; also in a portrait commercial, pillar-boxed in the middle) and countdown texts
  ("Reward in 12 seconds", "5 seconds remaining"). Call it about once a pass: it learns the bar's
  speed from the reads.
- `screen_still()`: seconds the picture hasn't changed (the video over, a still end card up).
- `ad_warning()`: a "Close video? You will lose your reward" box is up (closed too early).

All text functions of one pass share one text read of the screen (read again after any step that
may change it, such as `back`, `tap` or `wait`). The full,
current list is the comment at the top of `android/core/src/main/java/macroforge/Flow.kt`.
A new step written in Kotlin goes in `logic/FlowRun.kt` if any game could use it, else in the
game's plugin (see [android-app.md](android-app.md#the-logic-pack)).

**Data for a game step.** A macro file may carry more top-level keys than the format above: a
block of data that one of the game plugin's steps reads (a map's layout, a fixed route). The
runner and the pack check ignore keys they don't know. The step reads the block from the macro
it names in its argument, `(ctx.findMacro(name) as? FlowScenario)?.spec?.get("<key>")` (and for
"How it works", `env.file("macros/<group>/<name>.yaml")`). So the data travels with its macro,
one file per macro instead of one shared data file, and a draft saved through the connector runs
with its own data at once. "How it works" only gets the
step's argument, which is why the step names its macro.

#### Routines: macros one after another

A routine has `steps:` instead of screens and handlers. Each step is a macro that runs with its own
saved options (and the routine's own settings for it). A step that fails doesn't stop the
others, unless the routine marks it `required:`: when that one fails (it got stuck, crashed, or
ended with `stop: "failed: ..."`), the steps after it are skipped, except the `always:` ones,
and the outcome message says what was skipped. Use it for a step the rest can't do without,
such as opening the app:

```yaml
name: daily-routine
steps: [open-app, collect-gifts, watch-ads, close-app]
required: [open-app]   # it failed: skip to close-app instead of letting every step time out
always: [close-app]
```

Between every pair of steps, whatever the first one ended on, the routine runs the game's
recovery macro (`recovery_macro:` in `game.yaml`, see game-profile.md), so a screen a step left
behind (even one that "finished") doesn't make the next steps fail. It is quick when the game is
already where it should be. The recovery run shows no outcome card of its own (it is
listed as a step in the routine's card), and an outcome card still on screen closes as soon as any
macro starts, so it never covers the game for the next step's Back presses.

A step can also be `{macro, params}`: that macro with the options given (on top of its own
saved ones). With `macro: "{option}"` it runs the macro the user picks in the routine's own
option: an option whose `choices:` are macro names, plus `none` to leave the step out. `{option}`
in a param value is that option's value. The same picked step can come twice, sharing the option:

```yaml
name: daily-routine
params:
  boss: {default: none, choices: [none, fight-golem, fight-dragon], help: "the boss to fight; none = no boss"}
  boss_party: {default: 1, choices: [1, 2, 3], help: "the party for the boss"}
steps:
  - open-app
  - {macro: "{boss}", params: {tries: 3, party: "{boss_party}"}}
  - watch-ads
  - {macro: "{boss}", params: {tries: 3, party: "{boss_party}"}}
  - close-app
```

Every step also gets a switch among the routine's options, made from its `steps:` list: "Include
`<step>`" (key `include_<step>`, or `include_<option>` for a picked step; a repeated step shares one
switch). They default to on. A step switched off is skipped, and the outcome lists it as
"skipped (off)". A routine can declare an `include_<step>` option itself (its own default and
help win). A picked step (`{option}`) that is `none` is still left out as before.

Every routine also gets the options `from` and `to` (a step's number, 1-based, or its name: the macro, or the option's name for a picked step; empty = the first / the last). Only the steps from `from` to `to` run; earlier ones are listed as skipped, and the routine ends after `to` (an `always:` step after it does not run either, and neither does the recovery macro). A `required:` step before `from` runs first all the same, e.g. the one that opens the app, unless its Include switch is off or only `always:` steps would run after it. A name that matches no step stops the routine before it starts. A routine can declare `from` / `to` itself.

A safety stop or ■ still ends the whole routine at once.

#### "How it works": the steps in plain words

The app's Macros page shows, under **How it works**, what a macro does step by step, with the
options as set on that page (change an option and the steps change). Every library macro needs
one of these:

- a routine (`steps:`): nothing to write, its macros are listed and opened up;
- a game plugin step: nothing to write, the plugin describes it (`GamePlugin.explain`);
- anything else: a `how:` list in the macro file.

```yaml
how:
  - "Tap the gift button, at most {max_gifts} times"          # {option} = its value as set
  - {run: watch-ad, text: "Watch the commercial and close it"} # opened up into watch-ad's own steps
  - if: watch_ad                                               # on the options: one branch shows,
    then: ["Watch the bonus ad"]                               # with the options that chose it
    else: ["Skip the bonus ad"]
  - {text: "For each quest:", sub: ["Travel there", "Win it"]} # a step with steps under it
```

Write what the user would see the macro do, in order, not the screen rules (those stay folded
below the steps as "Screen by screen").

#### Inner macros' options come along by themselves

A macro takes over the options of every macro it runs, and keeps its own settings for them:
never declare them again. They show in the app under a folded section per inner macro ("Battle
options") and are keyed `<macro>.<option>` (`battle.skill_1`). So every macro that fights has
its own battle settings, and one routine can run a basic macro differently from another.

- **Which macros:** its `run:` steps, a routine's `steps:`, the basic macros a plugin step runs
  (`GamePlugin.stepUses`), anything under a top-level `uses: [...]`, and the macros those run in
  turn. Each inner macro once.
- **Left out:** options every `run:` of it passes in `params:` (the caller decides them), and
  options the caller has itself under the same name (it hands its own down).
- **Unset**, an inner option is the inner macro's own setting; once the outer macro's options
  are saved, it keeps its own copy.
- A Kotlin step that runs a basic macro uses `ctx.runBasic(name)` (options handed down by
  itself) or reads them with `ctx.innerOptions(name)`, and is listed in `stepUses`.
- Own option names never have a dot.

**Reuse first.** Before writing steps into a macro, ask whether that part could be a basic macro
other macros run (`macros/basic/`): its options then reach every macro using it for free.

### Run a part

A macro made of numbered parts (the maps of a dungeon, the worlds of a side dimension) can offer
these options, read by `macroforge.logic.Parts` (`parse`, `startError`, `outcome`):

| Option | Meaning |
|---|---|
| `from`, `to` | A part's number (1-based) or name. Empty = the first / the last part. |
| `repeat` | Passes over one part (`from` = `to`), only with `dry_run` on (a stop taken in one pass is gone in the next). After each pass the macro walks back to the part's arrival spot. |
| `dry_run` | Walk the fixed route and stop at each stop, but never tap it. Log: `dry run: chest 2/5 at (x, y): ! seen`. |

Rules for a macro that offers them:

- A run that starts past part 1 never enters (no key spent). If the party is not on the `from` part it stops at once: "party is on map 1, not map 2".
- With `to` given (or `repeat` over 1) the run stops on that part before taking its exit.
- The outcome reads "part run: maps 2-2, pass 1/3, dry run". Part runs are left out of par times and the Statistics totals.

### Templates and screens

A macro's `picture_folders:` names the folders of the library it looks in, besides `common`. Its old
name, `templates:`, is still read. The macro pack carries it under the old name, so an app installed
before the rename runs the pack unchanged.

A template is a small crop of the screen (a button label, an icon) that the app looks for with
OpenCV. Through the connector, Claude captures one from the live screen with `save_template` (it
lands in the user's own templates on the phone, usable by name). Library templates ship in the
macro pack as `library.yaml` files with their PNGs:

```yaml
templates:
  home_shop_button:
    notes: The "Shop" button on the home screen (bottom-left).
    file: home_shop_button.png
    ref: [2400, 1080]                  # size of the screenshot it was cut from
    region: [0.0, 0.75, 0.3, 0.25]     # where to search (x, y, w, h)
    threshold: 0.85                    # optional
screens:
  home:
    require: [home_shop_button]
    reject: []
```

An entry with no `ref` or PNG is **not captured yet**, and its screens can't match.

Tips for a good template:

- Cut something that **doesn't change**: button text or an icon, not a portrait, a number or a
  player name.
- Keep it small but distinctive (about 100–250 px wide on a 1080 px tall screen).
- Check that it matches where it should, and **only** there, on several screens.
- Never commit full screenshots or crops that show account data (names, IDs, friend codes), and
  no game art beyond what a template needs.

### Short macros: what a family shares

Macros that differ only in a few lines can share the rest. The pack tool writes each of them out in
full, so the phone gets an ordinary macro and needs no new app.

```yaml
# macros/basic/walk-north.yaml
name: walk-north
shared: walk              # reads macros/shared/walk.yaml
description: Walk north.
options: [color]          # the shared file's optional options this macro takes
without: [repeat]         # options of the shared file it leaves out
params:
  speed: {default: 2}     # changes one field of a shared option, or adds an own option
place: {at: [0.5, 0.2]}   # any data of its own stays in the same file
```

```yaml
# macros/shared/walk.yaml: never a macro of its own
group: basic
params:                   # this order is the order on the options page
  speed: {default: 1, type: number}
  color: {optional: true, default: red, choices: [red, blue]}
  repeat: {default: false, type: bool}
handlers:
  field: [{run: $name-step}]
```

- `macros/shared/` is not a group: its files are never listed or packed as macros. The same goes
  for game.yaml's `pack.common` and `pack.folders` when they lie under `macros/`
  ([game-profile.md](game-profile.md)).
- `$name` anywhere in a shared file is the macro's `name:`.
- Any other key in the macro replaces the shared file's whole key.
- In `params:`, a field set to `null` is dropped. An option of the macro's own comes after the
  shared ones. An optional option must be listed in `options:` before `params:` can change it.
- These files are read as the phone reads YAML (only `true` and `false` are switches).
- `--check` reports an unknown shared file or option by name. `--expand <dir>` writes every macro in
  full, to read or to test.
- A macro read on the phone is the full form: copy a change made there back into the short files.

### Test hooks

A param whose name starts with `test_` reaches the macro's logic (`ctx.params`) when whoever
starts the run passes it (for example the connector's `start_macro`), although the macro doesn't
declare it. Every other undeclared param is dropped. Use it for hooks that force a rare case so a
live test can exercise it; never list such a param in a macro's options.

## How it works

### How the app runs a macro

Each tick the runner (`Runner.kt`, steps in `logic/FlowRun.kt`):

1. stops if ■ was pressed or a safety rule fired
2. takes a screenshot
3. finds the **first** screen in `screens:` whose `require` templates are all visible (and none
   of its `reject` ones)
4. runs that screen's `handlers:` actions, or `unknown:` if nothing matched

Handlers do **one small step** and return. The next screenshot decides what happens next, which
makes macros tolerant of missed taps, lag and popups. If the screen stays unrecognised for
`unknown_timeout_s`, the run stops and says so: add a screen for that state, or raise the
timeout.

Every run also records **where its time goes**, with no extra log lines: each screen's handlers
(`on <screen>`), each macro run inside it, each game step and `wait`. The Statistics page and the
outcome message show the parts that took longest (see `docs/android-app.md`). Logic code can time
its own parts with `ctx.timed("label") { ... }`.

Positions are **fractions of the screen** (0..1), so a macro works on any resolution. Templates
remember the resolution they were cut from and are rescaled by height (the game runs in
landscape and its UI scales with the short side).

## Limits

### Notes on the phone

- **Landscape games:** a pillar-boxed (portrait) capture means another app is in front; no tap
  goes out until the game is back. The same holds when this app's own screen or any other app has
  the focus (e.g. after a force close): `tap`, `tap_exact`, `drag` and `walk` stop the run with "the game isn't in front: no tap made".
- **Every run keeps the screen awake** (`ScreenWake.kt`): a macro keeps it on until it stops,
  and each connector call keeps it on for 10 minutes. An all-black capture means the screen is
  off or capture stopped: taps on it are refused, and a macro stops after 2 minutes of black. A
  PIN or pattern lock can't be passed.
- **Samsung Game Booster's touch lock** dims the game and swallows every tap while templates
  still match through the dim. Its in-game panel and toasts are ignored when the app decides
  which app is in front.
- **Live log:** the overlay line sits bottom right; taps pass through it and `Context.readText`
  ignores what it covers. To read that corner, wrap the read in `LiveLog.without { }`. It shows
  `MacroLog.status`: give every real step one. In a YAML macro use `status: "text {expr}"`; in
  Kotlin call `MacroLog.status(...)` for a step and `MacroLog.show(...)` for a progress counter.
  `screen_text(y0, y1)` returns the OCR text in a band of the screen (`text_after(marker, y0, y1)` only what follows `marker`); `text_row_without(anchor,
  mark, y0, y1)` finds a list row still to do (the top-most line with `anchor` and no `mark`).
  Never put account data in a log line.
