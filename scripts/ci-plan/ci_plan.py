#!/usr/bin/env -S uv run --script
# /// script
# requires-python = ">=3.12"
# dependencies = []
# ///
r"""Plan the tmux lanes of the tmux matrix from the build's own table and the event.

`gradle/tmux-lanes.json` is the only list of tmux releases this project tests,
and both this planner and the Gradle plugin `libtmux.tmux-matrix` read it:
`lanes` is the supported range, `previewLanes` runs ahead of it,
`rejectionLanes` are the releases below the floor, and `clientLane` is the
release that reaches their daemons. A push or pull request runs the first and
last of `lanes`; the weekly schedule and a dispatch with `scope: full` run all of
it; a dispatch with `scope: custom` runs the refs it names. Nothing here touches
the network, so the same plan can be reproduced locally:

    uv run scripts/ci-plan/ci_plan.py matrix --event push
    uv run scripts/ci-plan/ci_plan.py matrix --event workflow_dispatch \
        --scope custom --tmux-ref 3.6b,master --tmate on-failure
"""

import argparse
import json
import pathlib
import re
import subprocess
import sys
from collections.abc import Mapping, Sequence
from typing import NamedTuple

# Importing a shared module must not leave a __pycache__ in the checkout.
sys.dont_write_bytecode = True
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1] / "lib"))

import bounded

ROOT = pathlib.Path(__file__).resolve().parents[2]
MANIFEST = ROOT / "gradle/tmux-lanes.json"

REF_PATTERN = re.compile(r"[A-Za-z0-9._/-]{1,64}")
SHA_PATTERN = re.compile(r"[0-9a-f]{40}")
VERSION_PATTERN = re.compile(r"(\d+)\.(\d+)([a-z]?)")
JDK_PATTERN = re.compile(r"\d{2}")

SCOPES = ("edges", "full", "custom")
TMATE_MODES = ("off", "before-tests", "on-failure")

# The JDK the tests run on when a dispatch names none: the one the library compiles against.
DEFAULT_JDK = "25"
# A second JDK doubles the full table. A dispatch that asks for more legs than this is a
# typo or a loop.
MAX_LEGS = 32


class PlanError(Exception):
    """The inputs describe a run CI will not make."""


class Manifest(NamedTuple):
    """The tmux releases the build tests, oldest supported release first."""

    lanes: tuple[str, ...]
    preview: tuple[str, ...]
    rejection: tuple[str, ...]
    client: str

    @property
    def oldest(self) -> str:
        """Return the oldest supported release, the floor."""
        return self.lanes[0]

    @property
    def newest(self) -> str:
        """Return the newest supported release."""
        return self.lanes[-1]


class Leg(NamedTuple):
    """One tmux to test: what to call it, what to resolve and how to run it."""

    name: str
    kind: str


class Plan(NamedTuple):
    """What one run builds."""

    scope: str
    lanes: tuple[dict[str, object], ...]

    @property
    def jobs(self) -> int:
        """Return how many jobs the matrix expands to."""
        return len(self.lanes)

    def outputs(self) -> dict[str, str]:
        """Return the step outputs, each on one line."""
        return {
            "scope": self.scope,
            "lanes": json.dumps({"include": list(self.lanes)}, separators=(",", ":")),
            "jobs": str(self.jobs),
            "should_run": "true",
        }


def version_key(version: str) -> tuple[int, int, str]:
    """Order a tmux release the way the library does: 3.7 < 3.7a < 3.7b."""
    match = VERSION_PATTERN.fullmatch(version)
    if match is None:
        message = f"{version!r} is not a tmux release such as 3.6 or 3.6b"
        raise PlanError(message)
    return int(match[1]), int(match[2]), match[3]


def parse_manifest(text: str) -> Manifest:
    """Read the lane lists out of the manifest and check them."""
    try:
        document = json.loads(text)
    except json.JSONDecodeError as error:
        message = f"the manifest is not JSON: {error}"
        raise PlanError(message) from error
    if not isinstance(document, dict):
        message = "the manifest is not an object"
        raise PlanError(message)
    lists: dict[str, tuple[str, ...]] = {}
    for name in ("lanes", "previewLanes", "rejectionLanes"):
        value = document.get(name)
        if (
            not isinstance(value, list)
            or not value
            or not all(isinstance(item, str) for item in value)
        ):
            message = f"the manifest has no non-empty list of strings named {name!r}"
            raise PlanError(message)
        lists[name] = tuple(value)
    client = document.get("clientLane")
    if not isinstance(client, str) or not client:
        message = "the manifest has no string named 'clientLane'"
        raise PlanError(message)
    lanes, preview, rejection = (
        lists["lanes"],
        lists["previewLanes"],
        lists["rejectionLanes"],
    )
    keys = [version_key(version) for version in lanes]
    if keys != sorted(set(keys)):
        message = "lanes must be unique and oldest first"
        raise PlanError(message)
    for version in rejection:
        if version_key(version) >= keys[0]:
            message = f"rejection lane {version} is not below the floor {lanes[0]}"
            raise PlanError(message)
    if client not in lanes:
        message = f"the client {client!r} must be one of the lanes"
        raise PlanError(message)
    for ref in preview:
        if REF_PATTERN.fullmatch(ref) is None or ref in (*lanes, *rejection):
            message = f"preview lane {ref!r} is malformed or already a lane"
            raise PlanError(message)
    return Manifest(lanes, preview, rejection, client)


def load_manifest(path: pathlib.Path = MANIFEST) -> Manifest:
    """Read and check the manifest at `path`."""
    return parse_manifest(path.read_text())


def scope_for(event: str, ref_type: str, requested: str) -> str:
    """Return the scope an event runs at.

    An explicit request wins. Otherwise a tag and the weekly `schedule` run the
    whole table, because a release must prove all of it, and everything else
    runs the edges.
    """
    if requested:
        if requested not in SCOPES:
            message = f"scope must be one of {', '.join(SCOPES)}, not {requested!r}"
            raise PlanError(message)
        return requested
    if event == "schedule" or (event == "push" and ref_type == "tag"):
        return "full"
    return "edges"


def _split(text: str) -> list[str]:
    items: list[str] = []
    for raw in text.split(","):
        item = raw.strip()
        if item and item not in items:
            items.append(item)
    return items


def _refs(text: str) -> list[str]:
    refs = _split(text)
    for ref in refs:
        if REF_PATTERN.fullmatch(ref) is None or ref.startswith("-"):
            message = f"tmux-ref {ref!r} must match [A-Za-z0-9._/-]{{1,64}}"
            raise PlanError(message)
    return refs


def _jdks(text: str) -> list[str]:
    versions = _split(text)
    for version in versions:
        if JDK_PATTERN.fullmatch(version) is None:
            message = f"jdk {version!r} must be a two-digit feature release such as 25"
            raise PlanError(message)
    return versions or [DEFAULT_JDK]


def classify(manifest: Manifest, name: str) -> Leg:
    """Say which kind of lane a name is: one the build lists, or one it does not."""
    if name in manifest.lanes:
        return Leg(name, "lane")
    if name in manifest.rejection:
        return Leg(name, "rejection")
    if name in manifest.preview:
        return Leg(name, "preview")
    return Leg(name, "adhoc")


def chosen_legs(manifest: Manifest, scope: str, refs: list[str]) -> list[Leg]:
    """Return the tmux lanes a scope runs."""
    if scope == "full":
        return [
            *(Leg(name, "lane") for name in manifest.lanes),
            *(Leg(name, "rejection") for name in manifest.rejection),
            *(Leg(name, "preview") for name in manifest.preview),
        ]
    if scope == "custom" and refs:
        return [classify(manifest, name) for name in refs]
    return [Leg(manifest.oldest, "lane"), Leg(manifest.newest, "lane")]


def _slug(name: str) -> str:
    if SHA_PATTERN.fullmatch(name):
        return name[:12]
    return re.sub(r"[^A-Za-z0-9._-]", "-", name)


def _leg(leg: Leg, jdk: str, scope: str, manifest: Manifest) -> dict[str, object]:
    release = VERSION_PATTERN.fullmatch(leg.name) is not None
    adhoc = leg.kind == "adhoc"
    slug = _slug(leg.name)
    if release:
        verify = "release"
    elif leg.kind == "preview":
        verify = "development"
    else:
        verify = "none"
    return {
        "tmux": leg.name,
        "slug": slug,
        "source": "release" if release else "git",
        "task": "test-tmux-adhoc" if adhoc else f"test-tmux-{leg.name}",
        "adhoc": slug if adhoc else "",
        "verify": verify,
        "experimental": leg.kind == "preview" and scope == "full",
        "rejection": leg.kind == "rejection",
        "client": manifest.client if leg.kind == "rejection" else "",
        "jdk": jdk,
        # setup-java installs every version on its own line; Gradle itself runs on the default.
        "jdks": jdk if jdk == DEFAULT_JDK else f"{jdk}\n{DEFAULT_JDK}",
        "timeout": 15 if release else 25,
        "tmate": "off",
    }


def assign_tmate(legs: list[dict[str, object]], tmate: str, event: str) -> None:
    """Give the one lane a tmate session, or refuse the run."""
    if tmate in ("", "off"):
        return
    if tmate not in TMATE_MODES:
        message = f"tmate must be one of {', '.join(TMATE_MODES)}, not {tmate!r}"
        raise PlanError(message)
    if event != "workflow_dispatch":
        message = "tmate only runs from a workflow_dispatch"
        raise PlanError(message)
    if len(legs) != 1:
        message = (
            f"tmate needs exactly one lane and this plan has {len(legs)}: "
            "use scope custom with one tmux-ref and at most one jdk"
        )
        raise PlanError(message)
    legs[0]["tmate"] = tmate
    # A person debugging needs longer than a suite takes.
    legs[0]["timeout"] = 60


def make_plan(
    manifest: Manifest,
    *,
    event: str,
    ref_type: str = "",
    scope: str = "",
    tmux_ref: str = "",
    jdk: str = "",
    tmate: str = "",
) -> Plan:
    """Return the plan for one event and its dispatch inputs."""
    effective = scope_for(event, ref_type, scope)
    refs = _refs(tmux_ref)
    jdks = _jdks(jdk)
    if refs and effective != "custom":
        message = "tmux-ref only applies with scope custom"
        raise PlanError(message)
    if effective == "custom" and not refs and not jdk.strip():
        message = "scope custom needs a tmux-ref or a jdk"
        raise PlanError(message)

    legs = [
        _leg(leg, version, effective, manifest)
        for leg in chosen_legs(manifest, effective, refs)
        for version in jdks
    ]
    if len(legs) > MAX_LEGS:
        message = f"{len(legs)} lanes is over the limit of {MAX_LEGS}"
        raise PlanError(message)
    assign_tmate(legs, tmate, event)
    if not legs:
        message = "the plan has no lane"
        raise PlanError(message)
    return Plan(effective, tuple(legs))


def expected_result(job: str) -> str:
    """Return the result a job must report for the aggregate to pass."""
    return "success" if job else "failure"


def verify_needs(
    needs: Mapping[str, Mapping[str, object]],
    *,
    should_run: bool = True,
) -> list[str]:
    """Return what is wrong with the results the aggregate job saw.

    Every job must have succeeded. The preview lanes are allowed to fail
    without failing `lanes`, so they cannot fail this either. When path
    filtering skipped `lanes` on an unchanged pull request, `lanes` may report
    `skipped` instead of `success`, while `plan` must still have succeeded.
    """
    problems = []
    for name, info in sorted(needs.items()):
        expected = expected_result(name)
        result = info.get("result")
        if not should_run and name == "lanes" and result == "skipped":
            continue
        if result != expected:
            problems.append(f"{name} reported {result}, expected {expected}")
    return problems


CHANGE_KEYS = (
    "scripts",
    "jvm",
    "clojure",
    "tmux_matrix",
    "docs",
    "release_rehearsal",
)
_PYTHON_TEST_RESOURCE = re.compile(r"^[^/]+/src/test/resources/.*\.py$")
_JVM_EXACT = frozenset(
    {
        "build.gradle.kts",
        "settings.gradle.kts",
        "gradle.properties",
        "capabilities.json",
        "deps.edn",
        ".github/workflows/ci.yml",
    }
)
_CLOJURE_EXACT = frozenset(
    {
        "build.gradle.kts",
        "settings.gradle.kts",
        "gradle.properties",
        "deps.edn",
        ".github/workflows/clojure-compatibility.yml",
    }
)
_MATRIX_EXACT = frozenset(
    {
        "build.gradle.kts",
        "settings.gradle.kts",
        "gradle.properties",
        ".github/workflows/tmux-matrix.yml",
    }
)
_DOCS_EXACT = frozenset(
    {
        "README.md",
        "MIGRATION.md",
        "CHANGELOG.md",
        "capabilities.json",
        ".github/workflows/docs.yml",
    }
)


def classify_changes(paths: Sequence[str]) -> dict[str, bool]:
    """Classify changed repository paths into workflow surface flags."""
    flags = dict.fromkeys(CHANGE_KEYS, False)
    for raw in paths:
        path = raw.strip().removeprefix("./")
        if not path:
            continue
        if (
            path.startswith(("scripts/", ".github/actions/workspace-python/"))
            or _PYTHON_TEST_RESOURCE.match(path) is not None
        ):
            flags["scripts"] = True
        if (
            path.startswith(
                (
                    "libtmux/",
                    "libtmux-",
                    "build-logic/",
                    "gradle/",
                    "integration-tests/",
                    "examples/",
                    "benchmarks/",
                    "tools/",
                    "module-tests/",
                    "docs/src/",
                    ".github/actions/",
                )
            )
            or path in _JVM_EXACT
        ):
            flags["jvm"] = True
        if (
            path.startswith(
                (
                    "libtmux/",
                    "libtmux-clojure",
                    "integration-tests/",
                    "build-logic/",
                    "gradle/",
                )
            )
            or path in _CLOJURE_EXACT
        ):
            flags["clojure"] = True
        if (
            path.startswith(
                (
                    "libtmux/",
                    "libtmux-",
                    "build-logic/",
                    "gradle/",
                    "integration-tests/",
                    ".github/actions/workspace-python/",
                )
            )
            or path in _MATRIX_EXACT
        ):
            flags["tmux_matrix"] = True
        if path.startswith(("docs/", "libtmux/", "libtmux-", "examples/")) or path in _DOCS_EXACT:
            flags["docs"] = True
        if (
            flags["jvm"]
            or path.startswith(("scripts/release-checks/", "scripts/verify-staged-release/"))
            or path == ".github/workflows/release.yml"
        ):
            flags["release_rehearsal"] = True
    return flags


def detect_changes(
    *,
    event: str,
    base_sha: str = "",
    head_sha: str = "",
    repo_root: pathlib.Path = ROOT,
) -> dict[str, bool]:
    """Return workflow surface flags for an event, failing open on non-PR or git errors."""
    if event != "pull_request" or not base_sha or not head_sha:
        return dict.fromkeys(CHANGE_KEYS, True)
    try:
        diff = bounded.run(
            ["git", "-C", str(repo_root), "diff", "--name-only", f"{base_sha}...{head_sha}"],
            capture_output=True,
            text=True,
            check=True,
            timeout=30,
        )
    except (OSError, subprocess.SubprocessError) as exc:
        print(f"detect_changes: git diff failed ({exc}); failing open", file=sys.stderr)
        return dict.fromkeys(CHANGE_KEYS, True)
    return classify_changes(diff.stdout.splitlines())


def _summary(plan: Plan) -> str:
    legs = ", ".join(f"{leg['tmux']} (jdk {leg['jdk']})" for leg in plan.lanes)
    return "\n".join([f"scope: {plan.scope}", f"lanes: {legs}", f"jobs: {plan.jobs}"])


def _run_matrix(args: argparse.Namespace) -> int:
    if args.should_run.lower() == "false":
        outputs = {
            "scope": "skipped",
            "lanes": '{"include":[]}',
            "jobs": "0",
            "should_run": "false",
        }
        print("scope: skipped\nlanes: (skipped by path filter)\njobs: 0")
        if args.github_output:
            with pathlib.Path(args.github_output).open("a") as output:
                output.writelines(f"{k}={v}\n" for k, v in outputs.items())
        return 0
    plan = make_plan(
        load_manifest(args.manifest),
        event=args.event,
        ref_type=args.ref_type,
        scope=args.scope,
        tmux_ref=args.tmux_ref,
        jdk=args.jdk,
        tmate=args.tmate,
    )
    print(_summary(plan))
    if args.github_output:
        with pathlib.Path(args.github_output).open("a") as output:
            output.writelines(f"{k}={v}\n" for k, v in plan.outputs().items())
    return 0


def _run_verify(args: argparse.Namespace) -> int:
    should_run = args.should_run.lower() != "false"
    problems = verify_needs(json.loads(args.needs), should_run=should_run)
    for problem in problems:
        print(problem, file=sys.stderr)
    return 1 if problems else 0


def _run_changes(args: argparse.Namespace) -> int:
    flags = detect_changes(
        event=args.event,
        base_sha=args.base_sha,
        head_sha=args.head_sha,
        repo_root=args.repo_root,
    )
    for key, enabled in flags.items():
        print(f"{key}={str(enabled).lower()}")
    if args.github_output:
        with pathlib.Path(args.github_output).open("a") as output:
            output.writelines(f"{key}={str(enabled).lower()}\n" for key, enabled in flags.items())
    return 0


def main(argv: list[str] | None = None) -> int:
    """Plan the matrix, classify changes, or check the results of the jobs it ran."""
    parser = argparse.ArgumentParser(description=__doc__)
    subparsers = parser.add_subparsers(dest="command", required=True)

    matrix = subparsers.add_parser("matrix", help="print the plan for an event")
    matrix.add_argument("--event", required=True)
    matrix.add_argument("--ref-type", default="")
    matrix.add_argument("--scope", default="")
    matrix.add_argument("--tmux-ref", default="")
    matrix.add_argument("--jdk", default="")
    matrix.add_argument("--tmate", default="")
    matrix.add_argument("--should-run", default="true")
    matrix.add_argument("--github-output", default="")
    matrix.add_argument("--manifest", type=pathlib.Path, default=MANIFEST)
    matrix.set_defaults(handler=_run_matrix)

    verify = subparsers.add_parser("verify", help="check the aggregate job's needs")
    verify.add_argument("--needs", required=True, help="the JSON of `needs`")
    verify.add_argument("--should-run", default="true")
    verify.set_defaults(handler=_run_verify)

    changes = subparsers.add_parser("changes", help="classify changed paths for workflows")
    changes.add_argument("--event", required=True)
    changes.add_argument("--base-sha", default="")
    changes.add_argument("--head-sha", default="")
    changes.add_argument("--repo-root", type=pathlib.Path, default=ROOT)
    changes.add_argument("--github-output", default="")
    changes.set_defaults(handler=_run_changes)

    args = parser.parse_args(argv)
    try:
        return args.handler(args)
    except PlanError as error:
        print(f"::error::{error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
