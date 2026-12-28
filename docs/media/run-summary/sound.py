"""Sound of the run summary demo: python sound.py out.wav (tools/demo on PYTHONPATH)."""

import sys

from demo_sound import Track

s = Track(16)
s.music()
for at in (0.1, 0.8, 1.5):  # the die
    for j in range(4):
        s.noise(at + j * 0.1, 0.04, 800, 3500, 90, 0.22, (j - 2) * 0.2)
s.chime(2.2, (74, 78, 81, 86), 0.12, 0.2)
s.tap(4.9)
s.noise(5.6, 0.25, 300, 2500, 12, 0.1)
for k, n in enumerate((67, 71, 74, 79)):
    s.chime(6.0 + k * 0.25, (n,), gain=0.09)
s.noise(8.7, 0.5, 300, 2000, 6, 0.08)
s.chime(9.9, (74, 81), 0.12, 0.12)
s.save(sys.argv[1])
