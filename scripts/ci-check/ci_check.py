#!/usr/bin/env -S uv run --script
# /// script
# requires-python = ">=3.12"
# dependencies = []
# ///
"""Check that the docs and the workflows follow the build's tmux lanes.

The `lanes` in `gradle/tmux-lanes.json` are the one list of supported tmux
releases. This fails when a page states a range the manifest does not, when the
matrix workflow carries a list of its own, and when the workflow structure the
plan relies on has been undone: a dispatch input spliced into a script, a tmate
step that is not pinned or not limited to the actor, an aggregate job that
forgot a job, a release that no longer runs the whole table before it publishes.

Run from the repository root:

    uv run scripts/ci-check/ci_check.py
"""

import argparse
import json
import pathlib
import re
import sys
from typing import NamedTuple

ROOT = pathlib.Path(__file__).resolve().parents[2]
MANIFEST = "gradle/tmux-lanes.json"
MATRIX = ".github/workflows/tmux-matrix.yml"
RELEASE = ".github/workflows/release.yml"
CONTRIBUTING = ".github/CONTRIBUTING.md"
PUBLICATION = "build-logic/conventions/src/main/kotlin/libtmux.publication.gradle.kts"
PUBLISHING = re.compile(
    r'id\("libtmux\.(?:publication|published-library|published-scala-library)"\)'
)
EDGE_PAGES = ("README.md", CONTRIBUTING)

RANGE_CLAIM = re.compile(r"tmux (\d+\.\d+[a-z]?) through (\d+\.\d+[a-z]?)")
TMATE = re.compile(r"uses:\s*mxschmitt/action-tmate@(\S+)")
SPLICED = re.compile(
    r"\$\{\{[^}]*\b("
    r"inputs\.|github\.event\.inputs|needs\.plan\.outputs"
    r"|matrix\.(?:tmux|slug|source|task|adhoc|verify|client|jdk|jdks|timeout|tmate)"
    r"|steps\.[\w-]+\.outputs"
    r")"
)
RUN_KEY = re.compile(r"^(\s*)(?:- )?run:\s*(.*)$")
MATRIX_KEY = re.compile(r"(?m)^\s*-?\s*(?:tmux|client):")
QUOTED_RELEASE = re.compile(r"'\d+\.\d+[a-z]?'")
APT_CALL = re.compile(r"(?:^|[;&|(`]|\$\()\s*(?:sudo\s+(?:-\S+\s+)*)?(apt-get|apt)(?=\s|$)")
STEP_START = re.compile(r"^( *)- [\w-]+:")
JOB_START = re.compile(r"^  ([\w-]+):\s*$")
APT_FIX = "use the libtmux/.github apt-get action"


def _squash(text: str) -> str:
    return re.sub(r"\s+", " ", text)


def _code(text: str) -> str:
    """Return a workflow without its comment lines."""
    lines = [line for line in text.splitlines() if not line.lstrip().startswith("#")]
    return "\n".join(lines)


def _run_bodies(text: str) -> list[tuple[int, str]]:
    """Return each line of every `run:` script with its line number."""
    lines = text.splitlines()
    bodies: list[tuple[int, str]] = []
    index = 0
    while index < len(lines):
        match = RUN_KEY.match(lines[index])
        index += 1
        if not match:
            continue
        indent, value = len(match[1]), match[2]
        if value and not value.startswith(("|", ">")):
            bodies.append((index, value))
            continue
        while index < len(lines):
            line = lines[index]
            if line.strip() and len(line) - len(line.lstrip()) <= indent:
                break
            bodies.append((index + 1, line))
            index += 1
    return bodies


def _jobs(text: str) -> dict[str, str]:
    """Return each top-level job of a workflow, by id, with its text."""
    section = text.split("\njobs:\n", 1)[-1]
    parts = re.split(r"(?m)^  ([A-Za-z0-9_-]+):\s*$", section)
    return dict(zip(parts[1::2], parts[2::2], strict=True))


def _steps(job: str) -> list[str]:
    return re.split(r"(?m)^      - ", job)[1:]


def _where(lines: list[str], number: int) -> str:
    """Name the job and step that hold the 1-based line `number`."""
    start = number - 1
    while start > 0 and not STEP_START.match(lines[start]):
        start -= 1
    stop = start + 1
    while stop < len(lines) and not STEP_START.match(lines[stop]):
        stop += 1
    column = len(lines[start]) - len(lines[start].lstrip()) + 2
    key = re.compile(f"^ {{{column}}}name:\\s*(.+)$")
    block = [lines[start].replace("- ", "  ", 1), *lines[start + 1 : stop]]
    name = next((m[1] for line in block if (m := key.match(line))), "")
    name = name or f"at line {start + 1}"
    if "jobs:" not in lines:
        return f"step {name}"
    job = next(
        (m[1] for line in reversed(lines[:start]) if (m := JOB_START.match(line))),
        "?",
    )
    return f"job {job}, step {name}"


def check_apt(name: str, text: str) -> list[str]:
    """Return each `run` script line that calls apt-get or apt directly.

    The shared action bounds a hung mirror only while every call goes through it.
    """
    lines = text.splitlines()
    problems: list[str] = []
    for number, body in _run_bodies(text):
        call = APT_CALL.search(body)
        if call and not body.lstrip().startswith("#"):
            problems.append(
                f"{name}:{number} ({_where(lines, number)}) runs {call[1]} directly; {APT_FIX}"
            )
    return problems


class ManifestError(Exception):
    """The manifest names no range of supported releases."""


class Ends(NamedTuple):
    """The oldest and the newest supported tmux release."""

    oldest: str
    newest: str


def read_ends(path: pathlib.Path) -> Ends:
    """Return the ends of the `lanes` list in the manifest at `path`.

    The planner checks the whole manifest; the guards need only the range.
    """
    try:
        lanes = json.loads(path.read_text())["lanes"]
    except (json.JSONDecodeError, KeyError, TypeError) as error:
        message = f"{path.name} has no list named lanes: {error}"
        raise ManifestError(message) from error
    if (
        not isinstance(lanes, list)
        or len(lanes) < 2
        or not all(isinstance(lane, str) for lane in lanes)
    ):
        message = f"{path.name} needs a list of at least two release names in lanes"
        raise ManifestError(message)
    return Ends(lanes[0], lanes[-1])


def check_docs(root: pathlib.Path, ends: Ends) -> list[str]:
    """Return where a page disagrees with the manifest's lanes."""
    problems: list[str] = []
    for page in ("README.md", CONTRIBUTING):
        stated = RANGE_CLAIM.findall(_squash((root / page).read_text()))
        if not stated:
            problems.append(f"{page} does not say tmux {ends[0]} through {ends[1]}")
        problems += [
            f"{page} says tmux {first} through {last}, not {ends[0]} through {ends[1]}"
            for first, last in stated
            if (first, last) != ends
        ]
    edges = f"{ends[0]} and {ends[1]}"
    problems += [
        f"{page} does not say a push tests the edges, {edges}"
        for page in EDGE_PAGES
        if edges not in _squash((root / page).read_text())
    ]
    contributing = (root / CONTRIBUTING).read_text()
    if "gh workflow run tmux-matrix.yml" not in contributing:
        problems.append(f"{CONTRIBUTING} has no `gh workflow run tmux-matrix.yml` command")
    releasing = _squash((root / "RELEASING.md").read_text())
    if "runs the whole tmux matrix itself" not in releasing:
        problems.append("RELEASING.md does not say the release runs the whole tmux matrix")
    return problems


def _check_tmate_step(step: str) -> str:
    found = TMATE.search(step)
    if found is None:
        return "an action-tmate step names no action"
    pin = found[1]
    if re.fullmatch(r"[0-9a-f]{40}", pin) is None:
        return f"action-tmate is pinned to {pin}, not a full commit"
    if "limit-access-to-actor: true" not in step:
        return "an action-tmate step does not limit access to the actor"
    if "timeout-minutes:" not in step:
        return "an action-tmate step has no timeout-minutes"
    if "github.event_name == 'workflow_dispatch'" not in step:
        return "an action-tmate step can run outside a workflow_dispatch"
    return ""


YAML11_BOOLEANS = {
    **dict.fromkeys(("y", "yes", "true", "on"), "true"),
    **dict.fromkeys(("n", "no", "false", "off"), "false"),
}


def _bare_boolean(token: str) -> str | None:
    """Return the boolean YAML 1.1 reads `token` as, or None if it is quoted or not one."""
    token = token.strip()
    if token[:1] in "'\"":
        return None
    return YAML11_BOOLEANS.get(token.lower())


def dispatch_booleans(text: str) -> list[tuple[str, str, str]]:
    """Return each input default or option that YAML 1.1 reads as a boolean.

    GitHub reads a workflow's inputs as YAML 1.1, where a bare `off` is false.
    A default that is not one of the options refuses every dispatch that sets
    nothing, and a bare pair reaches the plan as `false`. Python has no YAML 1.1
    parser in its library, so this reads the `on:` block's lines.
    """
    block = re.search(r"(?ms)^on:\n(.*?)(?=^\S)", text)
    found: list[tuple[str, str, str]] = []
    name = "an input"
    in_options = False
    for line in (block[1] if block else "").splitlines():
        stripped = line.split(" #", 1)[0].rstrip()
        if not stripped.strip():
            continue
        indent = len(stripped) - len(stripped.lstrip())
        if indent == 6 and stripped.endswith(":"):
            name = stripped.strip()[:-1]
        item = re.match(r"\s*-\s+(.+)$", stripped)
        if in_options and item:
            options = [item[1]]
        elif (flow := re.match(r"\s*options:\s*\[(.*)]$", stripped)) is not None:
            options = flow[1].split(",")
            in_options = False
        else:
            options = []
            in_options = stripped.strip() == "options:"
        found += [
            (f"option {value.strip()} of {name}", value.strip(), truth)
            for value in options
            if (truth := _bare_boolean(value))
        ]
        default = re.match(r"\s*default:\s*(.+)$", stripped)
        if default and (truth := _bare_boolean(default[1])):
            found.append((f"the default of {name}", default[1].strip(), truth))
    return found


def check_matrix(text: str) -> list[str]:
    """Return what is wrong with tmux-matrix.yml."""
    code = _code(text)
    problems: list[str] = []
    if MATRIX_KEY.search(code) or QUOTED_RELEASE.search(code):
        problems.append("tmux-matrix.yml lists tmux releases itself; the plan reads the manifest")
    problems += [
        f"tmux-matrix.yml:{number} splices an input into a script; use env:"
        for number, body in _run_bodies(text)
        if SPLICED.search(body)
    ]
    call = re.search(r"(?m)^  workflow_call:\n((?:    .*\n)+)", text)
    if call is None:
        problems.append("tmux-matrix.yml cannot be called, so a release cannot run it")
    elif re.findall(r"(?m)^      ([A-Za-z][\w-]*):", call[1]) != ["scope"]:
        problems.append(
            "tmux-matrix.yml takes more than a scope when called; a release runs the table as it is"
        )

    problems += [
        f"tmux-matrix.yml: {where} is a bare {value}, which GitHub reads as the boolean "
        f"{truth}; quote it"
        for where, value, truth in dispatch_booleans(text)
    ]

    jobs = _jobs(text)
    if "matrix: ${{ fromJSON(needs.plan.outputs.lanes) }}" not in jobs.get("lanes", ""):
        problems.append("the lanes job does not take its matrix from the plan")

    aggregate = jobs.get("required", "")
    listed = set(re.findall(r"(?m)^      - ([\w-]+)$", aggregate.split("steps:")[0]))
    wanted = set(jobs) - {"required"}
    problems += [f"required does not need {job}" for job in sorted(wanted - listed)]
    problems += [f"required needs {job}, which is not a job" for job in sorted(listed - wanted)]

    group = re.search(r"(?m)^  group: (.*)$", text.split("concurrency:", 1)[-1])
    if not group or "github.run_id" not in group[1] or "workflow_dispatch" not in group[1]:
        problems.append("the concurrency group does not separate dispatch runs")

    tmate = [step for step in _steps(jobs.get("lanes", "")) if TMATE.search(step)]
    if len(tmate) != 2:
        problems.append("the lanes job needs a before-tests and an on-failure tmate step")
    problems += [_check_tmate_step(step) for step in tmate]
    if len(TMATE.findall(code)) != len(tmate):
        problems.append("action-tmate appears outside the lanes job")
    return [problem for problem in problems if problem]


def check_release(text: str) -> list[str]:
    """Return what is wrong with release.yml."""
    problems = []
    jobs = _jobs(text)
    job = jobs.get("tmux-matrix", "")
    if "uses: ./.github/workflows/tmux-matrix.yml" not in job or "scope: full" not in job:
        problems.append("release.yml does not run tmux-matrix.yml at scope full")
    publish = jobs.get("publish", "")
    needs_match = re.search(r"needs:\s*\[([^\]]+)\]", publish)
    needs_list = (
        [item.strip() for item in needs_match[1].split(",") if item.strip()] if needs_match else []
    )
    if "tmux-matrix" not in needs_list:
        problems.append("the publish job does not wait for the tmux matrix")
    if "needs.check-matrix.outputs.reuse" in job:
        check_matrix = jobs.get("check-matrix", "")
        if "full-matrix-passed" not in check_matrix:
            problems.append("release.yml skips tmux-matrix without full-matrix-passed")
        if "check-matrix" not in needs_list:
            problems.append("the publish job does not wait for check-matrix")
        publish_code = _code(publish)
        if (
            "always()" not in publish_code
            or "!cancelled()" not in publish_code
            or "needs.check-matrix.result == 'success'" not in publish_code
        ):
            problems.append("the publish job does not guard a skipped tmux-matrix with always()")
        if (
            "needs.tmux-matrix.result == 'success'" not in publish_code
            or "needs.check-matrix.outputs.reuse == 'true'" not in publish_code
        ):
            problems.append("the publish job does not require tmux-matrix or verified full reuse")
    if "--workflow tmux-matrix.yml" in text:
        problems.append("release.yml trusts an earlier tmux matrix run instead of running one")
    return problems


def published_modules(root: pathlib.Path) -> list[str]:
    """Return the modules whose jar is published, which is what a changelog ships in.

    The BOM is published too, but it is a platform with no jar to carry a file.
    """
    settings = (root / "settings.gradle.kts").read_text()
    modules = []
    for module in re.findall(r'^include\("([^":]+)"\)', settings, re.MULTILINE):
        build = root / module / "build.gradle.kts"
        if not build.is_file():
            continue
        text = build.read_text()
        if PUBLISHING.search(text) and "java-platform" not in text:
            modules.append(module)
    return sorted(modules)


def check_changelogs(root: pathlib.Path) -> list[str]:
    """Return every published module that lacks a changelog it ships and links.

    A module is released at the same version as the rest, and a reader of one
    should not have to read the others' history. Each keeps a `CHANGELOG.md`
    beside its README, opening with its own name and holding an Unreleased
    section, the README links it, and the publication convention puts it in the
    jar, where `scripts/verify-staged-release` looks for it.
    """
    problems = []
    modules = published_modules(root)
    if not modules:
        return ["settings.gradle.kts names no published module"]
    if not re.search(
        r'^\s*from\(layout\.projectDirectory\.file\("CHANGELOG\.md"\)\)',
        (root / PUBLICATION).read_text(),
        re.MULTILINE,
    ):
        problems.append(f"{PUBLICATION} does not ship CHANGELOG.md in the jar")
    for module in modules:
        path = root / module / "CHANGELOG.md"
        label = f"{module}/CHANGELOG.md"
        if not path.is_file():
            problems.append(f"{label} is missing; every published module keeps a changelog")
            continue
        lines = _outside_fences(path.read_text())
        if f"Notable changes to `{module}`." not in lines:
            problems.append(f'{label} does not open with "Notable changes to `{module}`."')
        if "## Unreleased" not in lines:
            problems.append(f'{label} has no "## Unreleased" section')
        readme = root / module / "README.md"
        if "](CHANGELOG.md)" not in readme.read_text():
            problems.append(f"{module}/README.md does not link its CHANGELOG.md")
    return problems


def _outside_fences(text: str) -> list[str]:
    """Return the lines of `text` that are not inside a fenced code block."""
    kept = []
    fenced = False
    for line in text.splitlines():
        if re.match(r"^ {0,3}(```|~~~)", line):
            fenced = not fenced
        elif not fenced:
            kept.append(line)
    return kept


def check(root: pathlib.Path) -> list[str]:
    """Return every disagreement between the manifest, the docs and the workflows."""
    problems = check_docs(root, read_ends(root / MANIFEST))
    problems += check_changelogs(root)
    problems += check_matrix((root / MATRIX).read_text())
    problems += check_release((root / RELEASE).read_text())
    problems += [
        f"{path.name} runs action-tmate; only tmux-matrix.yml may"
        for path in sorted((root / ".github/workflows").glob("*.yml"))
        if path.name != "tmux-matrix.yml" and TMATE.search(path.read_text())
    ]
    scripts = [
        *(root / ".github/workflows").glob("*.yml"),
        *(root / ".github/actions").glob("*/action.yml"),
    ]
    for path in sorted(scripts):
        problems += check_apt(path.relative_to(root).as_posix(), path.read_text())
    return problems


def main(argv: list[str] | None = None) -> int:
    """Print every disagreement and exit nonzero if there is one."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=pathlib.Path, default=ROOT)
    args = parser.parse_args(argv)
    try:
        problems = check(args.root.resolve())
    except (ManifestError, OSError) as error:
        problems = [f"cannot check: {error}"]
    for problem in problems:
        print(problem, file=sys.stderr)
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
