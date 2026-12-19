# Contributing

libtmux for Java is a multi-project Gradle build plus `build-logic`, an included
build holding the convention plugins. The gates below are what a change has to
pass before it is proposed.

How this project writes prose — README, changelog, release notes, commit
messages, API documentation, and source comments — is set out separately in
[`WRITING.md`](WRITING.md). Read that before changing any of it. For layer
ownership, boundaries, and review rules, read [`REVIEW.md`](../REVIEW.md).

A Gradle directory is a published artifact exactly when it declares a Maven
publication, and the Gradle build fails when that set stops matching
`libtmux-bom`. Nothing about this is a convention you have to remember:

| directory | published | holds |
| --- | --- | --- |
| `libtmux*/` | yes | one artifact each, named for its directory; the Scala ones are suffixed `_3` |
| `integration-tests/` | no | the real-tmux suites, Java and Scala, which span artifacts |
| `examples/` | no | whole runnable programs, run by its own suite |
| `benchmarks/` | no | what an operation costs, measured on demand |
| [`module-tests/`](../module-tests/) | no | builds of their own that consume the staged artifacts |
| [`docs/`](../docs/) | no | the guides, and the suite that runs every snippet in them |
| `build-logic/` | no | convention plugins, code generators and the catalog Doclet, as an included build |
| [`tools/`](../tools/) | no | developer tooling the build does not run |
| `gradle/`, `.github/` | no | the wrapper, versions and checksums; CI |

The real-tmux suite lives outside every published module on purpose. A suite
inside one artifact's tests makes that artifact's dependencies and lifecycle
answerable for how the whole library is tested.

## Building

You need JDK 25 or newer and tmux on `PATH`. Gradle provisions the toolchain,
and the library has no runtime dependencies. Native terminal test fixtures need
Python 3 for its standard-library PTY driver. The workspace CLI adds its own
runtime dependencies; its interactive completion tests also need Bash on
`PATH`. On macOS, install Bash with Homebrew; the system Bash lacks
the completion test's Readline hooks.

`./gradlew` is the only supported entry point. A locally installed `gradle` is
not: the wrapper pins the version the build was written against, and
`build-logic` is an included build that a mismatched Gradle will configure
differently.

```console
$ ./gradlew build
```

## Running the tests

**Every tmux server this project starts belongs under a path that names this
port.** Use one of:

- `/tmp/libtmux-java-test/…` — anything a test starts.
- `/tmp/libtmux-java-dev/…` — anything started by hand while investigating.

Never `/tmp/libtmux-…` on its own, and never the default socket. `libtmux-` is
the prefix a sibling port is also using, which is the whole problem.

A client that names no socket follows `TMUX` to the server you are working in,
and otherwise lands on the default socket. So every `Test` task of a library
module, and each `run` in the builds under [`module-tests/`](../module-tests/),
starts without `TMUX`, `TMUX_PANE` and `LIBTMUX_SOCKET*`, and with a private
`TMUX_TMPDIR` of its own under `/tmp/libtmux-java-test/`. The convention plugin
`libtmux.tmux-quarantine` does this for every module, and the module-tests
builds apply the same file by path and opt their runs in. `module-tests/cli`
starts its children from a task action, with the same scrub and a
`TMUX_TMPDIR` of its own. The tests of `build-logic` are outside the gate: they
start tmux only inside probe builds that apply the plugin, or on a socket they
name.

The documentation arena can explicitly lend a server to the Java snippets in
`:docs:test`. The task passes the requested socket through a property read by
the snippet fixture. The worker still clears its ambient socket selectors.
See [Lend a server to the Java snippets](../docs/README.md#lend-a-server-to-the-java-snippets).

Development runs are not quarantined. `runDevelopment`, the `run` tasks of
`libtmux-mcp` and `mcp-swap`, `scalaModeBenchmark` and every other `JavaExec`
task keep the environment Gradle was started in, so they follow your `TMUX`.
Pass `-S` to aim one elsewhere.

A quarantined task's JVM also gets the quarantine as its `java.io.tmpdir`, and a
`Test` task keeps each `@TempDir` until the finalizer has looked, so a socket a
test names under a temporary directory is inside it too.

When a quarantined task ends, even by failing, its `<task>QuarantineCheck`
finalizer looks for sockets anywhere in the task's quarantine, without following
links, and stops the server on each one that answers. It fails the build naming
them even when the tests passed. It keeps the directory, and says so, while a
server still answers after `kill-server`. A socket file nothing answers on is
not a leak. `Server.start` does the same for the directory it makes, when the
server it returns is closed.

The finalizer cannot see a server whose socket lies elsewhere. A
[`TmuxExtension`](../libtmux-junit5/) fixture, and the Scala `OwnedTmux` beside
it, make a directory of their own under `/tmp/libtmux-java-test/`, named for the
JVM that owns it. So do a few tests that name a path under that root. All of
them end their servers themselves, and the finalizer does not check that they
did.

The test JVM also checks the quarantine before its first test and refuses to
start when it was not launched that way, which is what happens to a run from an
IDE. Run tests through `./gradlew`. `./gradlew everyTestModuleIsQuarantined`
fails when a module with tests lacks the plugin or the check.

Sibling libtmux ports — Python, Go, Rust, TypeScript, C#, C++, Swift — are
worked on in parallel on the same machine, and every one of them starts real
tmux servers in `/tmp`. Their debris outlives their test runs: servers from an
exited benchmark stay up, holding ptys, until something kills them.

Why that matters more than tidiness: a suite sharing `/tmp` with another port's
leftovers fails intermittently, under load, in places that have nothing to do
with the change under test — `SERVER_GONE`, misframed rows, `fork: No space
left on device`. Every one of those reads as a regression in whatever you last
touched, and hours go into a bug that was never yours.

Before blaming a change for an intermittent real-tmux failure, count what is
already running:

```console
$ pgrep -c tmux
```

Then find whose it is, since a socket path exists only in the process's own
command line:

```console
$ for p in $(pgrep tmux); do tr '\0' ' ' < /proc/$p/cmdline | rg -o '\-S [^ ]+'; done
```

Kill only sockets under this port's roots. Another port's servers are not yours
to reap. This lists the servers
[`scripts/reap-stale-servers`](../scripts/reap-stale-servers/README.md) would end:

```console
$ uv run scripts/reap-stale-servers/reap_stale_servers.py
```

Then end them:

```console
$ uv run scripts/reap-stale-servers/reap_stale_servers.py --reap
```

A unix socket path cannot exceed about 104 bytes, and tmux reports a longer one
as `error connecting to … (File name too long)`. That rules out sockets under a
build directory or a deep scratch path, and it is why the roots above are short.

Against every supported tmux release:

```console
$ ./gradlew testTmuxMatrix -PlibtmuxMatrix=/path/to/tmux/builds
```

The matrix is a local tree of built tmuxes, one directory per lane, each with
`bin/tmux`. [`scripts/build-tmux-matrix`](../scripts/build-tmux-matrix/README.md)
builds one:

```console
$ uv run scripts/build-tmux-matrix/build_tmux_matrix.py ~/tmux-builds
```

It reads the lane list from `gradle/tmux-lanes.json`, so it cannot drift from
what the matrix runs.

## Checks that must pass

One command has to pass before anything is proposed:

```console
$ ./gradlew :libtmux-mcp:test check
```

It runs formatting, Error Prone, NullAway in JSpecify mode, and every test
including the ones that start real tmux servers.

Independent projects run with at most two Gradle workers. Test tasks isolate
their tmux sockets by checkout and task; fixtures also track the owning JVM.
Requesting the longest test suite first lets it overlap the remaining checks.

The Java in the documentation is compiled and run as part of that, and the
claims around it — the version in every install block, what the platform says it
manages — are checked with it:

```console
$ ./gradlew :docs:test
```

How a fence says what it is — the directives, the `// →` assertions, the
fixtures a snippet may assume — is in [`docs/README.md`](../docs/README.md#how-these-pages-are-tested), beside
the code that reads them.

### Checking the scripts

Use [uv](https://docs.astral.sh/uv/) to check the support scripts under
[`scripts/`](../scripts/README.md) and the Python test programs under
`libtmux-workspace-cli/src/test/resources` and `integration-tests/src/test/resources`.
`scripts/pyproject.toml` pins ruff, ty and pytest in `scripts/uv.lock`;
`--locked` refuses to run against a stale lock. CI runs the same commands in
the `scripts (ruff, ty, pytest)` job on Python 3.12. The script tools
include the same tmuxp 1.74.0 release that the workspace bridge runs.
Only the exact ty pin is exempt from the three-day release cooldown.
Install the pinned tools:

```console
$ uv sync --project scripts --python 3.12 --locked
```

Check formatting:

```console
$ uv run --project scripts --python 3.12 --locked ruff format \
    --config scripts/pyproject.toml \
    --check \
    scripts \
    libtmux-workspace-cli/src/test/resources \
    integration-tests/src/test/resources
```

Lint:

```console
$ uv run --project scripts --python 3.12 --locked ruff check \
    --config scripts/pyproject.toml \
    scripts \
    libtmux-workspace-cli/src/test/resources \
    integration-tests/src/test/resources
```

Check types:

```console
$ uv run --project scripts --python 3.12 --locked ty check \
    --error-on-warning \
    --project scripts \
    scripts \
    libtmux-workspace-cli/src/test/resources \
    integration-tests/src/test/resources
```

Run the tests and doctests:

```console
$ uv run --project scripts --python 3.12 --locked pytest scripts
```

A green `check` that reported `UP-TO-DATE` for every task verified nothing.
Force it when that matters:

```console
$ ./gradlew :libtmux-mcp:test check --rerun-tasks
```

Check the exit status rather than the last lines of output. Piping to `tail`
reports the pipe's status, which hides `BUILD FAILED`.

`platformCoversEveryPublishedModule` fails the build when the set of published
Gradle directories stops matching `libtmux-bom`. Note the wording used above:
*declares a publication*, not *applies the publishing plugin*. Those came apart
once already — `libtmux-kotlin` applied `libtmux.publication`, which configures
publications rather than creating one, so it looked published to the build and
released no jar. A `publishToMavenLocal` found it; the gate now asks the
question that would have.

The tmux matrix is not part of `check`, and a green `check` has not predicted
it. Run the matrix before a release.

Nor is the published coordinate. The builds in
[`module-tests/`](../module-tests/) are builds of their own that resolve only
what the root build staged: `java/` requires `io.github.libtmux` as a named
module at the staged version, `kotlin/` and `scala/` resolve through the staged
BOM, and all three run commands through tmux; `sbt/` resolves each artifact with
the install line the documentation shows. CI runs them in its release
rehearsal, against a staging signed at the version a tag would publish and
checked by [`scripts/verify-staged-release`](../scripts/verify-staged-release/README.md);
locally, stage and run one:

```console
$ ./gradlew publishAllPublicationsToStagingRepository
```

```console
$ ./gradlew -p module-tests/java run \
    -PlibtmuxVersion="$(sed -n 's/^libtmuxVersion=//p' gradle.properties)"
```

## Trying the MCP server in a real agent

The MCP tests drive the server with an in-process client. A change to a tool's
schema, a capability toolset or the launcher is also tried in the agent CLIs it
is meant for before it is proposed. [`tools/mcp-swap`](../tools/mcp-swap/README.md)
points the installed CLIs at this checkout's `libtmux-mcp` build and restores
every config byte afterwards. Build it:

```console
$ ./gradlew :tools:mcp-swap:installDist
```

Point the CLIs at the build:

```console
$ tools/mcp-swap/build/install/mcp-swap/bin/mcp-swap use
```

Restore them when done:

```console
$ tools/mcp-swap/build/install/mcp-swap/bin/mcp-swap revert
```

It is a Gradle subproject of this build, so `./gradlew check` tests it, and it is
Java rather than Python for the reason [`SCRIPTS.md`](SCRIPTS.md#what-stays)
gives.

## Pull requests

One subject per pull request. Unrelated cleanup found along the way belongs in
its own commit, and usually in its own pull request.

What a change is expected to carry:

- **A test that failed before it.** For a bug, that test is the evidence the bug
  was real; without it there is nothing to distinguish a fix from a coincidence.
  A passing gate is evidence only once it has been shown capable of failing.
- **A measurement, when the claim is about tmux.** tmux's behaviour differs
  across the supported range in ways no amount of reading settles. A version
  quirk a source comment relies on belongs in
  [`docs/internals/tmux-behaviour.md`](../docs/internals/tmux-behaviour.md); a
  decision the measurement forced belongs in
  [`docs/decisions/`](../docs/decisions/) as a short ADR.
- **A changelog entry, when a caller can observe the change.** It goes under
  `## Unreleased` in the `CHANGELOG.md` of the module it changes, or in the root
  file when it spans modules; [`WRITING.md`](WRITING.md#changelog) says which.
  Nothing enforces that an entry exists, which is why it is written down. What
  is enforced is the file: [`scripts/ci-check`](../scripts/ci-check/README.md)
  fails when a published module loses its changelog or its `## Unreleased`
  section, and
  `scripts/verify-staged-release` refuses a jar that does not carry it.
- **Nothing generated-looking.** Names that say what a thing is for, comments
  that say why rather than what, no abstraction without a second caller.

Commit format is in [`WRITING.md`](WRITING.md). The constraints every change is
held to, whatever it touches, are in [`AGENTS.md`](../AGENTS.md) and
[`REVIEW.md`](../REVIEW.md).

For bug fixes and behavioural changes (against `origin/master`, or
`<pre_fix_head>` when fixing a defect introduced earlier in the same pull
request), temporarily restore modified `src/main/` sources and remove newly
added `src/main/` sources while keeping `src/test/`, `integration-tests/`, and
`libtmux-junit5/` intact:

```console
$ : "${BITE_TEST:?set BITE_TEST to the regression test}" && \
  wt=$(mktemp -d) && \
  git worktree add --quiet --detach "$wt" HEAD && \
  ( cd "$wt" && \
    base=${BITE_BASE:-origin/master} && \
    git diff --name-only --no-renames "$base" HEAD | \
    grep -E '(^|/)src/main/.*\.(java|kt|scala|clj)$' | \
    grep -Ev '^libtmux-junit5/' \
      > bite.files && \
    git restore --source="$base" --worktree \
      --pathspec-from-file=bite.files && \
    { ./gradlew test :integration-tests:test 2>&1 | tee bite.log; \
      grep -E ' > .* FAILED$' bite.log | \
        grep -F -- "$BITE_TEST"; } ); \
  bite=$?; \
  git worktree remove --force "$wt"; \
  test "$bite" -eq 0
```

This runs in a disposable `git worktree` at `HEAD`, so the checkout and any
uncommitted edit stay untouched; commit the change first. Set `BITE_TEST` to
the test method's name. `BITE_BASE` defaults to `origin/master`; set it to the
pre-fix commit when the defect was introduced earlier in the same pull request.
The command succeeds only when the runner reports that test as failed, and it
prints the failure line. A missing runner, a build error or an import error
prints no such line, so it is not a bite. Check that the printed failure is the
assertion that describes the defect.

## Review

Review is the maintainer reading the diff against what this file already asks
for: the gates ran, the change carries what `Pull requests` says it must, and
the scope matches what was asked for.

Nothing here is automated beyond the checks on the pull request, and there is no
approval quorum — this is a small project and says so rather than describing a
process it does not run.

Disagreement about a rule is resolved by changing the rule in this file,
[`REVIEW.md`](../REVIEW.md), or [`WRITING.md`](WRITING.md), not by making an
exception in review.

## Releases

Never create tags. Never push tags. The owner handles tagging and tag pushes,
because a tag triggers the publish workflow, which signs the artifacts and
pushes them to the Central Portal.

A release commit subject is plain and short: `Tag v<version>`.

How a release is actually cut — the version property, the signing key, the order
to do things in — is in [`RELEASING.md`](../RELEASING.md).

## Running CI against any tmux

A push and a pull request run the oldest and newest supported tmux, 3.3a and
3.8. Any other tmux runs on demand: dispatch `tmux-matrix.yml` from any branch
with `scope=custom` and a comma-separated `tmux-ref`, each item a release, a
tag, a branch or a 40-hex commit from
[github.com/tmux/tmux](https://github.com/tmux/tmux).

```console
$ gh workflow run tmux-matrix.yml --ref my-branch -f scope=custom -f tmux-ref=3.6b,master
```

A name in `gradle/tmux-lanes.json` runs its own Gradle task. Anything else runs as
the ad hoc lane, `./gradlew test-tmux-adhoc -PlibtmuxAdHoc=<name>`, with the
build in `~/tmux-builds/<name>`; a commit is shortened to 12 characters. A
branch or commit has no release to check, and its control-mode tests run. A
preview or ad hoc lane in a custom run fails the run when it fails.
`scope=full` runs the whole table, the refusal lanes and the previews, as the
weekly schedule and the release workflow do, and `jdk` repeats each lane once per JDK the tests run on.

```console
$ gh workflow run tmux-matrix.yml --ref my-branch -f scope=custom -f tmux-ref=3.8 -f jdk=25,27
```

`tmate=on-failure` opens an
[`action-tmate`](https://github.com/mxschmitt/action-tmate) SSH session after a
failing lane, and `tmate=before-tests` opens one before the suite. Only the
account that dispatched the run can connect, so it needs a public SSH key on its
GitHub profile. The plan accepts a session on exactly one lane, which means one
`tmux-ref` and at most one `jdk`.

```console
$ gh workflow run tmux-matrix.yml --ref my-branch -f scope=custom -f tmux-ref=3.7b -f tmate=on-failure
```

The dispatch form is only available once `tmux-matrix.yml` carries the inputs on
the default branch. This prints the lanes a dispatch would run, without a runner:

```console
$ uv run scripts/ci-plan/ci_plan.py matrix \
    --event workflow_dispatch \
    --scope custom \
    --tmux-ref 3.6b,master
```

### Native tmux in CI

Each lane builds the tmux it is named after with the
[`build-tmux`](https://github.com/libtmux/.github/tree/30f81842b1e639ea4e25f93f1f2543504178e228/actions/build-tmux)
action of `libtmux/.github`, pinned to a full commit, into `~/tmux-builds/<name>`.
A release uses the official archive and the SHA256 pin in the action's
`tmux-releases.json`, and the action refuses a release with none, so a new one
is pinned there first. Any other ref resolves once to a commit, and the build
fetches that exact commit. Only the installed prefix is cached.

The cache key includes the runner image and its version, the architecture, the
compiler, the versions of the build packages, the source identity and the
action's build script. Every restored executable must match its recorded hash
and version, start a private daemon, and report the same connected version. A
failed check discards that job's prefix and rebuilds it, and the workflow saves
a validated installation before the suite runs. GitHub caches are immutable, so
a repaired exact hit fixes the current job only, and a change to the build
script is what invalidates the key for later jobs. Never add a broad restore-key
fallback for native binaries. The action's README has the rest.

Every `apt-get` call goes through the [`apt-get`](https://github.com/libtmux/.github/tree/30f81842b1e639ea4e25f93f1f2543504178e228/actions/apt-get)
action of the same repository, which retries on another mirror when one hangs.

[`scripts/ci-check`](../scripts/ci-check/README.md) fails when the README, this
page or the workflows disagree with `gradle/tmux-lanes.json`. Each dispatch is
its own run: it does not cancel the push run on its branch, and another dispatch
does not cancel it.
`ci.yml` has no tmux axis, so it takes no inputs.

## Compatibility

**JDK 25 is the floor.** Three places state it and all three have to agree: the
toolchain and `options.release` in
`build-logic/conventions/src/main/kotlin/libtmux.java-library.gradle.kts`, the
version matrix in the CI workflow, which builds on 25 and 27, and the claim
`README.md` makes under `Requirements`.

**tmux 3.3a through 3.8 is the supported range**, and it is not a claim: the
whole real-tmux suite runs against every one of those releases each week and
before a release, and against the oldest and newest of them, 3.3a and 3.8, on
every push and pull request. Each lane checks it really ran the tmux it is
named after. The range is the `lanes` list in `gradle/tmux-lanes.json`, which
the Gradle plugin `libtmux.tmux-matrix` and the workflow's plan both read, so
moving the range means moving that list and the README together.

Releases below the floor have rejection lanes that run only the version check
against the real binary. Each lane also puts a 3.3a client in front of the old
daemon through `libtmux.tmux.client`, because a client as old as 3.0a or 3.1c
only ever rejects `-N`, and the daemon's own answers reach the library no other
way. The lane replaces a daemon the library already knows with the old one on
the same socket. Each lane passes the release it names (`libtmux.tmux.expected`)
and whether it is a rejection lane (`libtmux.tmux.rejection`), and the version
check fails when the binary reports another release or the wrong side of the
floor; the workflow step that prints each version fails the same way. A module
lists the classes its rejection lanes run in `libtmuxRejectionTests`, and the
lane fails unless every one of them produced a result.

**CI runs Linux only.** macOS is supported on a best-effort basis, and CI
coverage for it is highly limited.

**The API carries no compatibility guarantee.** Releases are numbered `0.1.N`,
and each release increments `N`. Any release may change or remove exported
identifiers without a deprecation period, the changelog marks each break, and
only the newest release is supported. Pin an exact version.

That is a statement about the Java API, not about tmux correctness. Behaviour
against the supported tmux range is gated on every push, and a change there is a
bug rather than a liberty the release terms allow.
