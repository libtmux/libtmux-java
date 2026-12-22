# Getting started

The Scala facades need Scala 3.9+ LTS (cross-tested with 3.10.1) and JDK 25
or newer, and tmux 3.3a through 3.8 on the machine they drive. The `0.1.4`
release on Maven Central was built with Scala 3.10.1; use `3.10.1` for `0.1.4`
and `3.9.0` (or newer) for the next release.

## Install

Three artifacts, all in group `io.github.libtmux` and all at the same version
as `libtmux` itself. `%%` adds the `_3` suffix that marks a Scala 3 artifact.
They are on Maven Central and release with the Java artifacts.

- **`libtmux-scala_3`** — direct-style handles, collections and the typed query
  DSL.
- **`libtmux-scala-cats_3`** — Cats Effect resources and FS2 observations.
- **`libtmux-scala-ox_3`** — an Ox `Flow` over subscriptions and live views.

For a new sbt project, save this as `build.sbt`:

<!-- snippet: scala-build: install-core -->
```sbt
scalaVersion := "3.10.1"
scalacOptions += "-release:25"
libraryDependencies += "io.github.libtmux" %% "libtmux-scala" % "0.1.4"
```

The `0.1.4` artifact on Maven Central was built with Scala `3.10.1`. The next
release targets Scala `3.9.0` LTS and cross-builds on both `3.9.0` and `3.10.1`.

For Cats Effect and FS2, or for Ox, add the matching module:

<!-- snippet: scala-build: install-cats -->
```sbt
libraryDependencies += "io.github.libtmux" %% "libtmux-scala-cats" % "0.1.4"
```

<!-- snippet: scala-build: install-ox -->
```sbt
libraryDependencies += "io.github.libtmux" %% "libtmux-scala-ox" % "0.1.4"
```

From Gradle or Maven, name the suffixed artifact directly:
`io.github.libtmux:libtmux-scala_3:0.1.4`. The core facade depends on
`libtmux` and the Scala 3 library, and on nothing else.

## Packages

The three modules live in `io.github.libtmux.scaladsl` (direct style),
`io.github.libtmux.scaladsl.catseffect` (Cats Effect and FS2), and
`io.github.libtmux.scaladsl.oxdirect` (Ox 1.x). None shadows root `cats` or
`ox`, so `import cats.effect.IO` and `import ox.supervised` work directly
without `_root_.` even alongside `import io.github.libtmux.scaladsl.*`.

## A first client

Save this complete program as `src/main/scala/Main.scala`. It starts a private
tmux server in a fresh temporary directory, creates a session with two panes,
checks the captured layout, and stops the daemon and removes its directory
before closing the client. It reads tmux from `PATH`.

<!-- snippet: scala-main: getting-started-session -->
```scala
import io.github.libtmux.scaladsl.{
  Layout, PaneStart, Server, SessionSpec, SplitSpec, TextOutcome
}
import scala.concurrent.duration.*
import scala.util.Using

object Main {
  def main(args: Array[String]): Unit = {
    Using.resource(Server.start()) { server =>
      val session = server.newSession(
        SessionSpec(name = Some("scala-start"), command = Seq("cat", "-"))
      )
      val window = session.windows.head
      val second = window.split(SplitSpec(start = PaneStart.command("cat", "-")))
      window.selectLayout(Layout.EvenHorizontal)
      second.select()
      val panes = window.refresh().panes
      assert(panes.size == 2)
      assert(panes.exists(_.id == second.id))
      val outcome = second.awaitText("never", 50.millis)
      assert(outcome == TextOutcome.TimedOut)
      println(s"created ${panes.size} panes")
    }
  }
}
```

Run it with sbt:

```console
$ sbt run
```

The output includes `created 2 panes`. `window.refresh()` captures the pane
list after the split; the original window's captured list still has one pane.
`Server.start()` starts a private daemon and `Using.resource` stops it and
removes its directory on exit. When connecting to an existing daemon, use
`Server.open(ServerConfig(...))` and leave the daemon's lifetime with its
owner.

### With Cats Effect

<!-- snippet: scala-io: getting-started-cats -->
```scala
import cats.effect.IO
import io.github.libtmux.scaladsl.catseffect.Server

Server.resource[IO](config).use { server =>
  for {
    sessions <- server.sessions
    _ <- IO(assert(sessions.nonEmpty))
  } yield ()
}
```

### With Ox

<!-- snippet: scala-sync: getting-started-ox -->
```scala
import io.github.libtmux.scaladsl.oxdirect.openInScope
import ox.supervised

supervised {
  val server = openInScope(config)
  assert(server.sessions().nonEmpty)
}
```

## Conventions

- **Named imports work.** Every operation is defined on its companion
  (`Server`, `Session`, `Window`, `Pane`, `Client`, `ControlClient`, `Channel`,
  and the nine subsystem companions), so
  `import io.github.libtmux.scaladsl.{Server, SessionSpec}` resolves methods
  without a wildcard import or shadowing workaround. `LiveView` lives in
  `io.github.libtmux.scaladsl.live` and `Observation` lives in
  `io.github.libtmux.scaladsl.streaming` (the Cats module re-exports its
  versions from `io.github.libtmux.scaladsl.catseffect`).
- **Strict equality works without extra imports.** Mirrored IDs, geometry types,
  value records, and `PascalCase` enums (`TextOutcome.TimedOut`,
  `Layout.EvenHorizontal`) carry `CanEqual` givens in their companions, so
  `pane.id == other.id` compiles under `-language:strictEquality`.
- **One duration type.** Every Scala wait, timeout, poll, and refresh parameter
  accepts `scala.concurrent.duration.FiniteDuration`.
- **Parentheses follow effects.** Pure captured readers (`session.windows`,
  `pane.title`, `window.name`), metadata/plan readers (`Server.admissionBound`/
  `config`/`identity`, `Batch.size`/`length`, `CommandChain.size`,
  `Channel.name`), and handwritten local-state readers (`ControlClient.isAlive`/
  `standardError`/`standardErrorTruncated`, `LiveView.current`/`isEnded`/
  `cause`, `Observation.droppedCount`/`droppedBytes`/`retainedBytes`/`isClosed`/
  `termination`) omit parentheses. Direct-style methods that reach tmux
  (`server.panes()`, `window.refresh()`) keep `()`. Cats Effect methods return a
  lazy `F[...]` value and omit empty `()` (`server.panes`, `window.refresh`;
  `Pane[F].currentPath` also returns `F[java.nio.file.Path]` because decoding
  can throw `UnencodableTextException`).

Follow with [recipes](recipes.md), [queries](query.md),
[ownership](ownership.md), then [execution](execution.md). For immediate
access without the facade, use the [direct Java guide](../scala.md).

## Build from source

The facades build with the rest of the repository, from its root:

```console
$ ./gradlew :libtmux-scala:check :libtmux-scala-cats:check :libtmux-scala-ox:check
```

The real-tmux suites run with the Java ones in `integration-tests`:

```console
$ ./gradlew :integration-tests:test --tests 'io.github.libtmux.scaladsl.*'
```

Format Scala sources before committing:

```console
$ ./gradlew spotlessApply
```

The API documentation, with a browser for every source it documents, generated
operations included, starts at `libtmux-scala/build/docs/scaladoc/index.html`:

```console
$ ./gradlew :libtmux-scala:scaladocSite
```

Begin with [direct-style `Server`][server] or [Cats `Server`][cats-server].

[server]:
  ../../../libtmux-scala/src/main/scala/io/github/libtmux/scaladsl/Server.scala
[cats-server]:
  ../../../libtmux-scala-cats/src/main/scala/io/github/libtmux/scaladsl/catseffect/Server.scala
