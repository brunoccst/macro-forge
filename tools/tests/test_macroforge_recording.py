"""The recording splitter: made-up recordings, no phone, no images."""
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools"))
import macroforge_recording as rec  # noqa: E402


def _tap(i, x, y, label=None, gap=800, down=0):
    g = {"i": i, "down_ms": down, "gap_ms": gap, "dur_ms": 70, "points": [[0, x, y], [70, x, y]]}
    if label:
        g["label"] = label
    return g


def _hold(i, x0, y0, x1, y1, ms, gap=600):
    # press, slide in the first 150 ms, then stay
    return {"i": i, "gap_ms": gap, "dur_ms": ms, "points": [[0, x0, y0], [150, x1, y1], [ms, x1, y1]]}


def _recording(gestures, **extra):
    return rec.parse({"version": 2, "name": "demo-map-1", "screen": [2400, 1080], "end_ms": 60000, "gestures": gestures, **extra})


def _trip():
    gs = [
        _tap(0, 0.95, 0.9, "Map"),
        _tap(1, 0.20, 0.06, "Inventory"),
        _hold(2, 0.5, 0.65, 0.4, 0.65, 800, gap=4000),     # walk left
        {"i": 3, "gap_ms": 500, "dur_ms": 180, "points": [[0, 0.5, 0.65], [180, 0.5, 0.5]]},  # flick up
        _hold(4, 0.5, 0.65, 0.6, 0.65, 163),                # too short for a walk: a swipe
        _hold(5, 0.5, 0.65, 0.6, 0.65, 1604),               # walk right
        _tap(6, 0.41, 0.40),                                # a chest
    ]
    for k, g in enumerate(gs):
        g["i"] = k
    return gs


def test_classify_moves():
    ms = rec.moves(_recording(_trip()))
    assert [m.kind for m in ms] == ["tap", "tap", "walk", "flick", "swipe", "walk", "tap"]
    assert ms[2].token == "L 800"
    assert ms[3].token == "U"
    assert ms[5].token == "R 1600"
    assert ms[0].label == "Map"


def test_long_press_is_not_a_tap():
    g = {"i": 0, "gap_ms": 0, "dur_ms": 900, "points": [[0, 0.3, 0.3], [900, 0.3, 0.3]]}
    assert rec.classify(g).kind == "long_press"


def test_turning_swipe_keeps_the_finger_down():
    # right for 1 s, then up for 0.5 s without lifting: one walk with a turn
    pts = [[0, 0.5, 0.65], [100, 0.55, 0.65], [1000, 0.55, 0.65], [1100, 0.52, 0.25], [1600, 0.52, 0.25]]
    m = rec.classify({"i": 0, "gap_ms": 0, "dur_ms": 1600, "points": pts})
    assert m.kind == "walk"
    assert m.tokens[0].startswith("R ")
    assert len(m.tokens) == 2 and m.tokens[1].startswith("+U")


def test_quick_slide_down_at_the_end_of_a_hold():
    pts = [[0, 0.5, 0.65], [100, 0.38, 0.65], [1200, 0.38, 0.65], [1300, 0.48, 0.95], [1330, 0.48, 0.95]]
    m = rec.classify({"i": 0, "gap_ms": 0, "dur_ms": 1330, "points": pts})
    assert m.kind == "walk" and m.tokens[-1] == "+D"


def test_second_finger_does_not_break_loading():
    r = _recording([dict(_tap(0, 0.5, 0.5), multi_touch=True)])
    assert rec.moves(r)[0].kind == "tap"


def test_timeline_puts_banners_after_the_tap_that_caused_them():
    gestures = [_tap(0, 0.4, 0.4, down=1000), _tap(1, 0.6, 0.6, down=5000)]
    r = _recording(gestures, lines=[{"ms": 1400, "text": "Obtained a thing", "x": 0.5, "y": 0.3}],
                   map_views=[{"ms": 3000, "frame": "frames/f0003000.jpg"}])
    kinds = [(it["type"], it["t"]) for it in rec.timeline(r)]
    assert kinds == [("move", 1000), ("banner", 1400), ("map_view", 3000), ("move", 5000)]


def test_load_and_cli(tmp_path, capsys):
    f = tmp_path / "recording.json"
    f.write_text(json.dumps({"version": 2, "name": "x", "screen": [2400, 1080], "end_ms": 5000, "gestures": _trip()}))
    assert rec.main(["summary", str(f)]) == 0
    out = capsys.readouterr().out
    assert "walk L 800" in out and "tap" in out
    assert rec.main(["steps", str(f)]) == 0
    steps = json.loads(capsys.readouterr().out)
    assert steps[2]["tokens"] == ["L 800"]


def test_an_error_recording_is_refused():
    try:
        rec.parse({"error": "no touches"})
    except ValueError as e:
        assert "no touches" in str(e)
    else:
        raise AssertionError("expected ValueError")


def _leg_recording():
    gs = [
        _tap(0, 0.9, 0.9, "Enter", gap=1000, down=2500),
        _hold(1, 0.5, 0.65, 0.4, 0.65, 1800, gap=800, ),
        _tap(2, 0.5, 0.5, "Shop", gap=500, down=6000),
        _tap(3, 0.5, 0.6, "Exchange", gap=300, down=6500),   # 0.5 s after Shop: folds
        _hold(4, 0.5, 0.65, 0.6, 0.65, 3000, gap=1000, ),
    ]
    gs[1]["down_ms"] = 3000
    gs[4]["down_ms"] = 8000
    return rec.parse({"version": 2, "name": "d", "screen": [2400, 1080], "end_ms": 14000, "gestures": gs,
                      "lines": [{"ms": 11000, "text": "Obtained a key", "x": 0.5, "y": 0.3}]})


def test_legs_cut_at_labels_and_banners():
    ls = rec.legs(_leg_recording())
    assert [l.name for l in ls] == ["Enter", "Shop", "Exchange + Obtained a key", "end"]
    assert sum(l.ms for l in ls) == 14000
    assert "L 1800" in ls[1].moves
    assert ls[2].start_ms == 6070 and ls[2].ms == 4930   # the quick Exchange tap folds into the leg after it


def test_compare_maps_legs_to_parts():
    r = _leg_recording()
    parts = {"run": (30000, 1), "run › shop": (9000, 1), "run › shop › pay": (4000, 1)}
    rows = rec.compare(r, parts, {"shop|exchange": "shop"})
    shop = next(x for x in rows if x["part"] == "shop")
    assert shop["macro_ms"] == 9000 and shop["ratio"] == round(9000 / shop["manual_ms"], 2)   # the inner part isn't counted twice
    assert any(x["part"] is None for x in rows)                                                # unmapped legs stay visible
    assert "shop" in rec.compare_text(rows)


def test_run_parts_reads_a_report():
    assert rec.run_parts({"times": {"a": [1000, 2], "b › c": [500, 1]}}) == {"a": (1000, 2), "b › c": (500, 1)}
