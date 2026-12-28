"""Sound of the missing element demo: python sound.py out.wav (tools/demo on PYTHONPATH)."""

import sys

from demo_sound import Track

s = Track(18)
s.music()
s.steps(1, 3.2)
s.chime(3.7, (62, 56), 0.14, 0.22)
s.noise(4.0, 0.07, 1000, 6000, 60, 0.4)  # the shutter
s.noise(4.1, 0.05, 800, 4000, 70, 0.3)
s.steps(6.6, 10.8)
for k in range(4):
    s.chime(6.9 + k, (86,), gain=0.08)
s.tap(11.35)
s.chime(11.6, (79, 83, 86), 0.08)
s.chime(13.2, (74, 78, 81, 86), 0.12, 0.2)
s.save(sys.argv[1])
