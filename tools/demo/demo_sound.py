"""The demos' instruments and sounds (all made here, nothing sampled). A demo's sound.py builds a
Track, places notes and effects on it and saves it. A looping Track repeats without a seam: what rings on
past its end carries on at its start. Needs numpy and scipy."""

import numpy as np
from scipy.io import wavfile
from scipy.signal import butter, sosfilt

R = 44100
#: Seconds saved before and after a loop, so that a player can loop inside the file. An MP3 starts and ends with a
#: little silence of its encoder's own: the player loops from PAD to PAD + the loop's length, past it.
PAD = 0.3


def freq(n):
    return 440 * 2 ** ((n - 69) / 12)


def times(d):
    return np.arange(int(R * d)) / R


class Track:
    def __init__(self, seconds, seed=4, loop=False):
        self.seconds = seconds
        self.loop = loop
        self.n = int(R * seconds)
        self.m = np.zeros((self.n, 2))
        self.rs = np.random.RandomState(seed)

    def add(self, t, x, gain=1.0, pan=0.0):
        i = int(t * R)
        if self.loop:  # past the end is the start again
            at = np.arange(i, i + len(x)) % self.n
        else:
            x = x[: max(0, self.n - i)]
            at = slice(i, i + len(x))
        for side, share in enumerate((np.cos((pan + 1) * np.pi / 4), np.sin((pan + 1) * np.pi / 4))):
            if self.loop:
                np.add.at(self.m[:, side], at, x * gain * share)
            else:
                self.m[at, side] += x * gain * share

    def harp(self, t, note, gain=0.12, d=1.4, pan=0.0):
        q = times(d)
        x = sum(np.sin(2 * np.pi * freq(note) * k * q) * np.exp(-q * (2.2 + k * 1.6)) / k**1.4 for k in range(1, 7))
        self.add(t, x * np.minimum(1, q / 0.004), gain, pan)

    def pad(self, t, note, d, gain=0.04):
        q = times(d)
        env = np.minimum(1, q / 0.5) * np.minimum(1, (d - q) / 0.5)
        x = sum(
            np.sin(2 * np.pi * freq(note) * k * (1 + detune) * q) / k**2
            for k in (1, 2, 3)
            for detune in (-0.002, 0.0025)
        )
        self.add(t, x * env, gain)

    def noise(self, t, d, lo, hi, decay, gain=0.16, pan=0.0):
        q = times(d)
        x = sosfilt(butter(2, [lo, hi], "band", fs=R, output="sos"), self.rs.randn(len(q)))
        self.add(t, x * np.exp(-q * decay), gain, pan)

    def music(self, start=0.0, end=None, beat=0.3):
        """The demos' own tune: a slow round of four chords in G major."""
        chords = [(55, 62, 67, 71, 74), (52, 59, 64, 67, 71), (48, 55, 60, 64, 67), (50, 57, 62, 66, 69)]
        melody = [79, 78, 74, 76, 71, 74, 72, 69]
        end = self.seconds if end is None else end
        t, i = start, 0
        while t < end - 0.2:
            chord = chords[(i // 8) % 4]
            if i % 8 == 0:
                for n in chord[:3]:
                    self.pad(t, n, min(2.6, end - t + 0.4))
            self.harp(t, chord[[0, 2, 3, 4, 3, 2, 4, 3][i % 8]], 0.08, pan=[-0.4, 0.4][i % 2])
            if i % 4 == 0:
                self.harp(t, melody[(i // 4) % 8], 0.10, 2)
            t += beat
            i += 1

    def tap(self, t):
        q = times(0.12)
        x = np.sin(2 * np.pi * 1500 * q) * np.exp(-q * 50) + 0.5 * np.sin(2 * np.pi * 2250 * q) * np.exp(-q * 60)
        self.add(t, x, 0.22)

    def steps(self, a, b, every=0.33):
        t = a
        while t < b:
            self.noise(t, 0.09, 250, 1500, 55, pan=self.rs.uniform(-0.2, 0.2))
            t += every

    def chime(self, t, notes=(74, 81, 86), gap=0.15, gain=0.18):
        for k, n in enumerate(notes):
            self.harp(t + k * gap, n, gain, 1.7)

    def save(self, path, peak=0.8, fade=0.5):
        """Writes the WAV. [peak] is the loudest sample to scale to (None keeps the levels as placed, so that
        clips cut for one page stay as loud as each other), [fade] the seconds faded out at the end. A looping
        Track ignores [fade] and is written with PAD seconds of itself before and after."""
        m = self.m.copy()
        for delay, gain in ((0.19, 0.18), (0.33, 0.10), (0.47, 0.06)):
            k = int(delay * R)
            if self.loop:
                m += np.roll(m, k, axis=0)[:, ::-1] * gain
            else:
                m[k:] += m[:-k][:, ::-1] * gain
        if not self.loop:
            m *= np.minimum(1, (self.seconds - np.arange(self.n) / R) / fade)[:, None]
        m = np.tanh(m * 1.3)
        m *= 0.8 if peak is None else peak / np.abs(m).max()
        if self.loop:
            p = int(PAD * R)
            m = np.concatenate([m[-p:], m, m[:p]])
        wavfile.write(path, R, (m * 32767).astype("int16"))
