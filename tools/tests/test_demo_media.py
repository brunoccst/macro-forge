"""A demo in docs/media/ is made by a script kept beside it (scene.js draws it, record.js films a page), is small,
and a doc shows it."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
MEDIA = ROOT / "docs" / "media"
MAX_BYTES = {".webp": 2_000_000, ".mp4": 1_500_000, ".jpg": 200_000, ".png": 200_000}


def test_demo_media():
    pages = [ROOT / "README.md", ROOT / "docs" / "index.html", *(ROOT / "docs").rglob("*.md")]
    docs = "".join(p.read_text(encoding="utf-8") for p in pages)
    files = [p for p in MEDIA.iterdir() if p.is_file()]
    assert files
    problems = []
    for path in files:
        demo = path.stem.rstrip("0123456789").rstrip("-")
        if not any((MEDIA / demo / script).exists() for script in ("scene.js", "record.js")):
            problems.append(f"{path.name}: no scene.js or record.js in docs/media/{demo}/ that makes it")
        if path.stat().st_size > MAX_BYTES.get(path.suffix, 0):
            problems.append(f"{path.name}: too big, or not a demo format")
        if f"media/{path.name}" not in docs:
            problems.append(f"{path.name}: no doc shows it")
    assert not problems, "\n".join(problems)
