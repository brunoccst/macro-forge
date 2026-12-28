"""Sound of the daily schedule demo: python sound.py out.wav (tools/demo on PYTHONPATH)."""

import sys

from demo_sound import Track

s = Track(17)
s.music()
s.tap(1.4)
s.tap(3.0)
s.chime(1.6, (74, 79), 0.1)
for k in range(14):  # the clock
    s.noise(5 + k * k * 0.0154, 0.03, 2000, 6000, 120, 0.2, (k % 2) * 0.4 - 0.2)
s.chime(8.9, (81, 86, 89), 0.14, 0.22)
for k in range(10):  # the die
    s.noise(10 + k * 0.24, 0.04, 800, 3500, 90, 0.2, (k % 3 - 1) * 0.3)
s.chime(13.0, (74, 78, 81, 86), 0.12, 0.2)
s.save(sys.argv[1])
