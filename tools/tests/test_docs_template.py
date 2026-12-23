"""Every feature doc follows docs/templates/feature.md: one H1, then the fixed H2 sections."""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SECTIONS = ["How to use", "Reference", "How it works", "Limits"]
DOCS = sorted((ROOT / "docs").glob("*.md")) + [ROOT / "relay" / "README.md"]


def headings(path, level):
    out, fence = [], False
    for line in path.read_text(encoding="utf-8").splitlines():
        if line.startswith("```"):
            fence = not fence
        elif not fence:
            m = re.match(r"(#+) (.*)", line)
            if m and len(m.group(1)) == level:
                out.append(m.group(2).strip())
    return out


def test_template_has_the_sections():
    h2 = headings(ROOT / "docs" / "templates" / "feature.md", 2)
    assert h2 == SECTIONS + ["History"]


def test_docs_follow_template():
    assert len(DOCS) >= 5
    for doc in DOCS:
        name = doc.relative_to(ROOT)
        assert len(headings(doc, 1)) == 1, f"{name}: needs exactly one H1"
        h2 = headings(doc, 2)
        assert h2 in (SECTIONS, SECTIONS + ["History"]), f"{name}: H2 sections are {h2}"
