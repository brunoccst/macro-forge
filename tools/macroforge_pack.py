"""The macro pack: what a game app downloads instead of having macros built in.

The game app's CI runs this on every push that touches macros or templates and publishes the
zip in the pre-release ``dev-<branch>`` (a release carries one too); the app installs the pack
of the branch or version it follows (MacroLibrary.kt).

Layout of the zip (the same paths the app reads):

    game.yaml                         the game profile, as it is
    macros/<group>/<name>.yaml        the repo's macros/ folder but macros/shared/; a macro with shared:
                                      written out in full
    templates/common/...              game.yaml pack.common (default templates/common)
    templates/<folder>/...            <pack.folders>/<folder> (default folders/): its pictures, library
                                      and data files; a folder with a templates/ subfolder gives what is in
                                      it and the data files (.yaml) next to it

pack.common and pack.folders may lie under macros/: what is in them is never read as a macro.

``check`` finds what would break a macro on the phone: a YAML file that doesn't parse (any file of
the pack: macros, template libraries, data files, game.yaml), a malformed template library entry, a duplicate name, a missing
template folder, a ``run:``, routine step or ``uses:`` naming a macro that isn't there, a macro
filed under the wrong group folder or a group game.yaml doesn't list, a game.yaml missing a key,
an option name with a dot (reserved for the options a macro takes over from the macros it runs),
a macro with no steps for the app's "How it works" (``how:``, or a step of game.yaml
``plugin_steps:``, which the game plugin describes itself).

    python tools/macroforge_pack.py --root <game repo> -o macros.zip [--commit SHA --branch NAME]
    python tools/macroforge_pack.py --root <repo> --check-yaml     (every YAML file of the repo parses)
    python tools/macroforge_pack.py --root <game repo> --expand <dir>   (write every macro in full)

A macro may be written short: ``shared:`` names a file of macros/shared/ with what a family of macros
shares. The phone only ever gets the full form (``expand``), and never macros/shared/ itself.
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
# what a template folder without a templates/ subfolder gives the pack
FOLDER_SUFFIXES = DATA_SUFFIXES | {".png", ".jpg"}


def _dirs(root: Path) -> tuple[Path, Path]:
    """The common templates folder and the folder of template folders (game.yaml pack:)."""
    pack = game(root).get("pack") or {}
    return root / pack.get("common", "templates/common"), root / pack.get("folders", "folders")


def macro_files(root: Path) -> list[Path]:
    """Every macro file of macros/; the files of macros/shared/ and of the template folders are not macros."""
    other = {root / SHARED, *_dirs(root)}
    return [f for f in sorted((root / "macros").rglob("*.yaml")) if not other & set(f.parents)]


def pack_files(root: Path) -> dict[str, Path]:
    """Every file of the pack: its path inside the zip -> the file in the repo."""
    common, folders = _dirs(root)
    files: dict[str, Path] = {}
    if (root / GAME).is_file():
        files[GAME] = root / GAME
    for f in macro_files(root):
        files[f"macros/{f.relative_to(root / 'macros').as_posix()}"] = f
    if common.is_dir():
        for f in sorted(common.rglob("*")):
            if f.is_file():
                files[f"templates/common/{f.relative_to(common).as_posix()}"] = f
    for scen in sorted(p for p in folders.iterdir() if p.is_dir() and p != common) if folders.is_dir() else []:
        tpl = scen / "templates"
        if not tpl.is_dir():
            for f in sorted(scen.rglob("*")):
                if f.is_file() and f.suffix in FOLDER_SUFFIXES:
                    files[f"templates/{scen.name}/{f.relative_to(scen).as_posix()}"] = f
            continue
        for f in sorted(tpl.rglob("*")):
            if f.is_file():
                files[f"templates/{scen.name}/{f.relative_to(tpl).as_posix()}"] = f
        for f in sorted(scen.iterdir()):
            if f.is_file() and f.suffix in DATA_SUFFIXES:
                files[f"templates/{scen.name}/{f.name}"] = f
    return files


class _Loader(getattr(yaml, "CSafeLoader", yaml.SafeLoader)):  # libyaml when there is one: many times faster
    """
    YAML as the phone reads it (1.2): only true/false are switches, and no sexagesimal numbers or
    dates. A short macro is written out again, so it must be read the way the app would read it.
    """


_Loader.yaml_implicit_resolvers = {
    first: [(tag, rx) for tag, rx in resolvers if tag.rsplit(":", 1)[1] not in ("bool", "int", "float", "timestamp")]
    for first, resolvers in yaml.SafeLoader.yaml_implicit_resolvers.items()
}
_Loader.add_implicit_resolver("tag:yaml.org,2002:bool", re.compile(r"^(?:true|True|TRUE|false|False|FALSE)$"), list("tTfF"))
_Loader.add_implicit_resolver("tag:yaml.org,2002:int", re.compile(r"^[-+]?(?:0|[1-9][0-9]*)$"), list("-+0123456789"))
_Loader.add_implicit_resolver(
    "tag:yaml.org,2002:float",
    re.compile(r"^(?:[-+]?(?:\.[0-9]+|[0-9]+(?:\.[0-9]*)?)(?:[eE][-+]?[0-9]+)?|[-+]?\.(?:inf|Inf|INF)|\.(?:nan|NaN|NAN))$"),
    list("-+0123456789."))
# PyYAML reads 1e5 as text unless the constructor is told it is a float
_Loader.add_constructor("tag:yaml.org,2002:float", lambda loader, node: float(node.value.lower().replace(".inf", "inf").replace(".nan", "nan")))


class _Dumper(yaml.SafeDumper):
    """Writes a full macro: every text quoted (no reader can take it for anything else), no anchors."""

    def ignore_aliases(self, data):
        return True


_Dumper.add_representer(str, lambda dumper, s: dumper.represent_scalar("tag:yaml.org,2002:str", s, style='"'))

# what a family of short macros shares: never a macro of its own, never packed
SHARED = "macros/shared"


def _load(f: Path, rel: str) -> dict:
    """A shared file of short macros: a map, or a ValueError naming the file."""
    if not f.is_file():
        raise ValueError(f"{rel}: no such file")
    try:
        data = yaml.load(f.read_text(encoding="utf-8"), Loader=_Loader)
    except (yaml.YAMLError, UnicodeDecodeError) as e:
        raise ValueError(f"{rel}: not valid YAML: {' '.join(str(e).split())}") from None
    if not isinstance(data, dict):
        raise ValueError(f"{rel}: must be a map")
    return data


def _named(value, name: str):
    """[value] with $name in every text replaced by the macro's name."""
    if isinstance(value, str):
        return value.replace("$name", name)
    if isinstance(value, list):
        return [_named(v, name) for v in value]
    if isinstance(value, dict):
        return {k: _named(v, name) for k, v in value.items()}
    return value


def _options(base: dict, spec: dict) -> dict:
    """
    The options of a macro built on the shared file [base], in its order: its own (an `optional: true`
    one only when the macro lists it in options:), minus without:, with the macro's params: merged
    in field by field (a field set to null is dropped). The macro's own options come last.
    """
    shared = base.get("params") or {}
    own = spec.get("params") or {}
    wanted = [str(o) for o in spec.get("options") or []]
    without = [str(o) for o in spec.get("without") or []]
    for o in wanted:
        if not (shared.get(o) or {}).get("optional"):
            raise ValueError(f"options: {o!r} is not an optional option of the shared file")
    for o in without:
        if o not in shared or (shared[o] or {}).get("optional"):
            raise ValueError(f"without: {o!r} is not an option every macro of the shared file gets")
    out: dict = {}
    for k, p in shared.items():
        p = dict(p or {})
        if p.pop("optional", False) and k not in wanted:
            if k in own:
                raise ValueError(f"params: {k!r} is optional in the shared file: list it in options:")
            continue
        if k not in without:
            out[k] = p
    for k, p in own.items():
        merged = {**out[k], **p} if k in out and isinstance(p, dict) else p
        out[k] = {f: v for f, v in merged.items() if v is not None} if isinstance(merged, dict) else merged
    return out


def expand(root: Path, f: Path) -> dict | None:
    """
    The full form of the macro file [f]; None when it is written in full already (no shared:).
    Raises ValueError naming the file at fault.
    """
    text = f.read_text(encoding="utf-8")
    spec = yaml.load(text, Loader=_Loader)
    if not isinstance(spec, dict):
        return None
    rel = f.relative_to(root).as_posix()
    try:
        if "shared" not in spec:
            if {"options", "without"} & set(spec):
                raise ValueError("options: and without: need a shared:")
            return None
        at = f"{SHARED}/{spec['shared']}.yaml"
        base = _named(_load(root / at, at), str(spec.get("name")))
        own = {k: v for k, v in spec.items() if k not in ("shared", "options", "without", "params")}
        out = {**{k: v for k, v in base.items() if k != "params"}, **own}
        params = _options(base, spec)
        if params:
            out["params"] = params
    except ValueError as e:
        raise ValueError(f"{rel}: {e}") from None
    return out


def _text(spec: dict) -> str:
    """A full macro as the pack holds it (`picture_folders:` under its old name, see _for_the_phone)."""
    spec = {("templates" if k == "picture_folders" else k): v for k, v in spec.items()}
    return yaml.dump(spec, Dumper=_Dumper, sort_keys=False, allow_unicode=True, width=10_000, default_flow_style=None)


def macros(root: Path) -> dict[str, tuple[Path, dict]]:
    """Every macro by name: its file and the macro in full (a short one expanded)."""
    out: dict[str, tuple[Path, dict]] = {}
    for f in macro_files(root):
        spec = expand(root, f)
        if spec is None:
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
    short = []
    for f in macro_files(root):
        try:
            expand(root, f)
        except ValueError as e:
            short.append(str(e))
    if short:
        return short + lib_problems  # the other checks need every macro in full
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


def _packed(root: Path, f: Path) -> str:
    """The macro file [f] as the pack carries it."""
    full = expand(root, f)
    return _for_the_phone(f.read_text(encoding="utf-8")) if full is None else _text(full)


def build(out: Path, root: Path, commit: str = "", branch: str = "") -> int:
    """Write the pack to [out]; the number of files in it."""
    problems = check(root)
    if problems:
        raise SystemExit("macro pack problems:\n  " + "\n  ".join(problems))
    files = pack_files(root)
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        for arc, f in files.items():
            if arc.startswith("macros/"):
                z.writestr(arc, _packed(root, f))
            else:
                z.write(f, arc)
        z.writestr("pack.json", json.dumps({"commit": commit, "branch": branch, "macros": sorted(macros(root))}, indent=1))
    return len(files)


def write_full(out: Path, root: Path) -> int:
    """Every macro as the pack carries it under [out], laid out like macros/; the number written."""
    files = macro_files(root)
    for f in files:
        to = out / f.relative_to(root / "macros")
        to.parent.mkdir(parents=True, exist_ok=True)
        to.write_text(_packed(root, f), encoding="utf-8")
    return len(files)


def main(argv: list[str] | None = None) -> None:
    ap = argparse.ArgumentParser(description="Build the macro pack a game app downloads.")
    ap.add_argument("--root", type=Path, default=Path("."), help="the game app's repository (game.yaml, macros/)")
    ap.add_argument("-o", "--out", type=Path, default=Path("macros.zip"))
    ap.add_argument("--commit", default="")
    ap.add_argument("--branch", default="")
    ap.add_argument("--check", action="store_true", help="only check the macros, write nothing")
    ap.add_argument("--check-yaml", action="store_true", help="only check that every YAML file under --root parses")
    ap.add_argument("--expand", type=Path, metavar="DIR", help="only write every macro in full into DIR")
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
    if a.expand:
        print(f"{a.expand}: {write_full(a.expand.resolve(), root)} macros")
        return
    n = build(a.out, root, a.commit, a.branch)
    print(f"{a.out}: {n} files, {len(macros(root))} macros")


if __name__ == "__main__":
    main()
