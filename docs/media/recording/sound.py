"""Sound of the recording demo: python sound.py out.wav (tools/demo on PYTHONPATH)."""

import sys

from demo_sound import Track

s = Track(20)
s.music()
for at in (1.1, 3.35, 4.95, 6.25, 6.95, 9.75, 11.65, 12.85, 13.95, 15.75, 17.05):
    s.tap(at)
s.chime(1.4, (67, 74), 0.1)
for at in (3.5, 5.1, 14.1, 15.9):  # the die
    for j in range(4):
        s.noise(at + j * 0.09, 0.04, 800, 3500, 90, 0.22, (j - 2) * 0.2)
for at in [8.2 + 0.1 * k for k in range(11)]:  # typing
    s.noise(at, 0.04, 1500, 5000, 90, 0.14)
for at in (6.4, 17.2):  # the chest
    s.chime(at, (79, 83, 86), 0.08)
s.chime(18.1, (74, 78, 81, 86), 0.12, 0.2)
s.save(sys.argv[1])
