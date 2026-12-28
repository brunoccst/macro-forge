"""Sound of the floating buttons demo: python sound.py out.wav (tools/demo on PYTHONPATH)."""

import sys

from demo_sound import Track

s = Track(16)
s.music()
for t in (1.2, 4.6, 5.6, 7.6, 11.6, 12.4, 13.5):
    s.tap(t)
s.chime(1.4, (67, 74), 0.1)  # running
s.chime(5.8, (74, 67), 0.14)  # paused
s.chime(7.8, (67, 62), 0.12)  # stopped
s.chime(8.55, (69, 76, 81), 0.1)  # Claude
s.chime(11.8, (81, 81), 0.16)  # recording
s.steps(8.6, 10.8)
s.steps(12.4, 14.6)
s.save(sys.argv[1])
