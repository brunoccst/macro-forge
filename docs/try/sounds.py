"""The page's sounds, made with tools/demo/demo_sound.py (needs numpy, scipy and ffmpeg):
`python docs/try/sounds.py` writes sound/*.mp3; `python docs/try/sounds.py mix heard.json out.wav` puts the sounds
the page reported ([[seconds, clip], [seconds, "tune", loop], ..., [end, "end"]]) on one track, for the film."""
import json
import subprocess
import sys
import tempfile
from pathlib import Path

HERE = Path(__file__).parent
sys.path.insert(0, str(HERE.parents[1] / "tools" / "demo"))
import numpy as np  # noqa: E402
from demo_sound import PAD, R, Track  # noqa: E402
from scipy.io import wavfile  # noqa: E402

LOOP = 9.6  # seconds: the whole round of the tune, as quest.js says


def tap(t):
    t.tap(0)


def roll(t):
    for k, at in enumerate((0, 0.11, 0.21, 0.34, 0.5, 0.58)):
        t.noise(at, 0.08, 500, 3200, 60, gain=0.3 - k * 0.03, pan=[-0.2, 0.2][k % 2])


def six(t):
    t.chime(0, (74, 78, 81, 86), 0.09)


def none(t):
    t.chime(0, (64, 60), 0.18)


def done(t):
    t.chime(0, (74, 81, 86))


CLIPS = {"tap": (tap, 0.3), "roll": (roll, 0.8), "six": (six, 1.8), "none": (none, 1.8), "done": (done, 2.2)}


def wav(name, path):
    if name == "meadow":
        track = Track(LOOP, loop=True)
        track.music()
        track.m *= 0.6  # under the effects
        track.save(path, peak=None)
    else:
        make, seconds = CLIPS[name]
        track = Track(seconds)
        make(track)
        track.save(path, peak=None, fade=0.05)


def mix(heard, out, tmp):
    def load(name):
        wav(name, tmp / f"{name}.wav")
        return wavfile.read(tmp / f"{name}.wav")[1] / 32767

    end = heard[-1][0]
    m = np.zeros((int(R * end), 2))
    tunes = [e for e in heard if e[1] in ("tune", "end")]
    for (start, _, name), after in zip(tunes, tunes[1:]):
        if name:
            x = load(name)[int(PAD * R) : -int(PAD * R)]
            a, b = int(start * R), int(after[0] * R)
            piece = np.resize(x, (b - a, 2))
            ramp = np.minimum(1, np.minimum(np.arange(b - a), np.arange(b - a)[::-1]) / (0.25 * R))
            m[a:b] += piece * ramp[:, None]
    for at, name, *_ in heard:
        if name not in ("tune", "end"):
            a = int(at * R)
            x = load(name)[: len(m) - a]
            m[a : a + len(x)] += x
    wavfile.write(out, R, (np.clip(m, -1, 1) * 32767).astype("int16"))


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as d:
        tmp = Path(d)
        if sys.argv[1:2] == ["mix"]:
            mix(json.loads(Path(sys.argv[2]).read_text()), sys.argv[3], tmp)
        else:
            (HERE / "sound").mkdir(exist_ok=True)
            for name in ["meadow", *CLIPS]:
                wav(name, tmp / f"{name}.wav")
                subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", tmp / f"{name}.wav", "-b:a", "96k",
                                HERE / "sound" / f"{name}.mp3"], check=True)
