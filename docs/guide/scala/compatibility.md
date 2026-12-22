# Compatibility

The Scala facades build, test and publish with the rest of the repository, so
they meet the same gates the Java library does.

## Compilers and runtimes

Scala 3.9+ LTS (cross-tested with Scala 3.10.1) — there is no 2.13 build —
compiled to JDK 25 bytecode. CI runs the facades' unit suites, their real-tmux
suites, the documented Scala examples and the runnable programs on JDK 25 and
27 on Linux. The `0.1.4` release on Maven Central was built on Scala 3.10.1.

Every lane of the [tmux matrix][tmux-matrix] runs the real-tmux suites against
its own tmux: `3.3a`, `3.4`, `3.5`, `3.6`, `3.6a`, `3.7`, `3.7a`, `3.7b`, `3.7c` and `3.8`.
The Scala fixture takes the lane's tmux the same way the Java one does. The
facades inherit Java's version check and reject older daemons.

## Artifacts

- **`libtmux-scala_3`** — direct-style operations and the typed query DSL.
- **`libtmux-scala-cats_3`** — Cats Effect resources and FS2 observations.
- **`libtmux-scala-ox_3`** — an Ox `Flow` over subscriptions and live views.

Core's runtime dependencies are the Scala 3 library and `libtmux`. Cats Effect
and FS2 belong to `libtmux-scala-cats`, Ox to `libtmux-scala-ox`. None depends
on Jackson, JUnit, Kotlin, MCP or the workspace packages.

The Scala artifacts release with the Java ones, at the same version, in the
same Central deployment, signed and attested alike. `libtmux-bom` manages them
too, so one BOM version selects a matching Java and Scala set. Older LTS
compiler lines cannot consume TASTy emitted by Scala 3.9.0.

## The generated and handwritten surface

Every direct-style extension method and Cats per-operation forward that reaches
tmux is generated from the operation catalog `libtmux` ships, by
[`ScalaOperationGenerator`][generator] — never hand-copied per method, so it
cannot drift from what Java exposes. Wait, streaming, and lifecycle operations
are written by hand, for their cancellation or resource scoping:
`Server.open`/`start`/`borrow`/`adopt`/`within`/`control`/`cmd`/`run`/`batch`/
`batchReservingCapacity`/`chain`/`chainReservingCapacity`/`channel`,
`Pane.awaitText`/`watchText`/`run`/`runHere`/`await`/`batch`/`sendKeys`/
`sendLiteral`/`respawn`, `Window.moveTo`, `Options` typed overloads,
`Channel` (`name`/`signal`/`await`/`awaitReservingCapacity`/`drain`; Cats
`Channel[F].await` always reserves capacity), `LiveView`, `ControlClient`
(including `send`/`watch`/`unwatch`), `Batch`, `CommandChain`, and both modules'
`Observation`. `ControlEvent.notification` returns Scala's `Notification` enum
mirror for exhaustive pattern matching with Scala IDs and `Option` fields.

Both facades generate from the same catalog through the same owner-and-kind
branching, and the [generator's tests][generator-tests] hold the two to it: a
zero-throw captured operation forwards purely on both facades, a throwing
captured operation (such as `Pane[F].currentPath`) suspends in `F` via
`F.delay` on Cats, and reads and mutations are effect-wrapped on Cats. Every published Scala module is checked against the `0.1.0`
baseline by both `japicmp` (bytecode) and `tasty-mima` (TASTy signatures, via
`tasty-query` 1.10.0), and every reported break must appear on an `api-break:`
line in [`MIGRATION.md`](../../../MIGRATION.md).

## Inherited feature boundaries

The facade preserves Java's version guards. Managed control, FS2/Ox
observations and live views require tmux 3.7+ and a carrier-owned
pinned socket. Ordinary operations remain available from 3.3a. Control-positive
cases run only on eligible lanes; lower lanes assert before-effect refusal.

[Named buffer deletion][buffers]
rejects tmux before 3.4 because those versions can delete the wrong buffer.
The same boundary covers named rename and managed-paste cleanup. Direct named
`paste-buffer -d` retains its native exact lookup on 3.3a.
[`Shell.capturing`][java-shell] rejects tmux 3.3a and 3.4, which lose the
requested output. Java's tmux matrix asserts these unsupported results rather
than skip the contract or substitute an empty successful result.

Capture and buffer reads retain Java's normalized text, including its handling
of trailing empty lines. In observations, `PaneOutput.data` retains decoded
text chunks while `PaneOutput.bytes` (and `byteBuffer`) preserves raw wire
bytes; capture and buffer reads do not promise arbitrary-byte round trips.
Sparse hook listings preserve
command order without inventing their original indices. Basic copy-mode entry,
inspection, and exit are wrapped; advanced commands use explicit raw access.
See [execution](execution.md) for control acknowledgement limits, and
[ownership](ownership.md) for resource lifetimes.

[generator]:
  ../../../build-logic/codegen/src/main/kotlin/io/github/libtmux/codegen/scala/ScalaOperationGenerator.kt
[generator-tests]:
  ../../../build-logic/codegen/src/test/kotlin/io/github/libtmux/codegen/scala/ScalaOperationGeneratorTest.kt
[tmux-matrix]:
  ../../../gradle/tmux-lanes.json
[buffers]:
  ../../../libtmux/src/main/java/io/github/libtmux/Buffers.java
[java-shell]:
  ../../../libtmux/src/main/java/io/github/libtmux/Shell.java
