# docs

**An index of what remains: task-oriented guides, the generated reference and
benchmark pages, decisions still in force, and background reference
material.**

API reference: [current trunk](https://libtmux.org/en/java/latest/reference/),
or [a released version](https://javadoc.io/doc/io.github.libtmux/libtmux) on
javadoc.io.

## Guides

Task-oriented. Start here.

- [Getting started](guide/getting-started.md) — the first program, compiled and
  run against a real tmux server.
- [Filtering](guide/filtering.md) — an expression is a value: printable,
  storable, and usable as a predicate.
- [Options and hooks](guide/options-and-hooks.md) — reading and setting options
  and hooks at each of tmux's four scopes.
- [Batching and chaining](guide/batching-and-chaining.md) — putting several
  independent or dependent commands into one tmux invocation.
- [Snapshots and handles](guide/snapshots-and-handles.md) — what a capture
  freezes, and when to call `refresh()`.
- [Streaming](guide/streaming.md) — watching pane output as it happens, cheapest
  first.
- [Operating a service](guide/operating-a-service.md) — driving tmux from a
  service: retries, telemetry, and pane input.
- [Threads, cancellation, and what runs at once](guide/concurrency.md) — the
  blocking and thread-safety contract, and what cancellation leaves behind.
- [Driving tmux from a model](guide/mcp.md) — the `libtmux-mcp` server, for any
  MCP client.
- [Testing with real tmux](guide/testing.md) — `libtmux-junit5`: one tmux server
  per test, with checked teardown and later-run cleanup after a hard JVM kill.
- [tmux-workspace](guide/workspace-cli.md) — the rules `load`, `convert`, `import`
  and the machine output follow.
- [Kotlin](guide/kotlin.md) — why the core is already null-safe from Kotlin, and
  what `libtmux-kotlin` adds.
- [Clojure](guide/clojure.md) — captured persistent values, explicit effects,
  bounded asynchronous work, control streams, and optional core.async.
- [Scala](guide/scala.md) — the direct-Java path and the separate Scala facade,
  with their runnable examples.

## Reference and benchmarks

Generated; do not edit by hand.

- [Operation catalog](reference/operations.md) — every `@Operation`, generated
  from its annotation.
- [Clojure API](guide/clojure-api.md) and
  [core.async API](guide/clojure-core-async-api.md) — native namespaces,
  var arities, docstrings, and current source links.
- [Operation costs](benchmarks/operation-costs.md) — measured wall-clock and
  tmux-process cost for one-at-a-time, batched, and chained calls; regenerated
  by `./gradlew operationBenchmark`.
- [Scala facade modes](../benchmarks/README.md#the-scala-facades-modes) — the
  blocking and Cats Effect facades against the Java core on one live tmux, as
  raw samples with allocation and latency percentiles; a run describes its
  machine, so none is committed.

Regenerate the Clojure references after editing public arities or docstrings:

```console
$ ./gradlew :libtmux-clojure:updateClojureApiReference \
    :libtmux-clojure-core-async:updateClojureApiReference
```

Each Clojure module also generates native HTML and an offline source browser
for its Maven `javadoc` classifier. Module checks build that archive; the
reference generator is build tooling and does not ship in the runtime JAR.
Docstrings use Clojure `[[var]]` and `[[namespace/var]]` links. Both reference
formats validate public targets; HTML bundles linked dependency namespaces for
offline navigation.

## Decisions

Short ADRs for decisions still in force, each citing the tmux (or JDK, Gradle,
or Kotlin) behaviour that forced it. Format: Status, Context, Decision,
Consequences.

- [0001 Build-logic convention build](decisions/0001-build-logic-convention-build.md)
- [0002 Blocking process transport](decisions/0002-blocking-process-transport.md)
- [0003 Hierarchy hydration, per-entity listings](decisions/0003-hierarchy-hydration-per-entity-listings.md)
- [0004 Query expressions, hand-written metamodel](decisions/0004-query-expressions-hand-written-metamodel.md)
- [0005 Pushdown lowering is exact or refused](decisions/0005-pushdown-lowering-is-exact-or-refused.md)
- [0006 Real-tmux JUnit 5 fixture lifecycle](decisions/0006-real-tmux-junit5-fixture-lifecycle.md)
- [0007 Row framing with a random separator](decisions/0007-row-framing-with-a-random-separator.md)
- [0008 Control-mode framing and quoting](decisions/0008-control-mode-framing-and-quoting.md)
- [0009 Command groups are transport-agnostic](decisions/0009-command-groups-are-transport-agnostic.md)
- [0010 Single process carrier, no execution mode](decisions/0010-single-process-carrier-no-execution-mode.md)
- [0011 Wait outcomes name why a wait ended](decisions/0011-wait-outcomes-name-why-a-wait-ended.md)
- [0012 Creation specs are builder-built](decisions/0012-creation-specs-are-builder-built.md)
- [0013 Server identity is pid and start time](decisions/0013-server-identity-is-pid-and-start-time.md)
- [0014 Watch a server with refresh-client](decisions/0014-watch-a-server-with-refresh-client.md)
- [0015 Atomic capture and cursor position](decisions/0015-atomic-capture-and-cursor-position.md)
- [0016 libtmux-mcp serves synchronously](decisions/0016-libtmux-mcp-serves-synchronously.md)
- [0017 Kotlin sees core collections as read-only](decisions/0017-kotlin-sees-core-collections-as-read-only.md)
- [0018 Control-backed transport rejected](decisions/0018-control-backed-transport-rejected.md)

## Internals

- [tmux behaviour](internals/tmux-behaviour.md) — version quirks and protocol
  facts cited from source comments, kept in one lean, reachable place.

## How these pages are tested

This directory is also a build module. It compiles and runs the code in every
guide and README, and checks the claims around it.

- A snippet is the part of a project people copy and the part nothing compiles,
  so it goes stale silently — and a stale snippet reads exactly as well as a
  working one.
- This module compiles Java fences in the READMEs and guides and
  `<pre>{@code ...}</pre>` examples in main Java sources against the real
  artifacts. Runnable examples execute against a private tmux server.

```console
$ ./gradlew :docs:test
```

Each Java case names its source file and line. By default,
[`libtmux-junit5`](../libtmux-junit5/) gives it a private tmux server.

### Lend a server to the Java snippets

Run `./gradlew :docs:test` with a nonempty `LIBTMUX_ARENA_DESCRIPTOR`,
`LIBTMUX_ARENA_ARTIFACT=java-docs-tests`, the executable in `LIBTMUX_TMUX_BIN`,
and the socket path in `LIBTMUX_SOCKET_PATH`. Set the global tmux option
`@libtmux_arena_challenge` on the lent server before starting the run.

The suite checks the live PID, socket and challenge before and after the run.
Each `LIBTMUX_ARENA_EVIDENCE=` record names a document the suite processed.
Cases requiring an untouched server run on a private fixture and print
`NEEDS_A_FRESH_SERVER=` with the reason. The suite skips a snippet that would
stop the lent server.

### What a snippet is checked for

By default: **it must compile and it must run.** Compiling proves the API has the
shape the document describes; running proves the document is right about what
happens, which is what a reader depends on and what a compiler cannot check.

Place an HTML comment directly above a fence or Javadoc block to select a
different check.

| directive | means |
| --- | --- |
| *(none)* | compiles, and runs against live tmux |
| `<!-- snippet: control: <reason> -->` | runs on tmux 3.7+; older daemons must refuse before attaching |
| `<!-- snippet: throws: IllegalArgumentException -->` | runs, and must fail with exactly that |
| `<!-- snippet: does-not-compile: cannot find symbol -->` | the compiler must reject it, with a diagnostic containing that phrase |
| `<!-- snippet: compile-only: <reason> -->` | compiles; not run, for the stated reason |
| `<!-- snippet: skip: <reason> -->` | not checked, for the stated reason |

- The comment has to sit directly above the fence, with nothing between them.
- An unrecognised directive fails the build, so a typo in a directive cannot
  leave a snippet unchecked.

`throws:` takes the exception's simple name. It is compared with
`getClass().getSimpleName()`, so `IllegalArgumentException` matches and
`java.lang.IllegalArgumentException` does not.

- A block that declares a type — a `class`, `record`, `interface` or `enum` — is
  compiled and never run, whatever its directive says, because a declaration has
  nothing to execute.
- Statements are wrapped in a method body, with whatever the fence's own
  `Given:` line asked for (below) in scope; a type is compiled as it stands and
  never sees one.

- `does-not-compile` keeps `Pane_.index().startsWith("2")` an error.
- A README claiming the compiler rejects something would otherwise survive the
  day it stopped being true.
- The phrase names the error the prose describes. Without it, a typo elsewhere
  in the block would pass for that error.

Every snippet that runs has 15 seconds. A snippet that hangs fails on its own
line instead of hanging the build.

### Showing what a call returns

A line ending in an arrow is an assertion:

<!-- snippet: compile-only: shows the syntax; the values belong to a session this fixture does not have -->
```java
// Given: Server server, Session session
session.name();                      // → demo
server.sessions().size();            // → 2
server.hasSession("demo");           // → true
```

- Python's doctest is why the sibling library's README can show what every call
  returns and still be trusted.
- Java has no doctest, so this is one: the value after the arrow is compared
  against `String.valueOf(…)` of the expression above it, and a README cannot
  claim a value the library does not produce.

Comparing as text means one rule covers a string, a number, a boolean and a list
without a comment having to contain Java literals — what you see after the arrow
is exactly what `toString` gave.

Two consequences worth knowing:

- **Everything after the arrow is the expected value**, so prose cannot trail it.
  Put the explanation on its own comment line above.
- **The value is trimmed**, so one with a leading or trailing space cannot be
  expressed this way. Assert it in a test instead.
- **The expression has to fit on the line the arrow is on.** A call split across
  lines leaves the rewriter with a fragment, which fails to compile — put the
  value in a local first.

### What a snippet may assume

- A snippet may show only the interesting line, but one that leans on setup it
  does not show cannot be pasted and run.
- So the harness offers nothing by default.
- A snippet may open with `import` lines. With any, the shared imports are
  withdrawn and the snippet compiles on what it shows, so a missing import fails
  the build instead of the reader.
- A snippet that needs one declares it, visibly, as the first line inside the
  fence, after any imports:

```java
// Given: Server server
Session session = server.newSession("demo");
```

- `Given:` sits inside the fence, in the fence's own language, where the
  directives below are HTML comments above it. A reader sees and copies it.
- The names on offer are `server` (`Server`), `config` (`ServerConfig`),
  `session` (`Session`), `window` (`Window`), `pane` (`Pane`), `options`
  (`Options`), `socket` (`Path`), `directory` (`Path`), `timeout` (`Duration`)
  and `yamlString` (`String`).
- Several go on one line, comma-separated: `// Given: Server server, Session
  session`.
- A snippet declaring its own `server` shadows the supplied one, which is what a
  reader copying it would get anyway.

The declaration is held to exactly what the snippet uses, in both directions:

- **Uses a name it did not declare** fails to compile as an ordinary "cannot
  find symbol" — nothing of that name exists on the harness the snippet asked
  for.
- **Declares a name it never reads** fails too, for that reason specifically.
  - Java has no "declared and not used" error for a field, so this half is
    checked textually.
  - Comments are stripped (the `Given:` line itself included) and the rest is
    searched for the name as a whole word.
  - A name mentioned only in prose does not count as used.
  - A name inside a string is a false negative the check does not try to
    catch, so keep a `Given:` line to real bindings.

- A fence with no `Given:` line gets nothing and must be self-contained.
- Consequently a fence cannot depend on a variable another fence declared, a
  harness field it never asked for, or on being read in the order it prints —
  and neither can a reader who copies just that fence.

-
  [`SnippetCompilerTest`](src/test/java/io/github/libtmux/docs/SnippetCompilerTest.java)
  pins this mechanism directly, with no tmux server, since compiling a snippet
  never starts one:
  - A binding declared and used compiles.
  - One used but not declared fails as "cannot find symbol".
  - One declared but not used fails as unused.

### Kotlin fences

- This module reads Java.
- The Kotlin fences in the root README, `libtmux-kotlin`'s README and the Kotlin
  guide are checked a different way.
- `libtmux-kotlin` has a `generateDocumentationSnippets` task that turns each
  one into a test function, and the ordinary Kotlin compilation and test run do
  the checking.

The generated file is the documentation, so the two cannot drift.

```console
$ ./gradlew :libtmux-kotlin:test
```

- Mark a complete Kotlin entry point with `<!-- snippet: main -->`. Its
  generated test calls `main()` with only the imports shown in the program.
  A Scala entry point uses `<!-- snippet: scala-main: id -->` and runs
  `Main.main(Array.empty[String])`.
- A Kotlin fence gets `server` and nothing else unless its first line asks, the
  same rule as the Java `Given:` line: `// Given: config: ServerConfig` or `//
  Given: session: Session, window: Window, pane: Pane`.
- The names on offer are `config`, `session`, `window`, `pane` and `socket`, and
  a name outside them fails the task.
- Only one direction is checked: a Kotlin fence that uses a name it did not ask
  for fails to compile, but one that asks for a name it never reads is not
  caught, because the generated file suppresses unused-variable warnings.

### Console fences

- A command in a `console` fence is not Java, so the module whose program it
  runs checks it.
- `libtmux-mcp`'s `DocumentedCommandsTest` hands every `libtmux-mcp` command, and
  every `mcpServers` configuration in a `json` fence, to the launcher's own flag
  and environment handling.
- It also holds each `LIBTMUX_` name to one the launcher's sources read.
- `libtmux-workspace-cli`'s `DocumentedCommandsTest` parses every
  `tmux-workspace` command with the program's own command line, and its
  `ReadmeExamplesTest` runs the `load` and `freeze` commands its README shows
  against tmux.

```console
$ ./gradlew :libtmux-mcp:test --tests '*DocumentedCommandsTest' \
    :libtmux-workspace-cli:test --tests '*DocumentedCommandsTest' --tests '*ReadmeExamplesTest'
```

### Claims that are not code

A snippet is executed, so it cannot lie. A version in an install block, or a
list of what the platform manages, is prose — and prose is what is still wrong
six months later, in the one place every reader starts. Those are checked too:

| what is checked | where it looks |
| --- | --- |
| Every coordinate names the version this build would publish | the root README, `libtmux-bom`'s, every published module's, the Kotlin and Scala guides, and `RELEASING.md` |
| `libtmux-bom`'s README lists exactly what the platform constrains | that README against `libtmux-bom/build.gradle.kts` |
| Every published module's README names it first and states its coordinate | each published module's README |
| A fence in a source language nothing here builds carries a directive saying so | every reader-facing document |
| Every link into this repository names a file or directory | every Markdown file: relative links, and absolute links to the `master` branch |
| The root README heads each module, and `libtmux`'s README each exported package, with a link to its directory | those two READMEs against the published modules and `module-info.java` |

`RELEASING.md` is not a place snippets come from, but a coordinate in it is a
claim like any other, so this module reads it too.

The snippet suite also asserts a floor on how much it found. A filter or a
rename can reduce a parameterised suite to nothing without failing anything, and
a suite that discovers nothing passes loudly.

### Which documents

Snippets come from `README.md`, `MIGRATION.md`, every package's `README.md`, and
every guide under `docs/guide/`. The checks above that are not about snippets read more than
that, and each row says where it looks.

Not `docs/decisions` or `docs/internals`: those are dated or historical
records. Holding them to today's API would either break the build or quietly
rewrite history, and neither is what a record is for.

Control-specific Scala examples use `scala-io-control` in place of `scala-io`,
or `scala-sync-control` in place of `scala-sync`.
They compile on every lane, run normally from tmux 3.7, and must raise
`UnsupportedFeatureException` before attachment on older daemons. Java's
`control` directive checks the same boundary.
