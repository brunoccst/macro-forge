"""Sound of the purchase guard demo: python sound.py out.wav (tools/demo on PYTHONPATH)."""

import sys

from demo_sound import Track

s = Track(17)
s.music()
s.chime(0.7, (67, 71), 0.08)
s.tap(3.3)
for at in (3.6, 10.85):  # refused
    s.chime(at, (58, 52), 0.14, 0.24)
s.tap(11.55)
s.tap(12.1)
s.chime(13.0, (71, 67, 62), 0.14, 0.2)
s.save(sys.argv[1])
