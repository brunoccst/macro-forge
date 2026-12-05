# Recording a run played by hand

Instead of working a route out tap by tap, the user plays it once by hand while the app records
it. An agent then reads the recording through the phone connector and turns it into a fixed
macro or route (the game app's own converter does that; macro-forge only records and splits).

## What is recorded

- **Touches**: every tap, hold and swipe, with the finger's own path and timing (taps, long
  holds, and swipes that turn without lifting). The game gets every touch as usual.
- **Frames**: a screenshot of the game every `recording.frame_ms` (default 500 ms).
- **Text lines**: the text on each frame is read (OCR); lines that match a pattern from
  `recording.text` (default: obtained, received, acquired) are kept with the time they showed.
  Games use it for the banner that shows an item was picked up.
- **Map views**: frames whose text matches `recording.map_views` (default: area map, world map)
  are listed as map views: the area map the player opened, to check positions against.

Everything stays **on the phone** (the app's external files folder, `recordings/<name>/`). The frames
are screenshots of an account: never commit them. An agent gets the moves, lines and map views as
JSON with `read_recording`, and single frames as pictures when it asks for them.

## One-time setup: pair the app with Wireless debugging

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

After a restart or a Wi-Fi change Android turns Wireless debugging off. The app says so (System →
Setup → Recording, and when recording fails): turn it back on in Developer options; the pairing
stays.

## Recording

- On the phone: tap **⏺ Record** on the floating buttons, play, tap **⏹ Stop recording**, name it.
- From the connector: `start_recording`, the user plays, `stop_recording` with a name. While a
  recording runs, the connector's tap and swipe tools are refused.
- Then `list_recordings`, `read_recording` (JSON; `frame_ms` or `map_view` for a picture) and
  `delete_recording`.

## From recording to steps

`tools/macroforge_recording.py` splits the JSON into taps, long presses, holds ("walks"),
flicks and swipes that turn without lifting (notation in the file's docstring):

```
python tools/macroforge_recording.py summary recording.json
python tools/macroforge_recording.py steps recording.json --timeline
```

The procedure is `.claude/skills/record-run/SKILL.md`.

## Game profile

`recording:` in `game.yaml` (see `game-profile.md`). Without it the defaults above apply.
