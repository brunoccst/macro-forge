"""The macro pack tool, on the starter game."""
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools"))
import macroforge_pack as mp  # noqa: E402

STARTER = ROOT / "starter"


def test_starter_pack_is_clean():
    assert mp.check(STARTER) == []


def test_pack_holds_profile_macros_and_templates(tmp_path):
    out = tmp_path / "macros.zip"
    mp.build(out, STARTER, "abc", "main")
    names = zipfile.ZipFile(out).namelist()
    assert "game.yaml" in names and "macros/basic/roll-until-six.yaml" in names
    assert "templates/common/library.yaml" in names and "pack.json" in names


def _game(tmp_path, **extra):
    import yaml
    profile = yaml.safe_load((STARTER / "game.yaml").read_text(encoding="utf-8"))
    profile.update(extra)
    (tmp_path / "game.yaml").write_text(yaml.safe_dump(profile), encoding="utf-8")


def test_template_folders_under_macros(tmp_path):
    """pack.common and pack.folders under macros/: flat template folders, never read as macros."""
    _game(tmp_path, pack={"common": "macros/pictures/common", "folders": "macros/pictures"})
    for rel, text in {
        "macros/basic/a.yaml": "name: a\ngroup: basic\nhow: [x]\npicture_folders: [menu]\nunknown: [{wait: 1}]\n",
        "macros/pictures/common/library.yaml": "templates: {}\n",
        "macros/pictures/menu/library.yaml": "templates: {}\n",
        "macros/pictures/menu/spots.yaml": "a: 1\n",
        "macros/pictures/menu/ok.png": "png",
        "macros/pictures/menu/notes.md": "not packed",
    }.items():
        f = tmp_path / rel
        f.parent.mkdir(parents=True, exist_ok=True)
        f.write_text(text, encoding="utf-8")
    assert mp.check(tmp_path) == []
    assert sorted(mp.pack_files(tmp_path)) == [
        "game.yaml", "macros/basic/a.yaml", "templates/common/library.yaml",
        "templates/menu/library.yaml", "templates/menu/ok.png", "templates/menu/spots.yaml"]


def test_unknown_group_and_missing_how(tmp_path):
    _game(tmp_path)
    (tmp_path / "macros" / "raid").mkdir(parents=True)
    (tmp_path / "macros" / "raid" / "x.yaml").write_text("name: x\ngroup: raid\nunknown: [{wait: 1}]\n")
    problems = mp.check(tmp_path)
    assert any("not one of game.yaml's groups" in p for p in problems)
    assert any("no how:" in p for p in problems)


def test_plugin_steps_describe_themselves(tmp_path):
    _game(tmp_path, plugin_steps=[])
    (tmp_path / "macros" / "basic").mkdir(parents=True)
    (tmp_path / "macros" / "basic" / "c.yaml").write_text("name: c\ngroup: basic\nunknown: [{roll_die: true}]\n")
    assert any("no how:" in p for p in mp.check(tmp_path))
    _game(tmp_path, plugin_steps=["roll_die"])
    assert mp.check(tmp_path) == []


def test_runs_unknown_macro(tmp_path):
    _game(tmp_path)
    (tmp_path / "macros" / "basic").mkdir(parents=True)
    (tmp_path / "macros" / "basic" / "a.yaml").write_text("name: a\ngroup: basic\nhow: [x]\nunknown: [{run: nope}]\n")
    assert any("runs unknown macro 'nope'" in p for p in mp.check(tmp_path))



def test_routine_runs_the_macro_picked_in_an_option(tmp_path):
    _game(tmp_path)
    d = tmp_path / "macros" / "basic"
    d.mkdir(parents=True)
    (d / "a.yaml").write_text("name: a\ngroup: basic\nhow: [x]\nunknown: [{wait: 1}]\n")
    (d / "b.yaml").write_text(
        "name: b\ngroup: basic\nparams:\n  pick: {default: none, choices: [none, a]}\n"
        "steps: [a, {macro: '{pick}', params: {fast: true}}]\nalways: [a]\n")
    assert mp.check(tmp_path) == []
    (d / "b.yaml").write_text(
        "name: b\ngroup: basic\nparams:\n  pick: {default: a, choices: [a, nope, b]}\n  free: {default: a}\n"
        "steps: [{macro: '{pick}'}, {macro: '{free}'}, {macro: '{missing}'}, {macro: a, params: [1]}]\n")
    problems = mp.check(tmp_path)
    assert any("choice 'nope' is not a macro" in p for p in problems)
    assert any("choice 'b' runs itself" in p for p in problems)
    assert any("picked in 'free'" in p for p in problems)
    assert any("picked in 'missing'" in p for p in problems)
    assert any("params must be a map" in p for p in problems)


def test_options_follow_known_globals(tmp_path):
    _game(tmp_path, globals={"team": {"default": "current", "choices": ["current", 1, 2]},
                             "bad": {"default": 9, "choices": [1, 2]}})
    (tmp_path / "macros" / "daily").mkdir(parents=True)
    (tmp_path / "macros" / "daily" / "x.yaml").write_text(
        "name: x\ngroup: daily\nhow: [Go]\nparams:\n  team: {global: team}\n  speed: {global: speed}\nunknown: [{wait: 1}]\n")
    problems = mp.check(tmp_path)
    assert any("unknown global 'speed'" in p for p in problems)
    assert not any("'team'" in p for p in problems)
    assert any("global 'bad': default" in p for p in problems)


def test_routine_required_and_always_name_its_steps(tmp_path):
    _game(tmp_path)
    (tmp_path / "macros" / "basic").mkdir(parents=True)
    for n in ("a", "b"):
        (tmp_path / "macros" / "basic" / f"{n}.yaml").write_text(f"name: {n}\ngroup: basic\nhow: [x]\n")
    (tmp_path / "macros" / "basic" / "r.yaml").write_text(
        "name: r\ngroup: basic\nsteps: [a, b]\nrequired: [a]\nalways: [c]\n")
    problems = mp.check(tmp_path)
    assert any("always: 'c' is not one of its steps" in p for p in problems)
    assert not any("required:" in p for p in problems)


def test_max_visits_names_its_screens(tmp_path):
    _game(tmp_path)
    (tmp_path / "macros" / "basic").mkdir(parents=True)
    (tmp_path / "macros" / "basic" / "m.yaml").write_text(
        "name: m\ngroup: basic\nhow: [x]\nscreens: [title, field]\nmax_visits: {title: 3, home: 2, field: 0}\n")
    problems = mp.check(tmp_path)
    assert any("max_visits: 'home' is not one of its screens" in p for p in problems)
    assert any("max_visits: field: 0" in p for p in problems)
    assert not any("max_visits: 'title'" in p or "max_visits: title" in p for p in problems)


# a quoting mistake like the one that once broke every connector call on the phone
BROKEN = "a: '\"Confirming Updates\" under the title screen's progress bar'\n"


def test_a_broken_yaml_file_anywhere_in_the_pack_is_a_problem(tmp_path):
    _game(tmp_path)
    (tmp_path / "macros" / "basic").mkdir(parents=True)
    (tmp_path / "macros" / "basic" / "a.yaml").write_text("name: a\ngroup: basic\nhow: [x]\nunknown: [{wait: 1}]\n")
    lib = tmp_path / "templates" / "common"
    lib.mkdir(parents=True)
    (lib / "library.yaml").write_text("templates:\n  x:\n    notes: " + BROKEN.split(": ", 1)[1])
    problems = mp.check(tmp_path)
    assert len(problems) == 1 and problems[0].startswith("templates/common/library.yaml: not valid YAML")
    try:
        mp.build(tmp_path / "macros.zip", tmp_path)
        raise AssertionError("a pack with a broken file must not be built")
    except SystemExit as e:
        assert "library.yaml" in str(e)


def test_a_broken_macro_or_game_profile_is_reported_not_crashed(tmp_path):
    _game(tmp_path)
    (tmp_path / "macros" / "basic").mkdir(parents=True)
    (tmp_path / "macros" / "basic" / "bad.yaml").write_text("name: bad\n" + BROKEN)
    assert any(p.startswith("macros/basic/bad.yaml: not valid YAML") for p in mp.check(tmp_path))
    (tmp_path / "game.yaml").write_text(BROKEN)
    assert mp.check(tmp_path)[0].startswith("game.yaml: not valid YAML")


def test_template_library_entries_are_checked(tmp_path):
    _game(tmp_path)
    lib = tmp_path / "templates" / "common"
    lib.mkdir(parents=True)
    (lib / "library.yaml").write_text("templates:\n  ok: {region: [0, 0, 1, 1], ref: [2400, 1080]}\n  bad: {region: [0, 0]}\n")
    problems = mp.check(tmp_path)
    assert "templates/common/library.yaml: template bad: region must be [x, y, w, h]" in problems
    assert not any("template ok" in p for p in problems)


def test_check_yaml_walks_the_whole_repo(tmp_path):
    (tmp_path / "docs").mkdir()
    (tmp_path / "docs" / "x.yml").write_text(BROKEN)
    (tmp_path / "ok.yaml").write_text("a: 1\n")
    (tmp_path / "node_modules").mkdir()
    (tmp_path / "node_modules" / "skip.yaml").write_text(BROKEN)
    assert [p.split(":")[0] for p in mp.check_yaml(tmp_path)] == ["docs/x.yml"]
    assert mp.check_yaml(ROOT) == []


def test_search_options_need_choices(tmp_path):
    _game(tmp_path)
    (tmp_path / "macros" / "daily").mkdir(parents=True)
    (tmp_path / "macros" / "daily" / "x.yaml").write_text(
        "name: x\ngroup: daily\nhow: [Go]\nparams:\n  a: {default: p, type: search, choices: [p, q]}\n"
        "  b: {default: p, type: search}\nunknown: [{wait: 1}]\n")
    problems = mp.check(tmp_path)
    assert any("'b' is type: search but has no choices" in p for p in problems)
    assert not any("'a'" in p for p in problems)


def test_an_option_section_must_be_a_title(tmp_path):
    _game(tmp_path)
    (tmp_path / "macros" / "basic").mkdir(parents=True)
    (tmp_path / "macros" / "basic" / "a.yaml").write_text(
        "name: a\ngroup: basic\nhow: [x]\nparams:\n  ok: {default: 1, section: Test runs}\n"
        "  bad: {default: 1, section: ''}\nunknown: [{wait: 1}]\n")
    assert mp.check(tmp_path) == ["basic/a.yaml: option 'bad' section: must be a section's title"]


def test_the_pack_carries_picture_folders_under_the_name_every_app_reads(tmp_path):
    (tmp_path / "game.yaml").write_text((STARTER / "game.yaml").read_text())
    d = tmp_path / "macros" / "basic"
    d.mkdir(parents=True)
    (d / "a.yaml").write_text("# keeps its comments\nname: a\ngroup: basic\nhow: [x]\ndescription: a\npicture_folders: [common]\nunknown: [{wait: 1}]\n")
    lib = tmp_path / "templates" / "common"
    lib.mkdir(parents=True)
    (lib / "library.yaml").write_text("templates: {}\n")
    mp.build(tmp_path / "out.zip", tmp_path)
    with zipfile.ZipFile(tmp_path / "out.zip") as z:
        text = z.read("macros/basic/a.yaml").decode()
    assert text.startswith("# keeps its comments") and "\ntemplates: [common]\n" in text and "picture_folders" not in text


def _short(tmp_path):
    """A shared file with one shared and one optional option, and a short macro with data of its own."""
    _game(tmp_path)
    for d in ("macros/basic", "macros/shared"):
        (tmp_path / d).mkdir(parents=True)
    (tmp_path / "macros" / "shared" / "walk.yaml").write_text(
        "group: basic\nhow: [x]\n"
        "params:\n  runs: {default: 1, help: shared}\n  color: {optional: true, default: red}\n  last: {default: 2, help: h}\n"
        "handlers:\n  field: [{go: $name}]\n")
    f = tmp_path / "macros" / "basic" / "a.yaml"
    f.write_text("name: a\nshared: walk\n# kept\nplace: {words: [on, 'no'], at: [0.5, 1]}\n")
    return f


def test_a_short_macro_is_packed_in_full(tmp_path):
    f = _short(tmp_path)
    assert mp.check(tmp_path) == [] and list(mp.macros(tmp_path)) == ["a"]
    full = mp.expand(tmp_path, f)
    assert full["handlers"] == {"field": [{"go": "a"}]} and list(full["params"]) == ["runs", "last"]
    # read as the phone reads YAML: on is a word, not a switch
    assert full["place"] == {"words": ["on", "no"], "at": [0.5, 1]} and "shared" not in full
    mp.build(tmp_path / "m.zip", tmp_path)
    with zipfile.ZipFile(tmp_path / "m.zip") as z:
        assert not [n for n in z.namelist() if n.startswith("macros/shared/")]
        packed = z.read("macros/basic/a.yaml").decode()
    import yaml
    assert yaml.safe_load(packed) == full and "&" not in packed
    mp.write_full(tmp_path / "full", tmp_path)
    assert (tmp_path / "full" / "basic" / "a.yaml").read_text(encoding="utf-8") == packed
    assert not (tmp_path / "full" / "shared").exists()


def test_a_short_macro_picks_and_changes_options(tmp_path):
    f = _short(tmp_path)
    f.write_text(
        "name: a\nshared: walk\noptions: [color]\nwithout: [runs]\ngroup: basic\n"
        "params:\n  last: {default: 3, help: null}\n  extra: {default: x}\n")
    assert mp.expand(tmp_path, f)["params"] == {"color": {"default": "red"}, "last": {"default": 3}, "extra": {"default": "x"}}
    assert list(mp.expand(tmp_path, f)["params"]) == ["color", "last", "extra"]


def test_a_wrong_short_macro_names_the_file(tmp_path):
    f = _short(tmp_path)
    for text, problem in (
        ("name: a\nshared: nope\n", "macros/shared/nope.yaml: no such file"),
        ("name: a\nshared: walk\noptions: [runs]\n", "'runs' is not an optional option"),
        ("name: a\nshared: walk\nwithout: [color]\n", "'color' is not an option every macro"),
        ("name: a\nshared: walk\nparams: {color: {default: blue}}\n", "list it in options:"),
        ("name: a\noptions: [color]\n", "need a shared:"),
    ):
        f.write_text(text)
        problems = mp.check(tmp_path)
        assert len(problems) == 1 and "macros/basic/a.yaml: " in problems[0] and problem in problems[0], problems
    f.write_text("name: a\nshared: walk\n")
    (tmp_path / "macros" / "shared" / "walk.yaml").write_text("params: [\n")
    assert any("macros/shared/walk.yaml: not valid YAML" in p for p in mp.check(tmp_path))
