"""The clickable page (docs/try): its button pictures are the app's own, and every file it asks for is there."""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
TRY = ROOT / "docs" / "try"


def test_buttons_are_the_apps():
    pictures = list((TRY / "art").glob("overlay_*.svg"))
    assert pictures
    for picture in pictures:
        xml = (ROOT / "android/core/src/main/res/drawable-nodpi" / f"{picture.stem}.xml").read_text()
        app = re.findall(r'pathData="([^"]*)"', xml)
        assert re.findall(r' d="([^"]*)"', picture.read_text()) == app, f"{picture.name} is not the app's button"


def test_scripts_and_pictures_are_there():
    for name in re.findall(r'(?:src|href)="([\w./]+\.(?:js|css|svg))"', (TRY / "index.html").read_text()):
        assert (TRY / name).exists(), name
