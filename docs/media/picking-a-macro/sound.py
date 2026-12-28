"""Sound of the macro picking demo: python sound.py out.wav (tools/demo on PYTHONPATH)."""

import sys

from demo_sound import Track

s = Track(17)
s.music()
for t in (1.25, 2.75, 4.5, 5.35, 7.7, 11.2):
    s.tap(t)
for t in (5.85, 6.2):  # typing
    s.noise(t, 0.05, 1500, 5000, 80, 0.2)
s.chime(7.9, (74, 79), 0.1)
s.chime(11.45, (67, 74), 0.1)
for k in range(4):  # the die
    for j in range(3):
        s.noise(12 + k * 0.45 + j * 0.05, 0.04, 800, 3500, 90, 0.22, (j - 1) * 0.3)
s.chime(14.1, (74, 78, 81, 86), 0.12, 0.2)
s.save(sys.argv[1])
