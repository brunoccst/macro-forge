"""Sound of the macro writing demo: python sound.py out.wav (tools/demo on PYTHONPATH)."""

import sys

from demo_sound import Track

s = Track(18)
s.music()
for at in (2.0, 3.8, 5.0, 6.2, 7.0, 8.0, 9.0, 9.7, 10.4, 11.6):  # the highlighted line moves
    s.chime(at, (86,), gain=0.07)
for at in (5.2, 8.2, 10.6):  # the die
    for j in range(5):
        s.noise(at + j * 0.11, 0.04, 800, 3500, 90, 0.22, (j - 2) * 0.2)
s.chime(12.4, (79, 83, 86), 0.1, 0.2)
s.chime(14.4, (74, 78, 81, 86), 0.12, 0.2)
s.save(sys.argv[1])
