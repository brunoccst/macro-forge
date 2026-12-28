"""Sound of the updates demo: python sound.py out.wav (tools/demo on PYTHONPATH)."""

import sys

from demo_sound import Track

s = Track(18)
s.music()
for at in (1.4, 9.9):  # typing
    for k in range(4):
        s.noise(at - 0.4 + k * 0.1, 0.04, 1500, 5000, 90, 0.16)
for at in (2.3, 10.6):
    s.tap(at)
for at in (3.0, 11.2):  # on its way
    s.noise(at, 1.2, 400, 1800, 2.5, 0.07, 0.0)
for at in (5.6, 14.4):
    s.chime(at, (74, 79, 86), 0.1, 0.18)
for at in (7.2, 15.4):
    s.chime(at, (67, 74), 0.1)
s.save(sys.argv[1])
