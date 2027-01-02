# The Android app

The core runs a game's macros on the phone **by itself**: no PC, no ADB, no root.

- **Screen capture:** MediaProjection (Android asks "Start recording?" once per session).
- **Input:** an accessibility service dispatches taps, slide-and-hold walking and Back.
- **Vision:** OpenCV template matching on the `library.yaml` + PNG templates of the macro pack;
  ML Kit OCR for text.
- **Macros are downloaded, not built in:** the app installs the macro pack (macros, templates,
  data) the game app's CI publishes, and updates it by itself (see *The macro library*).
- **Claude:** the user's own Claude chat can play or write macros through the phone connector.
- **Floating controls** over the game: the selected macro (tap it to pick another), start /
  pause / stop / restart, shown while screen capture is on.

It also covers the logic pack: how app logic reaches the phone without an install. Read it before you change anything under `logic/`.

## How to use

### Screens

A sidebar (≡ at the top left) switches between four pages, all in `MainActivity.kt`:

- **Home** (`HomePage.kt`): what the app is (game.yaml `about`), what's still missing (taps,
  capture), the selected macro, how to use the app, and links (GitHub, relay guide, releases).
- **Macros** (`MacrosPage.kt`): a search box, tabs "In use", then "My macros" (the game.yaml `custom` group:
  it always shows, even when empty, and says how to add one: ask Claude, who saves it on the phone),
  then one per game.yaml group that has macros. The floating buttons' picker has the same tabs.
  **My macros** lists the user's custom macros, and below them their recordings as "Recorded run" with
  their length (`RecordedRuns.kt`; each is the macro `replay-<recording>`, which runs the `replay` step
  with the options Repeat, Wait for labels and Fight battles). Everything in it can be selected and
  run with ▶, and deleted: a macro with **Delete this macro**, a recording with **Delete this recording**
  or renamed with **Rename this recording** on its page (both ask first). Each
  macro has a switch to choose whether you use it. Tap a macro for "How it works" (with the
  macros it runs opened up, `MacroSteps.kt`), its options and **Select this macro**: the
  floating buttons start, pause and stop it. Each option is one line (`OptionRows.kt`): its name,
  an (i) that shows its help, and a drop-down (opening over the page), switch or box. Options a
  macro puts in a `section:` are folded under its title, which says how many are changed. The buttons fold when a macro starts. A tap whose point is off the screen (a negative coordinate) is skipped and logged, never a crash. Options are kept per macro (`MacroParams`) and save
  as soon as they change; only the changed ones are saved, so the rest keep following their
  defaults, the inner macro they come from and the global parameters (Select only makes the
  macro the one the floating ▶ starts).
- **Statistics** (`StatsPage.kt`, data in `RunStats.kt`): every macro run on this phone
  (`files/stats/runs.jsonl`: start, end, stop reason, counters, who started it, the routine it
  was a step of, and the run reports written to `runs.log`, shown as game.yaml `reports:` says).
  Totals, runs and minutes per day, time by macro; per macro its totals, run lengths, stop
  reasons, items and rewards read, and where the time goes (below). "Clear" removes all statistics or one macro's.
- **Where the time goes** (`Timings.kt`): every run times its parts in memory, with no log
  lines, and saves them with the run (`times`: each part by path, its time and how often). The
  runner times the screen handlers (`on <screen>`), the setup and the macros run inside
  (by name); the YAML steps time the game's own steps (by their name) and `wait`; logic code
  times its own parts with `ctx.timed("label") { ... }` (they nest: `quest_step › map 2 › fish`).
  The Statistics page lists, per macro, the parts that took longest themselves (their own time,
  without the parts inside them), per run and as a share of the time; each run's card, the
  outcome message (and macro_status) and one `time:` log line at the end name the top ones.
  A routine's outcome gives each step's duration.
- **System** (`SystemPage.kt`), in tabs: Setup (taps, screen capture, and Recording: whether the app is paired with Wireless debugging and whether that is on, `docs/recording.md`), Claude (the phone
  connector and what Claude may do), Settings (with the Global parameters, `Globals.kt`, and the buttons that put every macro back on them), Updates and Log.

From adb: `am start -n <application_id>/macroforge.MainActivity --es page macros`, or
`--es run <macro> --es params "name=value"` to start a macro; `adb logcat -s MacroForge` for
the log.

### Picking and running a macro

Pick a macro in the app, set its options, select it, and start it from the floating buttons over the game.

![The Macros page: a macro is picked, an option changed and the macro selected, then started over the game, and a message says how it went](media/picking-a-macro.webp)

| Pick a macro | Set its options | Select it | It runs and says how it went |
|---|---|---|---|
| ![Pick a macro](media/picking-a-macro-1.jpg) | ![Set its options](media/picking-a-macro-2.jpg) | ![Select it](media/picking-a-macro-3.jpg) | ![It runs and says how it went](media/picking-a-macro-4.jpg) |

### How a run ended

When a macro ends, one card over the game says how it went (System → Settings → *Outcome message* turns it off). Its *Statistics* button opens the macro's page, with every run it kept.

![A run ends with a card that says how it went; its Statistics button opens the macro's runs](media/run-summary.webp)

| The card | The macro's numbers | Runs per day | How the runs ended |
|---|---|---|---|
| ![The card](media/run-summary-1.jpg) | ![The macro's numbers](media/run-summary-2.jpg) | ![Runs per day](media/run-summary-3.jpg) | ![How the runs ended](media/run-summary-4.jpg) |

### The daily schedule

System → Settings → *Daily schedule* runs one macro every day, a few minutes after the game's daily reset, with its own saved options. Screen capture must be on. Code: `DailySchedule.kt`.

![The daily schedule is switched on; after the game's daily reset the macro starts by itself and leaves its result](media/daily-schedule.webp)

| Set it up | Wait for the reset | It starts | The result |
|---|---|---|---|
| ![Set it up](media/daily-schedule-1.jpg) | ![Wait for the reset](media/daily-schedule-2.jpg) | ![It starts](media/daily-schedule-3.jpg) | ![The result](media/daily-schedule-4.jpg) |

### The purchase guard

The app never buys anything. A tap by Claude on a screen that offers a purchase is refused, and a macro that finds the shop or a purchase popup stops without tapping there ([game-profile.md](game-profile.md), `safety:`). Code: `ClaudeSafety.kt`, `Runner.kt`.

![A shop's purchase popup is on screen: Claude's tap is refused, and a macro cancels, closes the shop and stops](media/purchase-guard.webp)

| Claude's tap is refused | The reason Claude gets | A macro closes the shop | The run says why it stopped |
|---|---|---|---|
| ![Claude's tap is refused](media/purchase-guard-1.jpg) | ![The reason Claude gets](media/purchase-guard-2.jpg) | ![A macro closes the shop](media/purchase-guard-3.jpg) | ![The run says why it stopped](media/purchase-guard-4.jpg) |

### Templates captured with Claude

The connector's `save_template` saves a box of the current screen as a template in the app's
storage, usable in macros by name: `found('my_button')`, `tap: my_button`.

### The ring round the floating handle

| Ring | Meaning |
|---|---|
| none | idle |
| blue, spinning | a macro is running (also one Claude started) |
| amber, steady | the macro is paused |
| red, spinning | a run is being recorded |
| orange, spinning | Claude is controlling the game through the phone connector |

When several apply, the order is recording, paused, macro running, Claude. Claude's ring starts with a call that
looks at or touches the screen (screenshot, zoom, wake_screen, tap, swipe, back, wait, walk, read_text,
find_template, save_template, launch_game) and stops 60 seconds after the last one, or at once when the connector
turns off. Status checks and macro files don't count.

The floating buttons fold down to the handle as a macro starts and as Claude takes control. A tap on the handle
opens them again, for example to press ■, and they stay open. When both are over they come back: always after a
macro, after Claude alone only if they were open before. Claude's control doesn't fold them during a recording.

Code: `ControlRing.kt`, `ControlsOverlay.kt`, `SpinnerRing.kt`.

![The floating buttons over a game: a macro starts, is paused and stopped, Claude takes control and a run is recorded, and the ring round the handle changes colour](media/floating-controls.webp)

| Blue: a macro is running | Amber: paused | Orange: Claude is controlling the game | Red: a run is being recorded |
|---|---|---|---|
| ![Blue: a macro is running](media/floating-controls-1.jpg) | ![Amber: paused](media/floating-controls-2.jpg) | ![Orange: Claude is controlling the game](media/floating-controls-3.jpg) | ![Red: a run is being recorded](media/floating-controls-4.jpg) |

You can also [try the buttons in your browser](https://brunoccst.github.io/macro-forge/try/), over the made-up starter game.

| Pick the macro | Set its option | It runs | It says how it went |
|---|---|---|---|
| ![The picker open under the round button](media/clickable-menu-1.jpg) | ![The app screen with the Max rolls option](media/clickable-menu-2.jpg) | ![The die being rolled, the log line at the bottom right](media/clickable-menu-3.jpg) | ![The outcome card](media/clickable-menu-4.jpg) |

### The floating buttons fit the screen

Unfolded, the buttons stay on the screen in landscape and portrait: when one column is too tall they form two or
more, the picker (which hides the round buttons while open) gets the height that is left, and a handle dragged too
low moves up. Turning the screen puts them back on it. Code: `OverlayFit.kt`, `ControlsOverlay.kt`.

### Recording a run

The camera button on the floating buttons (and the connector's `start_recording`) records a run the user plays by hand: touches through the app's own ADB, frames, banner text, map views. See `recording.md`. Code: `Recorder.kt`, `AppAdb.kt`, `TouchLog.kt`, `AdbSetupActivity.kt`, `RecordingActivity.kt`.

### The logic pack

Nothing to do for logic-only changes: a dev build loads the new logic pack by itself. After a shell change the user installs the build through System → Updates → *Build to follow*.

Macros reach the phone the same way ([The macro library](#the-macro-library)).

![A macro and then a piece of app logic are changed and pushed, and the phone takes each without installing anything](media/updates.webp)

| A macro is pushed | The phone has it | Logic is pushed | The next run uses it |
|---|---|---|---|
| ![A macro is pushed](media/updates-1.jpg) | ![The phone has it](media/updates-2.jpg) | ![Logic is pushed](media/updates-3.jpg) | ![The next run uses it](media/updates-4.jpg) |

## Reference

### Updates and releases

- **Dev builds** (`0.0.N-dev`): the game app's CI publishes every pushed branch's APK and logic
  pack in the pre-release `dev-<branch>`, next to the macro pack (notes carry `shell:`, `commit:`
  and the pack's `macros:`). A dev build
  follows its branch (`BuildConfig.BRANCH`, normally `main`; System → Updates → *Build to
  follow* lists main and open pull requests' builds): it checks every 3 minutes while the
  connector is on and idle, on `update_app`, and on *Install the newest build*. When only the
  logic changed it loads the logic pack with no install ([The logic pack](#the-logic-pack));
  otherwise it installs the APK. If Play Protect blocks an unattended install, the app taps
  *Got it* (never *Install anyway*) and doesn't retry that version.
- **Back on after a dev self-update:** Android ends screen capture when an app is replaced, and
  every new capture needs a yes in Android's own question; no app can skip it by itself. After an
  *unattended* install (the 3-minute check or `update_app`, never one the user started), within 10
  minutes of the install, a dev build brings itself back: the accessibility service reopens the
  app, the app turns the screen on and keeps it on (Android closes the question when the screen
  goes off), asks for capture of the whole screen (Android 14+: no "single app" choice), and the
  accessibility service presses the question's own *Start now* / *Start* / *Share screen*. It
  asks up to 3 times; then the connector (if it was on) and the game come back. If taps are off
  or all tries fail, a notification stays: one tap asks again and brings the connector back with
  it. Release builds never do any of this. To never see the question at all, grant the app
  `PROJECT_MEDIA` once from a computer (`adb shell appops set <package> PROJECT_MEDIA allow`):
  Android then answers yes by itself, for every build, until the app is uninstalled. A manual
  install the user starts leaves capture and the connector off until the user turns them on.
- **Releases** (`vX.Y.Z`): a GitHub Release with the signed APK. Release builds check for a newer
  release when they open (at most every 6 hours). A release carries the macro pack too, and that
  app reads no other: its macros change only with a new release. They don't load logic packs, so
  stay on dev builds to follow `main`. versionCode is derived from the version (1.2.3 → 10203).
- **The releases page** settles at two entries: the latest official release and main's dev build.
  An open pull request's build is listed too until it closes. The cleanup removes the rest.

  ![A new release is published, older releases and stale builds are removed, and the download button gets the latest app](media/releases.webp)

  | Before | A release and a cleanup | Two entries | The download |
  |---|---|---|---|
  | ![The releases page before](media/releases-1.jpg) | ![Stale entries going](media/releases-2.jpg) | ![Two entries are left](media/releases-3.jpg) | ![The download button gets the latest app](media/releases-4.jpg) |

- **Signing:** one permanent key for every build, or Android refuses updates. Keep a backup.
- **Workflows:** a game app calls this repo's reusable workflows instead of copying them:
  `app-build.yml` (tests, dev build, logic pack), `macro-pack.yml` (the macro pack),
  `app-release.yml` (a release) and `release-cleanup.yml` (deletes a branch's pre-releases and tags
  when its pull request closes; run by hand, on a schedule or after a release, it sweeps every
  branch without an open pull request, and can delete older releases). Each file's header shows the calling job. Signing comes from
  the secrets `ANDROID_KEYSTORE_B64` (the .p12 key, base64) and `ANDROID_KEYSTORE_PASSWORD`.

### The macro library

Macros are **not** in the APK: the game app's CI packs `macros/<group>/*.yaml` with templates,
data and game.yaml into `macros.zip`. The app (`MacroLibrary.kt`) checks at most every 15 minutes
(on opening the app, turning on capture, and while the connector is idle) and swaps a newer pack in
between runs.

| App | Where the pack comes from | A macro fix arrives |
|---|---|---|
| Dev build | `dev-<branch>` of the branch it follows, else `macros-<branch>`, else main's | with a push |
| Release build | `macros.zip` of its own release `vX.Y.Z` | with the next release |

`macros-<branch>` is the pre-release older app builds read. CI keeps updating it while it exists and
never creates it, so it goes for good once deleted (`release-cleanup.yml`, `drop_main_macros`). The
format is in [writing-macros.md](writing-macros.md).

Users don't add macros themselves. Claude can save **custom** macros through the connector
(`save_macro`, listed under My macros) as drafts; one that fits a group is then published to the
library and removed from the phone (`delete_macro`). `update_macros` installs the newest pack
now.

**A broken file fails on its own.** The app loads every macro, template library
(`library.yaml`) and data file separately (`LoadProblems.kt`). A file that doesn't parse is
skipped and reported; a bad entry in a template library only loses that template or screen. The
other macros, the connector and the app's pages keep working. Broken files show on the Macros
page, in `list_macros` and `macro_status`, in the log and as news when a pack brings them; starting
the macro of a broken file fails with an error that names the file. The pack tool
(`tools/macroforge_pack.py`) also refuses to build a pack with a file that doesn't parse, and
`--check-yaml` checks every YAML file of a repo in CI, so a broken file shouldn't merge or ship
in the first place.

### The logic pack

#### Rules for code

- **Overnight or unattended tests:** keep the change inside the two `logic` packages. If the shell must change,
  batch those changes and ask the user for one install.
- **Shell code never names a class in `logic`.** It reaches the logic only through the
  `LogicEntry` / `FlowEngine` interfaces (`Logic.kt`), and creates `logic.Entry` by name.
  `LogicPackTest` enforces this.
- **Logic code may use anything in the shell.** The shell is its API, and changing a shell
  signature that the logic uses means a new app build anyway.
- **A new macro step:** a generic one (any game could use it) goes in `FlowRun.runAction` and
  `FlowRun.STEPS`; one that knows the game goes in the game plugin (`actions`
  and `run`, its basic macros in `stepUses`, its "How it works" words in `explain`). `Entry`
  lists both. Macros that use it stop being "unsupported" as soon as the pack loads.
- **Panning a map:** a macro step that reads a map larger than the screen uses
  `logic/MapSweep.kt`: `sweep` reads every part (the corner first, then row by row until the view
  stops moving); `explore` looks for one thing, nearest parts first, never a part twice and never past
  a known edge. Drags stay inside a safe area, and two starts clear of every label (or three starts)
  must fail before an edge counts. It keeps its own text matching so it ships with the pack.
- **Going to a known spot on a map:** `logic/MapLocate.kt` finds where the view is from the labels
  in view whose map coordinates are known, and pans straight to a target; `MapLocate.Tracked` keeps
  that position through a whole search, and `explore` is the fallback when the view can't be located.
  A trip is never longer than it must be: no sweep where the spot is known.
- **Generic logic never names game code.** `FlowRun`, `GamePlugin`, `Game` and `AdEscape` work for
  any game; a game app should test that they never use its own classes.
- **Values that outlive a run:** logic code reads and writes `ctx.store` (`get`, `put`, `remove`,
  `keys`, `clear`), a text key-value store per macro (`MacroStore`, one JSON file under
  `files/macro-store/`, phone only). Deleting a custom macro deletes its values. The store is shell
  code, so a build that first uses it needs one install.
- **Stored state:** the loaded pack lives in the app's files (`files/logic/current`). If it fails
  to load, the app logs why and runs the built-in logic.
- **A pack that breaks later is turned off.** The shell reaches the pack through a guard: a
  `LinkageError` from it (a missing class or method, a failed static init) turns the pack off,
  answers with the built-in logic and reports it (log, news, `macro_status`). A macro run that hits
  it stops with a clear reason; the next run uses the built-in logic. The broken pack's commit is
  remembered and not loaded again; a newer pack is. Ordinary exceptions of a macro's steps only
  fail that run.

## How it works

### The phone connector

The **System → Claude** section turns the app into a remote MCP server that the user adds in
claude.ai as a custom connector, so their own Claude chat (any plan, any Claude app) can see
and control the game. A phone has no public address, so the app keeps a WebSocket open to the
user's relay, a small Cloudflare Worker on their own account ([relay/README.md](../relay/README.md)).

- `PhoneConnector.kt`: the socket (reconnects with backoff), turns itself off after 30 minutes
  without tool calls, and maps the connector's tools (screenshot, zoom, tap, swipe, back, wait,
  walk, read_text, find_template, list_templates, list_macros, read_macro, start_macro,
  macro_status, stop_macro, save_template, save_macro, launch_game, floating_controls,
  wake_screen, update_app, update_macros, delete_macro, stuck_screenshot, read_list) onto `PhoneTools`. tap
  and swipe fold the floating buttons first when their window covers the point.
- `SavedLists.kt`: named lists that a macro's step reads off the game and saves on the phone
  (in the macro's `MacroStore`): entries with an amount, "?" when unknown, "unsure" when two reads
  disagreed, "999+" when the screen stops counting there (the amount is then the least it can be).
  The macro's page shows them with a search box, `read_list` reads them for Claude
  without the game, and other steps ask `SavedLists.amount` (null = unknown, never zero).
- `logic/ScrollRows.kt`: reads a scrolled list of evenly spaced rows where rows may repeat word for
  word, counting every copy. A long scroll is joined by the names when they fit only one way; rows
  that look alike are passed with scrolls shorter than one row, so their heights say how far the
  list moved. Rows of unequal height are passed with short scrolls only. A list that leaves a gap is not
  returned.
- `StuckShots.kt`: when a macro gets stuck, fails with an error or makes a safety stop, the runner
  saves the screen it stopped on (a 1024 px JPEG plus a note: macro, reason, step, last screen) in
  the app's own storage, newest 20 kept. The outcome message names the file and `stuck_screenshot`
  shows it to Claude, also for scheduled runs nobody watched. Never uploaded anywhere else.
- `ScreenWake.kt`: turns the screen on and keeps it on while Claude or a macro drives the game.
  An all-black capture is never taken for "the game isn't in front": screenshots say so, taps on
  a black frame are refused, and a macro stops after 2 minutes of black.
- `PhoneTools.kt`: the tools, behind the safety layer (`ClaudeSafety.kt`, enforced in code, not
  just the prompt): taps only while the game is in front; every tap goes through
  `Context.tap`'s purchase guard; screens offering a purchase are refused (a second attempt
  turns the connector off); taps on sell/discard/release/exchange/... or on screens naming the
  premium currency (game.yaml `safety`, except while a `reward_words` phrase shows it is a reward
  being received) ask the user on the phone (`AskOverlay.kt`; after 45 s without an answer,
  because connector tool calls time out at 60 s, the question moves to a notification). Macros run in the background
  (`start_macro` / `macro_status`) for the same reason; library macro names can't be replaced.
- `McpServer.kt`: the MCP JSON-RPC (initialize, ping, tools/list, tools/call), unit tested.
- `ClaudePrompt.kt`: what Claude is told about the game (game.yaml `claude`).
- Tokens: a phone token (app → relay) and a connector token (Claude → relay), 256-bit random,
  stored encrypted with an Android Keystore AES key (`ClaudeSettings.kt`), never logged.

![A chat asks Claude to roll a die until it shows a six; Claude takes screenshots, taps the game's button and reports the result](media/claude-connector.webp)

| Claude takes a screenshot | It taps and reads the result | It keeps going | It says when it is done |
|---|---|---|---|
| ![Claude takes a screenshot](media/claude-connector-1.jpg) | ![It taps and reads the result](media/claude-connector-2.jpg) | ![It keeps going](media/claude-connector-3.jpg) | ![It says when it is done](media/claude-connector-4.jpg) |

### The logic pack

#### How a build reaches the phone

`android.yml` builds the APK and `logic.zip` (`gradle -p android logicPack`) from the same
compile. It attaches both to the branch's `dev-<branch>` pre-release, and its notes carry
`shell: <SHELL_ID>` and `commit: <sha>`.

A dev build checks its branch every 3 minutes while the connector is on and idle. Claude's
`update_app` tool and System → Updates check it on demand.

- **Same shell** (the notes' `shell` equals the installed app's `BuildConfig.SHELL_ID`): the app
  downloads `logic.zip` and loads it with a class loader that takes the `logic` package from the
  pack and everything else from the app. There is no install, no restart and no Play Protect
  prompt, and the next macro run uses the new logic. A macro that is already running keeps the
  logic it started with.
- **Shell changed:** the APK has to be installed as before, which needs the user's approval
  while Play Protect blocks it. A pack built for another shell is never loaded.

`SHELL_ID` is a hash of every shell file, plus the Gradle build files and game.yaml. Any change to them, even
a comment, means a new install.

## Limits

- Every new screen capture needs the user's yes in Android's own question; see *Back on after a dev self-update* under Updates and releases.
- Play Protect can block an unattended install. The app never taps *Install anyway* and doesn't retry that version.
- Release builds don't load logic packs ([The logic pack](#the-logic-pack)).
- A connector tool call must finish within 60 s, so macros run in the background and a question to the user moves to a notification after 45 s.

### The logic pack

- A change to the shell (any shell file, the Gradle build files or game.yaml, even a comment) needs a new install.
- A pack built for another shell is never loaded.
- A macro that is already running keeps the logic it started with.
