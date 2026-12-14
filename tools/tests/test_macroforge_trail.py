"""The trail reader: made-up trails, no phone."""
import gzip
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools"))
import macroforge_trail as trail  # noqa: E402

RUN_A = [
    {"t": 0, "k": "start", "macro": "demo", "start": 1, "source": "app"},
    {"t": 100, "k": "tap", "x": 0.5, "y": 0.5},
    {"t": 200, "k": "part", "in": "demo > map 1"},
    {"t": 5200, "k": "part", "out": "demo > map 1", "ms": 5000},
    {"t": 5300, "k": "fallback", "what": "looked around for the exit", "key": "exit-1", "expected": [0.5, 0.2], "found": [0.6, 0.3]},
    {"t": 9000, "k": "end", "reason": "demo done", "outcome": "DONE", "fallbacks": 1},
]
RUN_B = [
    {"t": 0, "k": "start", "macro": "demo", "start": 2, "source": "app"},
    {"t": 200, "k": "part", "in": "demo > map 1"},
    {"t": 3200, "k": "part", "out": "demo > map 1", "ms": 3000},
    {"t": 4000, "k": "end", "reason": "demo done", "outcome": "DONE", "fallbacks": 0},
]


def _write(path: Path, events, gz=False):
    text = "\n".join(json.dumps(e) for e in events) + "\nnot json\n"
    if gz:
        with gzip.open(path, "wt", encoding="utf-8") as f:
            f.write(text)
    else:
        path.write_text(text, encoding="utf-8")


def test_load_reads_plain_and_gzip_and_skips_broken_lines(tmp_path):
    _write(tmp_path / "a.jsonl", RUN_A)
    _write(tmp_path / "b.jsonl.gz", RUN_A, gz=True)
    assert trail.load(tmp_path / "a.jsonl") == RUN_A
    assert trail.load(tmp_path / "b.jsonl.gz") == RUN_A


def test_summary_names_fallbacks_and_part_times():
    text = trail.summary(RUN_A)
    assert "outcome: DONE" in text
    assert "fallbacks: 1" in text
    assert "looked around for the exit" in text
    assert "demo > map 1" in text


def test_compare_shows_the_difference_per_part():
    text = trail.compare(RUN_A, RUN_B)
    assert "-2.0 s" in text and "demo > map 1" in text


def test_main_runs(tmp_path, capsys):
    _write(tmp_path / "a.jsonl", RUN_A)
    assert trail.main(["fallbacks", str(tmp_path / "a.jsonl")]) == 0
    assert "exit-1" in capsys.readouterr().out
