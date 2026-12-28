# macro-forge

A toolkit to build and manage screen-reading macros for a mobile game, running on the Android
phone itself: screen capture to read the screen, an accessibility service to tap. No PC and no
root. Claude can drive the phone and write macros through the app's phone connector (an MCP
server).

macro-forge is the generic part. A game app uses it and adds what is its own:

- a `game.yaml` profile: the game's package, safety words (purchases, premium currency), macro
  groups, run report fields, the app's name and id;
- a game plugin (a Kotlin object implementing `macroforge.logic.GamePlugin`) with the game's own
  macro steps;
- its macros, screen templates, icons and art.

## See it in action

**Try it yourself.** The floating buttons, clickable in your browser over the made-up starter game: pick a macro, set
its option, start, pause and stop it.

[![A visitor opens the floating menu, picks a macro, sets its option and starts it; the die is rolled until a six comes up and a message says how it went](docs/media/clickable-menu.webp)](https://brunoccst.github.io/macro-forge/try/)

[▶ Try it](https://brunoccst.github.io/macro-forge/try/) · [watch it with sound](https://brunoccst.github.io/macro-forge/#clickable-menu)

**The floating buttons.** The round handle's ring says what is going on: blue while a macro runs, amber when paused, orange while Claude plays, red while a run is recorded.

[![The floating buttons over a game: a macro starts, is paused and stopped, Claude takes control and a run is recorded, and the ring round the handle changes colour](docs/media/floating-controls.webp)](https://brunoccst.github.io/macro-forge/#floating-controls)

[▶ Play it with sound](https://brunoccst.github.io/macro-forge/#floating-controls)

**Picking a macro.** Pick a macro in the app, set its options, select it, and start it from the floating buttons over the game.

[![The Macros page: a macro is picked, an option changed and the macro selected, then started over the game, and a message says how it went](docs/media/picking-a-macro.webp)](https://brunoccst.github.io/macro-forge/#picking-a-macro)

[▶ Play it with sound](https://brunoccst.github.io/macro-forge/#picking-a-macro)

**Claude playing through the phone connector.** Ask in a Claude chat, and Claude looks at the phone's screen and taps for you.

[![A chat asks Claude to roll a die until it shows a six; Claude takes screenshots, taps the game's button and reports the result](docs/media/claude-connector.webp)](https://brunoccst.github.io/macro-forge/#claude-connector)

[▶ Play it with sound](https://brunoccst.github.io/macro-forge/#claude-connector)

**More demos**, each in the doc that explains the feature:

- [The purchase guard](https://brunoccst.github.io/macro-forge/#purchase-guard): The app never buys: Claude's tap on a purchase popup is refused, and a macro that meets one stops without tapping there.
- [Recording a run and replaying it](https://brunoccst.github.io/macro-forge/#recording): Play a run once by hand, name it, and the app plays the same touches back.
- [When something is missing](https://brunoccst.github.io/macro-forge/#missing-element): When what a macro expects is not there, it saves a screenshot, searches, and reports it.
- [The end-of-run message and Statistics](https://brunoccst.github.io/macro-forge/#run-summary): One card says how a run went, and Statistics keeps every run of each macro.
- [Updates with no install](https://brunoccst.github.io/macro-forge/#updates): Changed macros and logic reach the phone by themselves, with no app install.
- [The daily schedule](https://brunoccst.github.io/macro-forge/#daily-schedule): Pick a macro once, and it runs every day after the game's reset.
- [Writing a macro](https://brunoccst.github.io/macro-forge/#writing-a-macro): A macro is a short file. Here is what each line of the starter's does on screen.

<sub>The demos are mock-ups drawn for this project with the made-up starter game; `tools/demo/film.js` makes them from `docs/media/<demo>/`.</sub>

## Layout

- `android/core`: the Android library. The shell (`macroforge`: permissions, taps, screen
  capture, OCR, the phone connector, the UI, the updater, the macro runner) and the generic macro
  steps (`macroforge.logic`), which also ship on their own as a downloadable logic pack.
- `relay`: a Cloudflare Worker that gives the phone connector a public HTTPS address, so Claude
  can reach the phone as a custom connector (`relay/README.md`).
- `tools/macroforge_pack.py`: checks a game's macros and builds the macro pack the app downloads
  (`python tools/macroforge_pack.py --root <game repo> -o macros.zip`).
- `tools/demo`: draws and films the mock demos in `docs/media` (`node tools/demo/film.js docs/media/<demo>`).
- `docs/try`: a clickable page where a visitor runs a made-up macro. `menu.js`, `menu.css` and `sound.js` know no
  game, so a game app can copy them into its own page (`menu.js` starts with what it needs); `quest.js` is the starter
  game's part. `python docs/try/sounds.py` makes its sounds again, `node docs/media/clickable-menu/record.js` its demo.
- `AGENTS.md`: the rules every agent (and contributor) follows here.
- `.claude/skills/capture-templates`: a Claude skill that captures missing screen templates from
  the live phone through the connector.
- `docs`: [the Android app](docs/android-app.md), [writing macros](docs/writing-macros.md),
  [the game profile](docs/game-profile.md) and [the logic pack](docs/android-app.md#the-logic-pack).
- `starter/game.yaml` and `android/starter`: a made-up game ("Pocket Quest") and its app, with a
  one-step game plugin (`starter.logic.StarterPlugin`). Copy them to start an app for your game.

Build and test it here: `gradle -p android testDebugUnitTest assembleDebug logicPack` (Android
SDK in `android/local.properties` or `ANDROID_HOME`) and `python -m pytest tools/tests`. The
core's own tests run in the starter app (`android/starter/src/test`), against the starter's
profile and plugin.

## Using it in a game app

Add this repository as a git submodule (for example at `core/`) and include the module in the
app's Gradle settings:

```kotlin
include(":core")
project(":core").projectDir = file("../core/android/core")
```

In the app's `gradle.properties`, point the core at the game profile and the app module:

```properties
macroforge.game=../game.yaml
macroforge.app=:app
```

The app module depends on `project(":core")`, takes its `applicationId` from game.yaml's
`application_id`, and overrides the core's default resources (`ic_launcher`, `overlay_*`,
`app_name`) with its own.

## License

MIT
