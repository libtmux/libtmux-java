"""Tests for the CI drift guards.

The first test runs the guards on this repository. Every other test breaks one
thing in a copy of it and expects the guard for that thing to say so, because a
guard that cannot fail is not guarding anything.
"""

import pathlib
import shutil
import tempfile
import unittest

import ci_check as check

ROOT = pathlib.Path(__file__).resolve().parents[3]
COPIED = (
    "README.md",
    "RELEASING.md",
    check.CONTRIBUTING,
    check.MANIFEST,
    check.MATRIX,
    check.RELEASE,
    ".github/workflows/ci.yml",
    ".github/workflows/docs.yml",
)
SHA = "35b54afac29c97fb54faba5b513f8fbd1882f113"


class CheckTest(unittest.TestCase):
    """Break a copy of the repository and watch the guard notice."""

    def setUp(self) -> None:
        """Copy the files the guards read."""
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = pathlib.Path(self.temporary.name)
        modules = check.published_modules(ROOT)
        changelog_files = [
            "settings.gradle.kts",
            check.PUBLICATION,
            "libtmux-bom/build.gradle.kts",
            *(
                f"{module}/{name}"
                for module in modules
                for name in ("build.gradle.kts", "README.md", "CHANGELOG.md")
            ),
        ]
        for name in (*COPIED, *changelog_files):
            target = self.root / name
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(ROOT / name, target)

    def edit(self, name: str, old: str, new: str, count: int = 1) -> None:
        """Replace `old` with `new` in a copied file, which must contain it."""
        path = self.root / name
        text = path.read_text()
        assert text.count(old) == count, f"{old!r} in {name}"
        path.write_text(text.replace(old, new))

    def append(self, name: str, text: str) -> None:
        """Add `text` to the end of a copied file."""
        path = self.root / name
        path.write_text(path.read_text() + text)

    def problems(self) -> list[str]:
        """Return what the guards say about the copy."""
        return check.check(self.root)

    def assertFlags(self, fragment: str) -> None:
        """Assert some problem mentions `fragment`."""
        problems = self.problems()
        assert any(fragment in problem for problem in problems), (
            f"no problem mentions {fragment!r}: {problems}"
        )

    def test_the_repository_agrees_with_its_manifest(self) -> None:
        """The pages and workflows in this checkout pass every guard."""
        assert check.check(ROOT) == []
        assert self.problems() == []

    def test_a_new_lane_in_the_manifest_reaches_every_page(self) -> None:
        """Adding a release to `lanes` without editing the docs names each page."""
        self.edit(check.MANIFEST, '"3.8"],', '"3.8", "3.9"],')
        problems = self.problems()
        for page in ("README.md", check.CONTRIBUTING):
            assert any(page in p and "3.9" in p for p in problems), page

    def test_a_manifest_without_lanes_cannot_be_checked(self) -> None:
        """The guards need a range, so a manifest that names none stops them."""
        (self.root / check.MANIFEST).write_text('{"previewLanes": ["main"]}')
        assert check.main(["--root", str(self.root)]) == 1

    def test_a_page_with_another_range_is_flagged(self) -> None:
        """A README that still says 3.7c is the newest is caught."""
        self.edit("README.md", "tmux 3.3a through 3.8", "tmux 3.3a through 3.7c")
        self.assertFlags("README.md says tmux 3.3a through 3.7c")

    def test_a_page_without_the_range_is_flagged(self) -> None:
        """A page must state the range at all."""
        self.edit(
            check.CONTRIBUTING,
            "**tmux 3.3a through 3.8 is the supported range**",
            "**tmux 3.3a and newer is the supported range**",
        )
        self.assertFlags(".github/CONTRIBUTING.md does not say tmux 3.3a through 3.8")

    def test_a_page_without_the_edges_is_flagged(self) -> None:
        """The page must say what a push tests."""
        self.edit("README.md", "3.3a and 3.8 on every push", "3.3a on every push")
        self.assertFlags("README.md does not say a push tests the edges")

    def test_contributing_must_show_the_dispatch_command(self) -> None:
        """The section needs the exact command."""
        self.edit(
            check.CONTRIBUTING,
            "gh workflow run tmux-matrix.yml",
            "gh workflow run x.yml",
            3,
        )
        self.assertFlags("gh workflow run tmux-matrix.yml")

    def test_releasing_must_say_the_release_runs_the_table(self) -> None:
        """RELEASING.md names what the release does, so nobody dispatches it by hand."""
        self.edit(
            "RELEASING.md",
            "runs the whole tmux\n   matrix itself",
            "runs the tmux matrix",
        )
        self.assertFlags("RELEASING.md does not say the release runs the whole tmux matrix")

    def test_a_list_in_the_workflow_is_flagged(self) -> None:
        """A hard-coded second list would drift from the plugin."""
        self.edit(
            check.MATRIX,
            "  lanes:\n",
            "  lanes:\n    env:\n      OLD: '3.4'\n",
        )
        self.assertFlags("lists tmux releases itself")

    def test_a_matrix_key_in_the_workflow_is_flagged(self) -> None:
        """A `tmux:` axis belongs to the plan."""
        self.edit(
            check.MATRIX,
            "      matrix: ${{ fromJSON(needs.plan.outputs.lanes) }}\n",
            "      matrix:\n        tmux: [x]\n",
        )
        self.assertFlags("lists tmux releases itself")
        self.assertFlags("does not take its matrix from the plan")

    def test_an_input_spliced_into_a_script_is_flagged(self) -> None:
        """Inputs and the values derived from them reach scripts through env only."""
        for spliced in (
            "${{ inputs.tmux-ref }}",
            "${{ matrix.tmux }}",
            "${{ matrix.slug }}",
        ):
            with self.subTest(spliced=spliced):
                before = '"-Plibtmux.testJdk=$JDK"\n          --configuration-cache'
                self.edit(
                    check.MATRIX,
                    before,
                    f'"-Plibtmux.testJdk=$JDK" {spliced}\n          --configuration-cache',
                )
                self.assertFlags("splices an input into a script")
                self.edit(
                    check.MATRIX,
                    f'"-Plibtmux.testJdk=$JDK" {spliced}\n          --configuration-cache',
                    before,
                )

    def test_a_matrix_that_cannot_be_called_is_flagged(self) -> None:
        """A release runs the matrix through workflow_call."""
        self.edit(check.MATRIX, "  workflow_call:\n", "  workflow_dispatch_again:\n")
        self.assertFlags("cannot be called")

    def test_a_called_matrix_that_takes_a_tmate_session_is_flagged(self) -> None:
        """A release cannot open a session, or narrow the table, through its call."""
        self.edit(
            check.MATRIX,
            "        default: edges\n  workflow_dispatch:",
            "        default: edges\n      tmate:\n        type: string\n  workflow_dispatch:",
        )
        self.assertFlags("takes more than a scope when called")

    def test_a_bare_off_option_is_flagged(self) -> None:
        """A bare off is false to GitHub, which breaks every default dispatch."""
        self.edit(check.MATRIX, "options: ['off',", "options: [off,")
        self.assertFlags("option off of tmate is a bare off")

    def test_a_bare_off_default_is_flagged(self) -> None:
        """The default has to be the same string as the option it names."""
        self.edit(check.MATRIX, "default: 'off'", "default: off")
        self.assertFlags("the default of tmate is a bare off")

    def test_another_yaml_boolean_is_flagged(self) -> None:
        """Yes, no, on and the rest are booleans to GitHub too."""
        self.edit(check.MATRIX, "default: 'off'", "default: No")
        self.assertFlags("the default of tmate is a bare No")

    def test_a_block_list_of_options_is_read(self) -> None:
        """An option written as a block item is as bare as one in a flow list."""
        self.edit(
            check.MATRIX,
            "        options: ['off', before-tests, on-failure]\n",
            "        options:\n          - off\n          - before-tests\n",
        )
        self.assertFlags("option off of tmate is a bare off")

    def test_quoted_values_are_not_flagged(self) -> None:
        """The workflow as written has none."""
        assert check.dispatch_booleans((ROOT / check.MATRIX).read_text()) == []

    def test_an_unpinned_tmate_is_flagged(self) -> None:
        """The action is pinned by commit."""
        self.edit(check.MATRIX, f"action-tmate@{SHA} # v3.24", "action-tmate@v3 # v3", 2)
        self.assertFlags("not a full commit")

    def test_a_tmate_open_to_everyone_is_flagged(self) -> None:
        """Access is limited to the dispatching account."""
        self.edit(
            check.MATRIX,
            "limit-access-to-actor: true",
            "limit-access-to-actor: false",
            2,
        )
        self.assertFlags("does not limit access")

    def test_a_tmate_without_a_timeout_is_flagged(self) -> None:
        """A session cannot hold a runner forever."""
        self.edit(
            check.MATRIX,
            "        timeout-minutes: 30\n        with:\n          limit",
            "        with:\n          limit",
            2,
        )
        self.assertFlags("no timeout-minutes")

    def test_a_tmate_outside_a_dispatch_is_flagged(self) -> None:
        """A push can never open a session."""
        self.edit(
            check.MATRIX,
            "if: github.event_name == 'workflow_dispatch' && matrix.tmate == 'before",
            "if: matrix.tmate == 'before",
        )
        self.assertFlags("outside a workflow_dispatch")

    def test_a_third_tmate_step_is_flagged(self) -> None:
        """A session outside the lanes job is not allowed."""
        self.append(
            check.MATRIX,
            "\n  extra:\n    runs-on: ubuntu-latest\n    steps:\n"
            f"      - uses: mxschmitt/action-tmate@{SHA}\n",
        )
        self.assertFlags("outside the lanes job")

    def test_tmate_in_another_workflow_is_flagged(self) -> None:
        """Release, docs and CI jobs never open a session."""
        for name in ("release.yml", "docs.yml", "ci.yml"):
            with self.subTest(name=name):
                path = f".github/workflows/{name}"
                original = (self.root / path).read_text()
                self.append(path, f"      - uses: mxschmitt/action-tmate@{SHA}\n")
                self.assertFlags(f"{name} runs action-tmate")
                (self.root / path).write_text(original)

    def test_a_job_missing_from_the_aggregate_is_flagged(self) -> None:
        """A new job that nobody gated would pass unnoticed."""
        self.edit(check.MATRIX, "      - plan\n      - lanes\n", "      - lanes\n")
        self.assertFlags("required does not need plan")

    def test_a_stale_name_in_the_aggregate_is_flagged(self) -> None:
        """A renamed job left in `needs` would fail every run."""
        self.edit(
            check.MATRIX,
            "      - plan\n      - lanes\n",
            "      - plan\n      - lane\n      - lanes\n",
        )
        self.assertFlags("required needs lane, which is not a job")

    def test_a_shared_concurrency_group_is_flagged(self) -> None:
        """Dispatch runs must not cancel or queue behind one another."""
        self.edit(
            check.MATRIX,
            "github.event_name == 'workflow_dispatch' && github.run_id || ",
            "",
        )
        self.assertFlags("concurrency group")

    def test_a_release_that_runs_the_edges_is_flagged(self) -> None:
        """A release must prove the whole table."""
        self.edit(check.RELEASE, "scope: full", "scope: edges")
        self.assertFlags("does not run tmux-matrix.yml at scope full")

    def test_a_release_that_does_not_call_the_matrix_is_flagged(self) -> None:
        """Without the call there is no full run to wait for."""
        self.edit(
            check.RELEASE,
            "uses: ./.github/workflows/tmux-matrix.yml",
            "uses: ./.github/workflows/other.yml",
        )
        self.assertFlags("does not run tmux-matrix.yml at scope full")

    def test_a_publish_that_does_not_wait_is_flagged(self) -> None:
        """Publishing before the matrix has passed defeats the call."""
        self.edit(check.RELEASE, "needs: [check-matrix, tmux-matrix]", "needs: []")
        self.assertFlags("does not wait for the tmux matrix")

    def test_a_release_that_skips_matrix_without_full_gate_is_flagged(self) -> None:
        """Skipping tmux-matrix requires both full-matrix-passed and a guarded publish condition."""
        original = (self.root / check.RELEASE).read_text()
        self.edit(check.RELEASE, "full-matrix-passed", "ci-passed")
        self.assertFlags("skips tmux-matrix without full-matrix-passed")
        (self.root / check.RELEASE).write_text(original)
        self.edit(
            check.RELEASE,
            "needs.check-matrix.outputs.reuse == 'true'",
            "true",
        )
        self.assertFlags("does not require tmux-matrix or verified full reuse")
        (self.root / check.RELEASE).write_text(original)
        self.edit(check.RELEASE, "always() && ", "")
        self.assertFlags("does not guard a skipped tmux-matrix with always()")

    def test_a_release_that_trusts_an_old_run_is_flagged(self) -> None:
        """Run history proves only what that run covered."""
        self.append(
            check.RELEASE,
            "# gh run list --workflow tmux-matrix.yml --commit x\n",
        )
        self.assertFlags("trusts an earlier tmux matrix run")

    def test_a_raw_apt_get_is_flagged(self) -> None:
        """Every spelling of a direct apt call names its job, step and the fix."""
        path = ".github/workflows/ci.yml"
        original = (self.root / path).read_text()
        for script, tool in (
            ("sudo apt-get update", "apt-get"),
            ("apt-get install -y tmux", "apt-get"),
            ("sudo -E apt install tmux", "apt"),
            ("echo go && sudo apt-get update", "apt-get"),
        ):
            with self.subTest(script=script):
                self.append(
                    path,
                    "\n  raw:\n    runs-on: ubuntu-latest\n    steps:\n"
                    f"      - name: Install\n        run: |\n          {script}\n",
                )
                self.assertFlags(f"{path}:")
                self.assertFlags(
                    f"(job raw, step Install) runs {tool} directly; use the libtmux/.github apt-get action"
                )
                (self.root / path).write_text(original)

    def test_the_apt_action_and_comments_are_not_flagged(self) -> None:
        """The shared action is the fix, and a comment is not a call."""
        self.append(
            ".github/workflows/ci.yml",
            "\n  wrapped:\n    runs-on: ubuntu-latest\n    steps:\n"
            "      - uses: libtmux/.github/actions/apt-get@" + SHA + "\n"
            "        with:\n"
            "          args: install --yes tmux\n"
            "      - run: |\n"
            "          # sudo apt-get update\n"
            "          tmux -V\n",
        )
        assert self.problems() == []

    def test_a_raw_apt_get_in_an_action_is_flagged(self) -> None:
        """A composite action's script is held to the same rule."""
        action = self.root / ".github/actions/setup/action.yml"
        action.parent.mkdir(parents=True)
        action.write_text(
            "runs:\n  using: composite\n  steps:\n"
            "    - name: Install\n      shell: bash\n      run: sudo apt-get update\n"
        )
        self.assertFlags(
            ".github/actions/setup/action.yml:6 (step Install) runs apt-get "
            "directly; use the libtmux/.github apt-get action"
        )

    def test_every_published_module_is_checked_for_a_changelog(self) -> None:
        """The guard finds all ten jars, and not the BOM, which has none."""
        assert check.published_modules(self.root) == [
            "libtmux",
            "libtmux-jackson",
            "libtmux-junit5",
            "libtmux-kotlin",
            "libtmux-mcp",
            "libtmux-scala",
            "libtmux-scala-cats",
            "libtmux-scala-ox",
            "libtmux-workspace",
            "libtmux-workspace-cli",
        ]

    def test_a_module_without_a_changelog_is_flagged(self) -> None:
        """Deleting a module's changelog names the module."""
        (self.root / "libtmux-mcp/CHANGELOG.md").unlink()
        self.assertFlags("libtmux-mcp/CHANGELOG.md is missing")

    def test_a_new_published_module_needs_a_changelog(self) -> None:
        """A module added to the build without one is flagged."""
        self.append("settings.gradle.kts", 'include("libtmux-new")\n')
        new = self.root / "libtmux-new"
        new.mkdir()
        (new / "build.gradle.kts").write_text('plugins { id("libtmux.published-library") }\n')
        (new / "README.md").write_text("# libtmux-new\n")
        self.assertFlags("libtmux-new/CHANGELOG.md is missing")

    def test_another_modules_changelog_is_flagged(self) -> None:
        """A changelog pasted over another module's fails where it was pasted."""
        shutil.copy(ROOT / "libtmux/CHANGELOG.md", self.root / "libtmux-mcp/CHANGELOG.md")
        self.assertFlags(
            'libtmux-mcp/CHANGELOG.md does not open with "Notable changes to `libtmux-mcp`."'
        )

    def test_a_changelog_without_an_unreleased_section_is_flagged(self) -> None:
        """The next release needs a section to land under."""
        self.edit("libtmux-mcp/CHANGELOG.md", "\n## Unreleased\n", "\n## Next\n")
        self.assertFlags('libtmux-mcp/CHANGELOG.md has no "## Unreleased" section')

    def test_an_unreleased_heading_in_a_fence_does_not_count(self) -> None:
        """Only a heading outside a code block is a section."""
        self.edit(
            "libtmux-mcp/CHANGELOG.md", "\n## Unreleased\n", "\n```markdown\n## Unreleased\n```\n"
        )
        self.assertFlags('libtmux-mcp/CHANGELOG.md has no "## Unreleased" section')

    def test_a_readme_that_does_not_link_its_changelog_is_flagged(self) -> None:
        """A reader of the module page has to be able to find the history."""
        self.edit("libtmux-mcp/README.md", "[Changelog](CHANGELOG.md)", "Changelog")
        self.assertFlags("libtmux-mcp/README.md does not link its CHANGELOG.md")

    def test_a_publication_that_stops_shipping_the_changelog_is_flagged(self) -> None:
        """The jar is where the file travels, so the convention has to copy it."""
        path = self.root / check.PUBLICATION
        text = path.read_text()
        path.write_text(
            text.replace(
                'from(layout.projectDirectory.file("CHANGELOG.md"))',
                '// from(layout.projectDirectory.file("CHANGELOG.md"))',
            )
        )
        self.assertFlags("does not ship CHANGELOG.md in the jar")


if __name__ == "__main__":
    unittest.main()
