# The game profile (`game.yaml`)

`game.yaml` says which game an app plays (the starter's is `starter/game.yaml`). The core asks
the profile instead of naming a game, so the same code serves any game with its own profile.

## How to use

Edit `game.yaml` in the game app's repository. The user never edits it. A new field needs a default so older `game.yaml` files keep working.

## Reference

### Main keys

| Key | What it is |
|---|---|
| `name` | The game's name |
| `package` | The game's Android package |
| `activity` | The game's own activity. The same package with another activity in front is a commercial (`ad_in_front()`, `leave_ad`) |
| `repo` | The GitHub repo that hosts the app's builds and packs |
| `application_id` | The app's own Android id (its package on the phone). Changing it makes a new app: the old one is not updated |
| `plugin` | The Kotlin object (implements `GamePlugin`) with the game's own macro steps; it ships in the logic pack |
| `safety.purchase_words` | Words that mean an offer to pay: a game's own steps and `blockers` don't answer such a question |
| `safety.premium_words` | Words that mean premium currency, for the same checks |
| `safety.guarded_words` | Optional. The currency nothing may spend or buy (the purchase guard, `SpendGuard.kt`), for Claude and for macros. Without it, `premium_words` |
| `safety.guarded_pictures` | Optional. Templates of that currency's picture, for a price shown with no word: found beside a number on a screen that asks (Cancel / No or a spending word), it counts as an offer. Give the template a `region` below the top bar, so the balance there never matches. A template not captured yet is skipped |
| `safety.reward_words` | Optional. Words that show the premium currency on screen is a reward being received (a commercial's reward, a login bonus): with one on screen, a guarded word is not an offer. The game's purchase popup and irreversible buttons still count |
| `groups` | The macro groups in tab order: `id` (a macro's `group:` and its folder in `macros/`), `title`, `icon` (`res/drawable/ic_<icon>.xml`) |
| `plugin_steps` | The plugin's steps that describe themselves in the app's "How it works": a macro using one needs no `how:` list (checked by `tools/macroforge_pack.py`) |
| `pack.common`, `pack.folders` | Where the macro pack takes its templates from: the shared folder (default `templates/common`) and the folder of template folders (default `folders`). A folder `<name>/` holds its pictures (`.png`, `.jpg`), `library.yaml` and data files; one with a `templates/` subfolder gives what is in it plus the `.yaml` files next to it. Both may lie under `macros/`: what is in them is never read as a macro |

### Other keys

| Key | What it is |
|---|---|
| `app_name`, `tagline`, `about` | The app's name, the line under it and the Home page's text |
| `safety.shop_screen`, `shop_close`, `shop_safe` | The purchase guard: while the shop template shows, macros may only tap `shop_safe` templates |
| `daily_reset` | When the game's day starts, `"HH:MM"` in UTC (e.g. `"15:00"`): the Daily schedule runs its macro a few minutes after it. The user can set another time on System → Settings. Without it: midnight UTC |
| `recovery_macro` | A macro name. A routine runs it between every pair of steps, whatever the step ended on, so a screen a step left behind doesn't make later steps fail. Not run while the routine is skipping (after a failed `required:` step), after the last step that runs, or after itself. Without it: nothing runs |
| `blockers` | What a walk may answer by itself when it stops with no battle and a "!" is in front (something blocks the street): `bubble` = the templates of that "!"; `rules` = a list of `{phrase, button, option}`. The question's text is read; the first rule whose `phrase` it holds gets its `button` tapped (default `Yes`) and the walk goes on. A rule with an `option` (the name of a macro option) only counts while that option is on: use it for items the game uses up, and declare the option off by default. Never answers while a purchase or premium-currency word is on screen. Logged on every answer ("blocked walk: ..."). Code: `macroforge/logic/BlockedWalk.kt`; a game's walk calls `BlockedWalk.clear(ctx)` when it stalls |
| `replay` | How a recorded run is replayed (`replay` step, `docs/recording.md`): `battle_macro` = the macro that fights a battle the recording doesn't have, `battle_screen` = the screen (a name from that macro's `screens`) that shows a battle is on. Without it a replay stops when a battle starts that isn't in the recording |
| `recording` | What a recording of a run played by hand keeps (`docs/recording.md`): `frame_ms` = a frame of the screen this often (default 500; 200-5000), `text` = regular expressions (case ignored) for text lines worth keeping with their time, e.g. the banner of a picked-up item (default `obtained`, `received`, `acquired`), `map_views` = regular expressions for the text of an area map, so its frames are listed as map views (default `area map`, `world map`), `map_view_templates` = template names: a frame that shows one of them is also a map view (for a map that shows no words, only a mark; default none). A broken pattern is skipped. Without it the defaults apply |
| `adb_name` | The name the phone's Wireless debugging list shows for the app's pairing (default `app_name`). Spaces are sent as hyphens (`My App` shows as `My-App`), because Android cuts the name at the first space. It is stored when pairing: after changing it, Forget the old pairing in Wireless debugging and pair again |
| `relay_guide` | The web address of the relay setup guide the app links to (default: the repo's `relay/README.md`) |
| `claude` | What Claude is told about the game: extra how-to lines, premium-currency examples, the example macro, a reward text example, extra macro-format lines |

### Global parameters

`globals:` lists options many macros share, set once on System → Settings → Global parameters
(`Globals.kt`) instead of on one macro the others copy, for example the team to use or a skill
per slot. Each is written like a macro option (`default`, `choices`, `help`, `type`). A macro
option follows one with `global: <key>`: it gets a "Global" choice (shown with the global's
value), which is its default unless it gives another, and while it is set to it the run uses the
global's value. Any other value is that macro's own, so each macro keeps its own config. The
macro pack's copy of game.yaml is read first, so a new global reaches the phone with the pack.

Each global on the Settings card shows "N macros use their own value" with a "Reset all to Global" button, and the card ends with "Reset every macro to Global". Both ask first (listing the macros and their values), then save "global" explicitly in every macro option that follows the global, including copies taken over from inner macros, and change nothing else. Any global a game declares gets this by itself.

```yaml
globals:
  team: {default: current, choices: [current, 1, 2, 3], help: "the team to use"}
```

### Run reports

Macros write one report per round to `files/runs.log` . The
outcome card and the Statistics page show them by `reports:`: its `title` names the Statistics
section, and each field says how a key shows. A switch (true/false) shows its `show` text when on
and its `total` counts the reports with it on; a number shows `show` with `{value}` and its total
adds up (`of:` gives "x of y"); a text's total counts each value (`{Value}`). `card:` also puts the
total on the outcome card, and `duration: true` shows seconds as a time.

## How it works

### How it reaches the phone

The build bakes `game.yaml` into the app (`BuildConfig.GAME_YAML`, read by `GameProfile.kt`)
and puts its `package` in the manifest (`${gamePackage}`, so the app may see and open the game).
The app's own code asks `GameProfile.current`. The file is part of the app's fingerprint
(`SHELL_ID`), so changing it means a new app build.

The app's macro pack can carry a copy too. The logic pack reads it through
`macroforge/logic/Game.kt` (`Game.of(ctx)`), so a fix to, say, the safety words reaches the logic with the
next macro pack. Without a pack copy the logic uses the app's own.

### The game plugin

The profile holds values; the game's own *code* sits behind `macroforge/logic/GamePlugin.kt`. The generic
steps (`FlowRun.STEPS`: tap, walk, run, leave_ad, ...) know nothing about the game, and
`FlowRun` hands every other step to the plugin that `Entry.PLUGIN` names. The starter's plugin is
`starter.logic.StarterPlugin` (one example step, `count`). A plugin gives its steps (`actions`), the basic macros they run in code
(`stepUses`, so outer macros still take over those macros' options), their "How it works" words
(`explain`) and a fresh `Run` per macro run for its state. A `Run` can also override `start`, called
before a macro the user started runs (not one run inside another), to close what the game still shows from
before. A game with only YAML macros uses `GamePlugin.None`.

### Rules for code

- App code never names the game: use `GameProfile.current`. Logic code uses `Game.of(ctx)`.
- A new game-specific value goes in `game.yaml` and in `GameProfile`.

## Limits

- Changing `game.yaml` means a new app build, because the file is part of the app's fingerprint (`SHELL_ID`). The macro pack's copy updates the logic's values with no install.
- Changing `application_id` makes a new app: the old one is not updated.
