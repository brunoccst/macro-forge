---
name: record-run
description: Record a run the user plays by hand on the phone (taps, holds, banners, area maps) and read it back, to turn it into a fixed macro or route. Use for "I'll play it, you build the path", or when mapping by hand is slow.
---

# Record a run played by hand

Use it when a route is faster to play once than to map: a dungeon map with many items, a walk
with hidden spots. Phone work: only one agent drives the phone at a time, through the phone
connector. The recording never leaves the phone except through `read_recording`; never commit
frames, recordings or screenshots (AGENTS.md 5.2).

1. **Check the pairing.** Call `macro_status` and `list_recordings`. Then `start_recording`. If it says
   recording isn't set up, or Wireless debugging is off, tell the user what the message says (the
   steps are in `docs/recording.md`) and stop: pairing needs the user. Don't retry in a loop.
2. **Get the user to the start.** Ask them to stand where the run begins (a dungeon's arrival
   point, a map's entrance) and tell them what to do: play the whole route as they would, open the
   area map once on each map (it is kept as a map view), pick up every item, and stop where the
   route ends. A tap on an item shows its banner; that is what places it.
3. **Record.** `start_recording`, then wait: don't tap or swipe (the connector refuses it). Poll
   `macro_status` only if the user asks. When they say they are done: `stop_recording` with a
   name `<place>-map-<n>` (lowercase, digits, `-`, `_`).
4. **Read.** `read_recording` with the name; save the JSON text to a file outside any repository
   (for example `/tmp/<name>/recording.json`). For a picture: `read_recording` with `frame_ms`
   (the time of a move's `down_ms`, or a banner's `ms`) or `map_view` (0, 1, ...). Look at the
   map views and at the frames before the banners: they tell where each item is.
5. **Split.** `python tools/macroforge_recording.py summary /tmp/<name>/recording.json`, then
   `legs` for the run cut into timed stretches, `compare` to set it beside a macro run's timed parts, `steps ... --timeline` for the moves, banners and map views in time order. Holds are "walks"
   with a direction and a time; taps carry the text under them.
6. **Convert.** The game app owns the conversion into its own data (its `map-dungeon` skill, in
   the repository of the game). Positions from holds are approximate: check them against the
   map views, and fix them with one check run.
7. **Save and test.** Put the converted data in the game repository, run its tests, run the macro
   on the phone only when the user says the phone is free, close the game after phone work, and
   open a pull request saying what still needs a phone test.
8. **Clean up.** `delete_recording` once the data is merged, unless the user wants it kept.

Ask yourself whether the lesson applies to the other macros of the game: say so in the pull request.
