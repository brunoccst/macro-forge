"""The macro pack: what a game app downloads instead of having macros built in.

The game app's CI runs this on every push that touches macros or templates and publishes the
zip as the pre-release ``macros-<branch>``; the app installs the newest pack of the branch it
follows (MacroLibrary.kt).

Layout of the zip (the same paths the app reads):

    game.yaml                         the game profile, as it is
    macros/<group>/<name>.yaml        the repo's macros/ folder as it is
    templates/common/...              game.yaml pack.common (default templates/common)
    templates/<folder>/...            <pack.folders>/<folder>/templates (default folders/) and the
                                      data files (.yaml) next to that templates folder

``check`` finds what would break a macro on the phone: a YAML file that doesn't parse (any file of
the pack: macros, template libraries, data files, game.yaml), a malformed template library entry, a duplicate name, a missing
template folder, a ``run:``, routine step or ``uses:`` naming a macro that isn't there, a macro
filed under the wrong group folder or a group game.yaml doesn't list, a game.yaml missing a key,
an option name with a dot (reserved for the options a macro takes over from the macros it runs),
a macro with no steps for the app's "How it works" (``how:``, or a step of game.yaml
``plugin_steps:``, which the game plugin describes itself).

    python tools/macroforge_pack.py --root <game repo> -o macros.zip [--commit SHA --branch NAME]
    python tools/macroforge_pack.py --root <repo> --check-yaml     (every YAML file of the repo parses)
"""
from __future__ import annotations

import argparse
import json
import re
import zipfile
from pathlib import Path

import yaml

# the game profile at the repo's top, packed as it is
GAME = "game.yaml"
GAME_KEYS = ("name", "app_name", "tagline", "about", "package", "activity", "application_id", "repo", "safety", "groups", "claude", "reports")

# data files a template folder keeps next to its templates/ (not code)
DATA_SUFFIXES = {".yaml", ".yml"}


def _dirs(root: Path) -> tuple[Path, Path]:
    """The common templates folder and the folder of template folders (game.yaml pack:)."""
    pack = game(root).get("pack") or {}
    return root / pack.get("common", "templates/common"), root / pack.get("folders", "folders")


def pack_files(root: Path) -> dict[str, Path]:
    """Every file of the pack: its path inside the zip -> the file in the repo."""
    common, folders = _dirs(root)
    files: dict[str, Path] = {}
    if (root / GAME).is_file():
        files[GAME] = root / GAME
    for f in sorted((root / "macros").rglob("*.yaml")):
        files[f"macros/{f.relative_to(root / 'macros').as_posix()}"] = f
    if common.is_dir():
        for f in sorted(common.rglob("*")):
            if f.is_file():
                files[f"templates/common/{f.relative_to(common).as_posix()}"] = f
    for scen in sorted(p for p in folders.iterdir() if p.is_dir()) if folders.is_dir() else []:
        tpl = scen / "templates"
        if tpl.is_dir():
            for f in sorted(tpl.rglob("*")):
                if f.is_file():
                    files[f"templates/{scen.name}/{f.relative_to(tpl).as_posix()}"] = f
        for f in sorted(scen.iterdir()):
            if f.is_file() and f.suffix in DATA_SUFFIXES:
                files[f"templates/{scen.name}/{f.name}"] = f
    return files


def macros(root: Path) -> dict[str, tuple[Path, dict]]:
    """Every macro by name: its file and its parsed YAML."""
    out: dict[str, tuple[Path, dict]] = {}
    for f in sorted((root / "macros").rglob("*.yaml")):
        spec = yaml.safe_load(f.read_text(encoding="utf-8"))
        if not isinstance(spec, dict) or "name" not in spec:
            raise ValueError(f"{f}: not a macro (no name)")
        if spec["name"] in out:
            raise ValueError(f"{f}: macro name {spec['name']!r} used twice")
        out[spec["name"]] = (f, spec)
    return out


def _runs(actions) -> list[str]:
    """Macro names a list of actions runs with `run:` (also inside if / repeat)."""
    names: list[str] = []
    for a in actions or []:
        if not isinstance(a, dict):
            continue
        if "run" in a:
            r = a["run"]
            names.append(str(r.get("macro") if isinstance(r, dict) else r))
        names += _runs(a.get("then")) + _runs(a.get("else"))
        if isinstance(a.get("repeat"), dict):
            names += _runs(a["repeat"].get("do"))
    return names


def _step_name(step) -> str:
    """A routine step's macro: the step itself, or its macro: ({macro, params})."""
    return str(step.get("macro")) if isinstance(step, dict) else str(step)


def _picked_option(target: str) -> str | None:
    """The option a routine step {macro: "{option}"} takes the macro's name from (None: a plain name)."""
    m = re.fullmatch(r"\{\s*([A-Za-z_][A-Za-z0-9_]*)\s*\}", target.strip())
    return m.group(1) if m else None


# a choice of a macro-picking option that runs nothing (the routine leaves the step out; Routine.kt)
NO_MACRO = "none"


def _check_picked(rel, name: str, option: str, params: dict, all_macros: dict) -> list[str]:
    """A routine step whose macro is picked in an option: that option lists macros to pick from (or none)."""
    p = params.get(option)
    choices = p.get("choices") if isinstance(p, dict) else None
    if not choices:
        return [f"{rel}: runs the macro picked in {option!r}, which is not an option with choices:"]
    out = []
    for c in choices:
        c = str(c)
        if c == NO_MACRO:
            continue
        if c not in all_macros:
            out.append(f"{rel}: option {option!r}: choice {c!r} is not a macro (runs unknown macro)")
        elif c == name:
            out.append(f"{rel}: option {option!r}: choice {c!r} runs itself")
    return out


def _sets(actions) -> list[tuple[str, object]]:
    """(variable, expression) of every `set:` in a list of actions (also inside if / repeat)."""
    out: list[tuple[str, object]] = []
    for a in actions or []:
        if not isinstance(a, dict):
            continue
        if isinstance(a.get("set"), dict):
            out += list(a["set"].items())
        out += _sets(a.get("then")) + _sets(a.get("else"))
        if isinstance(a.get("repeat"), dict):
            out += _sets(a["repeat"].get("do"))
    return out


def _logic_steps(actions, explained: set[str]) -> set[str]:
    """The plugin steps (game.yaml plugin_steps:) a list of actions uses (also inside if / repeat)."""
    out: set[str] = set()
    for a in actions or []:
        if not isinstance(a, dict):
            continue
        out |= explained & set(a)
        out |= _logic_steps(a.get("then"), explained) | _logic_steps(a.get("else"), explained)
        if isinstance(a.get("repeat"), dict):
            out |= _logic_steps(a["repeat"].get("do"), explained)
    return out


def _check_how(rel, spec: dict, all_macros: dict, explained: set[str] = frozenset()) -> list[str]:
    """
    Every macro tells the app's "How it works" its steps: a routine's steps, a `how:` list, or a
    step the game plugin describes itself (game.yaml plugin_steps:). In `how:`, a run: names a macro
    of the library and {name} an option of the macro.
    """
    if spec.get("steps"):
        return []
    how = spec.get("how")
    if how is None:
        used = _logic_steps(spec.get("setup"), explained) | _logic_steps(spec.get("unknown"), explained)
        for acts in (spec.get("handlers") or {}).values():
            used |= _logic_steps(acts, explained)
        return [] if used else [f"{rel}: no how: list (the steps the app shows under How it works)"]
    problems: list[str] = []
    params = set(spec.get("params") or {})

    def walk(items):
        for e in items if isinstance(items, list) else [items]:
            if isinstance(e, str):
                for name in re.findall(r"\{([a-z0-9_]+)\}", e):
                    if name not in params:
                        problems.append(f"{rel}: how: {{{name}}} is not an option")
            elif isinstance(e, dict):
                if "run" in e:
                    target = e["run"]["macro"] if isinstance(e["run"], dict) else str(e["run"])
                    if _picked_option(target) is None and target not in all_macros:
                        problems.append(f"{rel}: how: runs unknown macro {target!r}")
                for k in ("then", "else", "sub"):
                    if k in e:
                        walk(e[k])
                if "text" in e:
                    walk(e["text"])
    walk(how)
    return problems


def game(root: Path) -> dict:
    """The game profile (game.yaml), parsed; empty when there is none."""
    f = root / GAME
    return (yaml.safe_load(f.read_text(encoding="utf-8")) or {}) if f.is_file() else {}


def _check_game(profile: dict) -> list[str]:
    """game.yaml has every key, safety words and groups."""
    if not profile:
        return [f"{GAME}: missing (the game profile)"]
    problems = [f"{GAME}: no {k}" for k in GAME_KEYS if not profile.get(k)]
    safety = profile.get("safety") or {}
    for k in ("purchase_words", "premium_words"):
        if not isinstance(safety.get(k), list) or not safety.get(k):
            problems.append(f"{GAME}: safety.{k} must be a list of words")
    for g in profile.get("groups") or []:
        if not isinstance(g, dict) or not g.get("id") or not g.get("title"):
            problems.append(f"{GAME}: group {g!r} needs an id and a title")
    globals_ = profile.get("globals") or {}
    if not isinstance(globals_, dict):
        problems.append(f"{GAME}: globals must be a map of options")
    else:
        for k, p in globals_.items():
            if "." in str(k):
                problems.append(f"{GAME}: global {k!r}: no dots in a global's name")
            if isinstance(p, dict) and p.get("choices") and "default" in p and str(p["default"]) not in map(str, p["choices"]):
                problems.append(f"{GAME}: global {k!r}: default {p['default']!r} is not one of its choices")
    return problems


# folders a repo-wide YAML check leaves out (not the app's files)
SKIP_DIRS = {".git", "node_modules", ".venv", "venv", "build", ".gradle"}


def _yaml_error(f: Path) -> str | None:
    """Why [f] doesn't parse as YAML (None: it does)."""
    try:
        yaml.safe_load(f.read_text(encoding="utf-8"))
        return None
    except (yaml.YAMLError, UnicodeDecodeError) as e:
        return " ".join(str(e).split())


def check_yaml(root: Path, files: list[Path] | None = None) -> list[str]:
    """
    Every YAML file under [root] (or just [files]) parses. The phone loads each file of the pack on
    its own and skips a broken one, but a broken file still loses its macro or templates there:
    CI must never let one merge or ship.
    """
    if files is None:
        files = sorted(
            f for f in root.rglob("*") if f.suffix in (".yaml", ".yml") and f.is_file()
            and not SKIP_DIRS & set(f.relative_to(root).parts[:-1])
        )
    problems = []
    for f in files:
        err = _yaml_error(f)
        if err:
            problems.append(f"{f.relative_to(root).as_posix()}: not valid YAML: {err}")
    return problems


def _region_ok(v) -> bool:
    return isinstance(v, list) and len(v) == 4 and all(isinstance(x, (int, float)) and not isinstance(x, bool) for x in v)


def _check_template_library(rel: str, data) -> list[str]:
    """A template folder's library.yaml as the app reads it (Vision.kt Library)."""
    if data is None:
        return []
    if not isinstance(data, dict):
        return [f"{rel}: not a template library (a map with templates: and screens:)"]
    problems = []
    tpls = data.get("templates") or {}
    if not isinstance(tpls, dict):
        return [f"{rel}: templates: must be a map"]
    for name, spec in tpls.items():
        if spec is None:
            continue
        if not isinstance(spec, dict):
            problems.append(f"{rel}: template {name}: must be a map")
            continue
        if "region" in spec and not _region_ok(spec["region"]):
            problems.append(f"{rel}: template {name}: region must be [x, y, w, h]")
        ref = spec.get("ref")
        if ref is not None and not (isinstance(ref, list) and len(ref) == 2 and all(isinstance(x, int) for x in ref)):
            problems.append(f"{rel}: template {name}: ref must be [width, height]")
        for k in ("bright", "dim"):
            if k in spec and not (isinstance(spec[k], list) and all(_region_ok(r) for r in spec[k])):
                problems.append(f"{rel}: template {name}: {k} must be a list of [x, y, w, h]")
        if "threshold" in spec and not isinstance(spec["threshold"], (int, float)):
            problems.append(f"{rel}: template {name}: threshold must be a number")
    screens = data.get("screens") or {}
    if not isinstance(screens, dict):
        return problems + [f"{rel}: screens: must be a map"]
    for name, spec in screens.items():
        if spec is not None and not isinstance(spec, dict):
            problems.append(f"{rel}: screen {name}: must be a map with require:/reject:")
    return problems


def check(root: Path) -> list[str]:
    """Problems that would break a macro on the phone (empty = fine)."""
    if (root / GAME).is_file() and _yaml_error(root / GAME):
        return check_yaml(root, [root / GAME])  # the pack's layout comes from game.yaml
    files = pack_files(root)
    broken = check_yaml(root, [f for f in files.values() if f.suffix in (".yaml", ".yml")])
    if broken:
        return broken  # the other checks need the files parsed
    lib_problems = []
    for arc, f in files.items():
        if arc.startswith("templates/") and f.name == "library.yaml":
            lib_problems += _check_template_library(arc, yaml.safe_load(f.read_text(encoding="utf-8")))
    profile = game(root)
    problems: list[str] = _check_game(profile) + lib_problems
    groups = {g.get("id") for g in profile.get("groups") or [] if isinstance(g, dict)}
    explained = {str(s) for s in profile.get("plugin_steps") or []}
    globals_ = profile.get("globals") if isinstance(profile.get("globals"), dict) else {}
    all_macros = macros(root)
    folders = {p.split("/")[1] for p in pack_files(root) if p.startswith("templates/")}
    for name, (f, spec) in all_macros.items():
        rel = f.relative_to(root / "macros")
        group = spec.get("group", "other")
        if len(rel.parts) != 2 or rel.parts[0] != group:
            problems.append(f"{rel}: group {group!r} belongs in macros/{group}/")
        if groups and group not in groups:
            problems.append(f"{rel}: group {group!r} is not one of game.yaml's groups")
        if "picture_folders" in spec and "templates" in spec:
            problems.append(f"{rel}: templates: is the old name of picture_folders:, keep only picture_folders:")
        for t in spec.get("picture_folders", spec.get("templates")) or []:
            if t not in folders:
                problems.append(f"{rel}: picture folder {t!r} not in the pack")
        used = _runs(spec.get("setup")) + _runs(spec.get("unknown"))
        for acts in (spec.get("handlers") or {}).values():
            used += _runs(acts)
        # a routine step: a macro's name, or {macro, params} (macro "{option}": the one picked there)
        step_names = [_step_name(s) for s in spec.get("steps") or []]
        used += step_names
        for s in spec.get("steps") or []:
            if isinstance(s, dict) and not isinstance(s.get("params", {}), dict):
                problems.append(f"{rel}: step {_step_name(s)!r}: params must be a map")
        # a routine's required: / always: name some of its own steps (see the app's Routine.kt)
        for key in ("required", "always"):
            for s in spec.get(key) or []:
                if str(s) not in step_names:
                    problems.append(f"{rel}: {key}: {s!r} is not one of its steps")
        # max_visits: (loop guard) names its own screens with a whole number of visits
        mv = spec.get("max_visits") or {}
        if not isinstance(mv, dict):
            problems.append(f"{rel}: max_visits must be a map of screen: number")
        else:
            for s, n in mv.items():
                if str(s) not in {str(x) for x in spec.get("screens") or []}:
                    problems.append(f"{rel}: max_visits: {s!r} is not one of its screens")
                if not isinstance(n, int) or isinstance(n, bool) or n < 1:
                    problems.append(f"{rel}: max_visits: {s}: {n!r} is not a whole number of at least 1")
        used += [str(s) for s in spec.get("uses") or []]
        # a set: value is an expression: an empty one crashes the macro on the phone ('' is the empty text)
        for acts in [spec.get("setup"), spec.get("unknown"), *(spec.get("handlers") or {}).values()]:
            for k, v in _sets(acts):
                if v is None or (isinstance(v, str) and not v.strip()):
                    problems.append(f"{rel}: set {k}: an empty expression (write '' for empty text)")
        # "<macro>.<option>" keys are the options a macro takes over from the macros it runs
        # (the app's InnerParams): a macro's own option names never have a dot
        for k in spec.get("params") or {}:
            if "." in str(k):
                problems.append(f"{rel}: option {k!r}: a dot is for the options taken over from inner macros")
        # show_if / beside must name another option; beside goes on a switch (type: bool)
        params = spec.get("params") or {}
        for k, p in params.items():
            if not isinstance(p, dict):
                continue
            for ref in ("show_if", "beside"):
                if ref in p and p[ref] not in params:
                    problems.append(f"{rel}: option {k!r} {ref} unknown option {p[ref]!r}")
            if "beside" in p and p.get("type") != "bool" and not isinstance(p.get("default"), bool):
                problems.append(f"{rel}: option {k!r} has beside but is not a switch")
            # section: the folded section of the options page it belongs to
            if "section" in p and not (isinstance(p["section"], str) and p["section"].strip()):
                problems.append(f"{rel}: option {k!r} section: must be a section's title")
            # type: search is a filterable list of its choices
            if p.get("type") == "search" and not p.get("choices"):
                problems.append(f"{rel}: option {k!r} is type: search but has no choices:")
            # global: names one of game.yaml's globals (the option follows it while set to "global")
            if "global" in p and str(p["global"]) not in globals_:
                problems.append(f"{rel}: option {k!r} follows unknown global {p['global']!r} (game.yaml globals:)")
        for u in used:
            picked = _picked_option(u)
            if picked is not None:
                problems += _check_picked(rel, name, picked, params, all_macros)
                continue
            if u not in all_macros:
                problems.append(f"{rel}: runs unknown macro {u!r}")
            elif u == name:
                problems.append(f"{rel}: runs itself")
        problems += _check_how(rel, spec, all_macros, explained)
    return problems


def _for_the_phone(macro: str) -> str:
    """A macro's text as the pack carries it: `picture_folders:` under its old name, which every installed app reads."""
    return re.sub(r"(?m)^picture_folders:", "templates:", macro)


def build(out: Path, root: Path, commit: str = "", branch: str = "") -> int:
    """Write the pack to [out]; the number of files in it."""
    problems = check(root)
    if problems:
        raise SystemExit("macro pack problems:\n  " + "\n  ".join(problems))
    files = pack_files(root)
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        for arc, f in files.items():
            if arc.startswith("macros/"):
                z.writestr(arc, _for_the_phone(f.read_text(encoding="utf-8")))
            else:
                z.write(f, arc)
        z.writestr("pack.json", json.dumps({"commit": commit, "branch": branch, "macros": sorted(macros(root))}, indent=1))
    return len(files)


def main(argv: list[str] | None = None) -> None:
    ap = argparse.ArgumentParser(description="Build the macro pack a game app downloads.")
    ap.add_argument("--root", type=Path, default=Path("."), help="the game app's repository (game.yaml, macros/)")
    ap.add_argument("-o", "--out", type=Path, default=Path("macros.zip"))
    ap.add_argument("--commit", default="")
    ap.add_argument("--branch", default="")
    ap.add_argument("--check", action="store_true", help="only check the macros, write nothing")
    ap.add_argument("--check-yaml", action="store_true", help="only check that every YAML file under --root parses")
    a = ap.parse_args(argv)
    root = a.root.resolve()
    if a.check_yaml:
        problems = check_yaml(root)
        print("\n".join(problems) or "ok: every YAML file parses")
        raise SystemExit(1 if problems else 0)
    if a.check:
        problems = check(root)
        print("\n".join(problems) or "ok")
        raise SystemExit(1 if problems else 0)
    n = build(a.out, root, a.commit, a.branch)
    print(f"{a.out}: {n} files, {len(macros(root))} macros")


if __name__ == "__main__":
    main()
