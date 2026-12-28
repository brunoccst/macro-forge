"""Sound of the Claude connector demo: python sound.py out.wav (tools/demo on PYTHONPATH)."""

import sys

from demo_sound import Track

s = Track(17)
s.music()
s.chime(0.6, (71,), 0.1)  # the message
s.chime(2.05, (69, 76, 81), 0.1)  # Claude takes control
for t in (3.6, 13.8):
    s.chime(t, (76,), 0.1)
for at in (4.65, 7.65, 10.65):
    s.tap(at)
    for j in range(9):
        s.noise(at + 0.35 + j * 0.065, 0.05, 700, 3000, 80, 0.25, s.rs.uniform(-0.4, 0.4))
s.chime(11.65, (74, 78, 81, 86), 0.1, 0.2)
s.save(sys.argv[1])
