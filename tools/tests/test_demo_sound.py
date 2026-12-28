"""The demos' sound tool: a looping track repeats without a seam."""
import sys
from pathlib import Path

import pytest

np = pytest.importorskip("numpy")
wavfile = pytest.importorskip("scipy.io.wavfile")
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "demo"))
from demo_sound import PAD, R, Track  # noqa: E402


def test_loop_carries_the_tail_to_the_start(tmp_path):
    track = Track(1.0, loop=True)
    track.add(0.9, np.ones(int(R * 0.2)) * 0.1)  # 0.1 s of it is past the end
    assert track.m[: int(R * 0.09), 0].min() > 0
    track.save(tmp_path / "a.wav", peak=None)
    saved = wavfile.read(tmp_path / "a.wav")[1]
    pad, length = int(PAD * R), int(R * 1.0)
    assert len(saved) == length + 2 * pad
    # what a player meets when it jumps back is what would have followed
    assert np.array_equal(saved[:pad], saved[length : length + pad])
    assert np.array_equal(saved[pad : 2 * pad], saved[length + pad :])


def test_a_track_that_does_not_loop_stops_at_its_end(tmp_path):
    track = Track(1.0)
    track.add(0.9, np.ones(int(R * 0.2)) * 0.1)
    assert not track.m[: int(R * 0.5)].any()
    track.save(tmp_path / "a.wav")
    assert len(wavfile.read(tmp_path / "a.wav")[1]) == R
