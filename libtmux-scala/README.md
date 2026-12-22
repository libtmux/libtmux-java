<!-- libtmux-logo -->
<div align="center">
  <picture>
    <source srcset="assets/logo.svg" type="image/svg+xml">
    <img src="assets/logo.png" width="128" height="128" alt="libtmux for Scala">
  </picture>
</div>
<!-- /libtmux-logo -->

<div align="center">

# libtmux-scala

**Scala 3 collections and opaque handles over libtmux for Java.**

[![libtmux.org](https://img.shields.io/badge/docs-libtmux.org-0b7285)](https://libtmux.org/en/scala/)
[![libtmux-scala_3](https://img.shields.io/maven-central/v/io.github.libtmux/libtmux-scala_3?label=libtmux-scala_3)](https://central.sonatype.com/artifact/io.github.libtmux/libtmux-scala_3)

</div>

Inspect and operate tmux through libtmux for Java with Scala collections.
[`Server.panes()`][server] returns an immutable `Vector` of handles, which are
opaque aliases of the Java ones, alongside immutable `Batch` and `CommandChain`
plans, typed `OptionKey` helpers, and `LiveView` snapshots. The [Cats
module][cats] adds scoped effects.

`io.github.libtmux:libtmux-scala_3` — the Scala artifacts are on Maven Central
and release with the Java ones.
API reference: [libtmux.org][reference] for the current trunk,
[javadoc.io][javadoc] for a released version.

> Releases are numbered `0.1.N`, and each release increments `N`. The API is
> not settled: any release may change or remove exported identifiers, and the
> changelog marks each break. Pin an exact version to avoid one.

**Contents** — [Quick start](#quick-start) ·
[What it leaves out](#what-it-leaves-out) · [Support](#support-and-status) ·
[Documentation](#documentation)

## Quick start

<!-- snippet: scala-build: readme-install -->
```sbt
libraryDependencies += "io.github.libtmux" %% "libtmux-scala" % "0.1.4"
```

From Gradle or Maven the coordinate is `io.github.libtmux:libtmux-scala_3`. The
version is always `libtmux`'s own. Core depends on `libtmux` and the Scala 3
library only; Cats, FS2 and Ox arrive through
[`libtmux-scala-cats`](../libtmux-scala-cats/README.md) and
[`libtmux-scala-ox`](../libtmux-scala-ox/README.md).

### [`Server.panes`][server]: inspect captured panes

Start with [a first
client](../docs/guide/scala/getting-started.md#a-first-client) to build a
`ServerConfig` from your tmux executable, socket and configuration file. Here
`config` selects an existing server, and opening the client does not create a
session:

<!-- snippet: scala-sync: readme-inspect-panes -->
```scala
import io.github.libtmux.scaladsl.Server
import scala.util.Using

Using.resource(Server.open(config)) { server =>
  val panes = server.panes()
  val named = panes.filter(_.title.nonEmpty)
  val commands = named.map(_.currentCommand)
  assert(commands.size <= panes.size)
  assert(panes.forall(p => p.window.context == p.info.context))
}
```

The operation closes its client and leaves tmux running.

- [`Server.panes()`][server] acquires state. Reading `info`, traversing
  [`Pane.window`][pane], or filtering the captured vector performs no further
  tmux commands. A [`Window`][window] reaches its [`Session`][session] the same
  way.
- `refresh()` returns a new capture.
- A failed acquisition raises the original Java error. It does not become an
  empty vector.

## What it leaves out

- **A Scala 2.13 build.** There is none.
- **Effects in the core.** Cats Effect and FS2 live in
  [`libtmux-scala-cats`](../libtmux-scala-cats/README.md), and Ox in
  [`libtmux-scala-ox`](../libtmux-scala-ox/README.md).
- **A parallel type.** The handles are opaque aliases of the Java ones.

## Support and status

- **Scala 3.9+ LTS and JDK 25 or newer.** The `0.1.4` release on Maven Central
  was built on Scala 3.10.1; the next release targets Scala 3.9.0 and is
  cross-tested with 3.10.1.
- **tmux 3.3a through 3.8**, the Java library's range.
  [Compatibility](../docs/guide/scala/compatibility.md) has the detail.
- **Releases.** Releases are numbered `0.1.N`, and each release increments
  `N`. The API is not settled: any release may change or remove exported
  identifiers, and the changelog marks each break. Pin an exact version to
  avoid one.

## Documentation

- [Getting started](../docs/guide/scala/getting-started.md): installation, a
  first owned client, and building from source.
- [Recipes](../docs/guide/scala/recipes.md): short, runnable tasks for queries,
  timeouts, plans, and watching.
- [Queries](../docs/guide/scala/query.md): native collections, the typed field
  DSL and strict cardinality.
- [Ownership](../docs/guide/scala/ownership.md): captured handles, borrowing and
  cleanup.
- [Execution](../docs/guide/scala/execution.md): direct-style calls, bounded
  effects and command outcomes.
- [Streaming](../docs/guide/scala/streaming.md): subscriptions, cancellation and
  visible loss.
- [Ox](../docs/guide/scala/ox.md): structured concurrency and cold `Flow`
  streams.
- [Compatibility](../docs/guide/scala/compatibility.md): compilers, runtimes and
  what CI runs.
- [Examples](../examples/): runnable programs, each executed against a real
  tmux.
- [Changelog](CHANGELOG.md) — what each release of this module changed

The [Scala index](../docs/guide/scala.md) covers both the facades and direct
Java use without them. Source contracts live beside
[direct-style operations][source-server] and [Cats resources][cats-server]. For
changes to existing APIs, see the repository's [migration notes](../MIGRATION.md).

[cats]: ../libtmux-scala-cats/README.md
[cats-server]:
  ../libtmux-scala-cats/src/main/scala/io/github/libtmux/scaladsl/catseffect/Server.scala
[javadoc]: https://javadoc.io/doc/io.github.libtmux/libtmux-scala_3
[pane]: https://libtmux.org/en/scala/latest/reference/io-github-libtmux-scaladsl-pane/
[reference]: https://libtmux.org/en/scala/latest/reference/
[server]: https://libtmux.org/en/scala/latest/reference/io-github-libtmux-scaladsl-server/
[session]: https://libtmux.org/en/scala/latest/reference/io-github-libtmux-scaladsl-session/
[source-server]:
  src/main/scala/io/github/libtmux/scaladsl/Server.scala
[window]: https://libtmux.org/en/scala/latest/reference/io-github-libtmux-scaladsl-window/
