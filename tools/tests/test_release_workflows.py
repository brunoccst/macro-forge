"""The publish and cleanup scripts of the reusable workflows, run against a pretend `gh`."""
import json
import os
import shutil
import subprocess
from pathlib import Path

import pytest
import yaml

WORKFLOWS = Path(__file__).resolve().parents[2] / ".github" / "workflows"

# A pretend gh over releases.json: {"releases": [{tag, id, draft, body, assets, latest}], "open": [branch]}
FAKE_GH = r'''#!/usr/bin/env python3
import json, os, sys
db_path = os.environ["FAKE_DB"]
db = json.load(open(db_path))
a = sys.argv[1:]
def opt(name):
    return a[a.index(name) + 1] if name in a else None
def save():
    json.dump(db, open(db_path, "w"))
def find(tag):
    return next((r for r in db["releases"] if r["tag"] == tag and not r.get("draft")), None)
if a[:2] == ["pr", "list"]:
    if db.get("pr_list_fails"): sys.exit(1)
    print("\n".join(db["open"]))
elif a[:2] == ["release", "list"]:
    for r in db["releases"]:
        if "--exclude-drafts" in a and r.get("draft"): continue
        if "--exclude-pre-releases" in a and not r["tag"].startswith("v"): continue
        print(r["tag"])
elif a[:2] == ["release", "view"]:
    if a[2].startswith("--"):
        r = next((r for r in db["releases"] if r.get("latest")), None)
    else:
        r = find(a[2])
    if not r: sys.exit(1)
    q = opt("--jq")
    if q == ".tagName": print(r["tag"])
    elif q == ".body": print(r["body"])
    elif q == ".assets[].name": print("\n".join(r["assets"]))
elif a[:2] == ["release", "delete"]:
    db["releases"].remove(find(a[2])); save()
elif a[:2] == ["release", "create"]:
    files = []
    for x in a[3:]:
        if x.startswith("--"): break
        files.append(os.path.basename(x))
    db["releases"].append({"tag": a[2], "assets": files, "body": opt("--notes")}); save()
elif a[:2] == ["release", "upload"]:
    r = find(a[2])
    for x in a[3:]:
        if not x.startswith("--") and os.path.basename(x) not in r["assets"]: r["assets"].append(os.path.basename(x))
    save()
elif a[:2] == ["release", "edit"]:
    find(a[2])["body"] = opt("--notes"); save()
elif a[0] == "api":
    if "DELETE" in a:
        i = int(a[-1].rsplit("/", 1)[1])
        db["releases"] = [r for r in db["releases"] if r.get("id") != i]; save()
    elif "PATCH" not in a:
        for r in db["releases"]:
            if r.get("draft"): print(r["id"], r["tag"])
'''

pytestmark = pytest.mark.skipif(shutil.which("bash") is None, reason="needs bash")


def script(workflow: str, step: str) -> str:
    jobs = yaml.safe_load((WORKFLOWS / workflow).read_text(encoding="utf-8"))["jobs"]
    return next(s["run"] for j in jobs.values() for s in j["steps"] if s.get("name") == step)


def run(tmp_path: Path, text: str, db: dict, **env) -> tuple[dict, int]:
    gh = tmp_path / "bin" / "gh"
    gh.parent.mkdir(exist_ok=True)
    gh.write_text(FAKE_GH)
    gh.chmod(0o755)
    data = tmp_path / "releases.json"
    data.write_text(json.dumps(db))
    env = {**os.environ, "PATH": f"{gh.parent}{os.pathsep}{os.environ['PATH']}", "FAKE_DB": str(data),
           "GH_REPO": "owner/app", **env}
    text = text.replace("${{ github.run_number }}", "7")
    code = subprocess.run(["bash", "-c", text], cwd=tmp_path, env=env).returncode
    return json.loads(data.read_text()), code


def release(tag, **more):
    return {"tag": tag, "assets": [], "body": "", **more}


def tags(db):
    return sorted(r["tag"] for r in db["releases"])


def cleanup(tmp_path, db, **env):
    base = {"EVENT": "schedule", "CLOSED_BRANCH": "", "PREFIXES": "dev- macros-", "KEEP": "main",
            "DRY_RUN": "false", "OLD_RELEASES": "true", "DROP_MAIN_MACROS": "false"}
    return run(tmp_path, script("release-cleanup.yml", "Delete stale pre-releases"), db, **{**base, **env})


def releases_page():
    return {"open": ["open/pr"], "releases": [
        release("v2.1.0", latest=True), release("v2.0.0"),
        release("dev-main", assets=["app.apk", "macros.zip"]), release("macros-main"),
        release("dev-open-pr"), release("dev-gone"), release("macros-gone"),
        release("macros-main", draft=True, id=5)]}


def test_a_sweep_keeps_the_latest_release_main_and_open_pull_requests(tmp_path):
    db, code = cleanup(tmp_path, releases_page())
    assert code == 0
    assert tags(db) == ["dev-main", "dev-open-pr", "macros-main", "v2.1.0"]
    assert not any(r.get("draft") for r in db["releases"])


def test_macros_main_goes_only_when_asked_and_dev_main_has_the_pack(tmp_path):
    db, code = cleanup(tmp_path, releases_page(), DROP_MAIN_MACROS="true")
    assert code == 0 and "macros-main" not in tags(db) and "dev-main" in tags(db)
    page = releases_page()
    page["releases"][2]["assets"] = ["app.apk"]
    db, code = cleanup(tmp_path, page, DROP_MAIN_MACROS="true")
    assert code != 0 and "macros-main" in tags(db)


def test_nothing_goes_when_the_pull_requests_cannot_be_listed(tmp_path):
    db, code = cleanup(tmp_path, {**releases_page(), "pr_list_fails": True})
    assert code != 0 and len(db["releases"]) == 8


def publish_app(tmp_path, db, sha):
    (tmp_path / "apk").mkdir(exist_ok=True)
    (tmp_path / "apk" / "app-debug.apk").write_text("apk")
    return run(tmp_path, script("app-build.yml", "Publish the dev build"), db, BRANCH="main", APK="app.apk",
               VERSION_CODE="5", SHELL_ID="ab", GITHUB_SHA=sha)


def publish_pack(tmp_path, db, sha):
    return run(tmp_path, script("macro-pack.yml", "Publish the pack"), db, BRANCH="main", APP="App", GITHUB_SHA=sha)


def test_app_and_pack_share_a_pre_release_and_keep_each_others_lines(tmp_path):
    db, code = publish_pack(tmp_path, {"open": [], "releases": []}, "a" * 40)
    assert code == 0 and tags(db) == ["dev-main"]  # no macros-main is created
    db, code = publish_app(tmp_path, db, "b" * 40)
    assert code == 0
    db, code = publish_pack(tmp_path, db, "c" * 40)
    assert code == 0
    (dev,) = db["releases"]
    assert sorted(dev["assets"]) == ["app.apk", "logic.zip", "macros.zip"]
    lines = dev["body"].splitlines()
    assert f"commit: {'b' * 40}" in lines and f"macros: {'c' * 40}" in lines
    assert sum(line.startswith("macros: ") for line in lines) == 1


def test_an_older_apps_macros_main_is_still_updated(tmp_path):
    db, code = publish_pack(tmp_path, {"open": [], "releases": [release("macros-main")]}, "d" * 40)
    assert code == 0 and tags(db) == ["dev-main", "macros-main"]
    old = next(r for r in db["releases"] if r["tag"] == "macros-main")
    assert f"commit: {'d' * 40}" in old["body"]
