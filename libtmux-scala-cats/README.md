<!-- libtmux-logo -->
<div align="center">
  <picture>
    <source srcset="assets/logo.svg" type="image/svg+xml">
    <img src="assets/logo.png" width="128" height="128" alt="libtmux for Scala">
  </picture>
</div>
<!-- /libtmux-logo -->

<div align="center">

# libtmux-scala-cats

**Cats Effect resources and FS2 observations for `libtmux-scala`.**

[![libtmux.org](https://img.shields.io/badge/docs-libtmux.org-0b7285)](https://libtmux.org/en/scala/)
[![libtmux-scala-cats_3](https://img.shields.io/maven-central/v/io.github.libtmux/libtmux-scala-cats_3?label=libtmux-scala-cats_3)](https://central.sonatype.com/artifact/io.github.libtmux/libtmux-scala-cats_3)

</div>

[`Server.resource`][server] owns a client for the length of a `use`, and
[`ControlClient.attach`][control] observes tmux without blocking a thread.
This optional module adds scoped execution and loss-aware control observations.

`libtmux-scala` does not depend on Cats Effect or FS2.

`io.github.libtmux:libtmux-scala-cats_3` — on Maven Central, released with the
Java artifacts. Use the same version as `libtmux-scala`.
API reference: [libtmux.org][reference] for the current trunk,
[javadoc.io][javadoc] for a released version.

> Releases are numbered `0.1.N`, and each release increments `N`. The API is
> not settled: any release may change or remove exported identifiers, and the
> changelog marks each break. Pin an exact version to avoid one.

**Contents** — [Quick start](#quick-start) · [Observe](#observe-tmux-change) ·
[What it leaves out](#what-it-leaves-out) · [Support](#support-and-status)

## Package layout

This module lives in `io.github.libtmux.scaladsl.catseffect`, so it does not
shadow root `cats`. Plain `import cats.effect.IO` works directly even alongside
`import io.github.libtmux.scaladsl.*`.

## Quick start

<!-- snippet: scala-build: cats-readme-install -->
```sbt
libraryDependencies += "io.github.libtmux" %% "libtmux-scala-cats" % "0.1.4"
```

From Gradle or Maven the coordinate is `io.github.libtmux:libtmux-scala-cats_3`.

### [`Server.resource`][server]: read from a scoped server

Here `config` selects an existing tmux server. `Server.resource` owns the client
for the duration of `use`, and the capture remains an ordinary vector:

<!-- snippet: scala-io: cats-list-active-panes -->
```scala
import cats.effect.IO
import io.github.libtmux.scaladsl.catseffect.Server

Server.resource[IO](config).use { server =>
  server.panes.flatMap { panes =>
    val active = panes.filter(_.active)
    IO.println(active.map(_.currentCommand).mkString("\n"))
  }
}
```

It prints the current command of each active pane.

## Observe tmux change

### [`ControlClient.attach`][control]: observe a session rename

Managed control requires tmux 3.7+ and a carrier-owned pinned socket. Register
the subscription and start its reader before changing tmux state, and match the
typed [`Notification`][notification] inside each `ControlEvent`:

<!-- snippet: scala-io-control: cats-observe-session-rename -->
```scala
import cats.effect.IO
import io.github.libtmux.scaladsl.catseffect.{ControlClient, Notification, Server}
import scala.concurrent.duration.*

Server.resource[IO](config).use { server =>
  server.sessions.flatMap { sessions =>
    val session = sessions.head
    val name = "scala-cats-readme"
    ControlClient.attach[IO](session).use { control =>
      control.subscribeEvents(16).use { observation =>
        for {
          received <- observation.values
            .map(_.notification)
            .collect { case event: Notification.SessionRenamed => event }
            .filter(event =>
              event.session == session.id && event.name == name
            )
            .take(1)
            .compile
            .lastOrError
            .start
          renamed <- session.rename(name)
          event <- received.joinWithNever.timeout(1.second)
          _ <- IO(assert(event.session == renamed.id))
        } yield ()
      }
    }
  }
}
```

While idle, the stream suspends the fiber and holds no platform thread. It is
`Async[F].async` over the subscription's own `poll()` and `onReady()`, and uses
no blocking pool.

### [`Observation`][observation]: a gap is an element

`subscribeEvents` has bounded buffering, and a full buffer's next element is a
`Delivery.Gap`:

- `observation.values` (or `stream.values` / `delivery.toOption`) drops
  the gap.
- `observation.failOnGap` (or `stream.failOnGap` / `delivery.kept`) fails the
  read.
- Check `droppedCount` (returns `F[Long]`; `droppedBytes` and `retainedBytes`
  likewise) and reacquire a snapshot when it increases. An event stream cannot
  reconstruct dropped state.
- A subscription does not reconnect.

## Subsystem handles

These return a small wrapper class parameterized by `F[_]`, never the raw Java
handle. Their own reads and mutations run through this server's `Execution` like
every other Cats operation, admission-bounded and cancellable:

- [`Server.hooks`][hooks], [`Pane.options`][options], [`Server.shell`][shell]
- [`Server.commands`][commands], [`Server.buffers`][buffers],
  [`Session.environment`][environment]
- [`Server.messageLog`][message-log], [`Server.prompt`][prompt],
  [`Server.keys`][keys]

The direct-style facade wraps the same nine subsystems with opaque handles whose
calls block.

## What it leaves out

- **Cats Effect and FS2 in the core.** Add this artifact only when an
  application uses those integrations.
- **Reconnecting subscriptions.** A subscription does not reconnect.
- **Reconstructing dropped events.** A gap says how many were lost; reacquire a
  snapshot instead.

## Support and status

- **Scala 3.9+ LTS** (cross-tested on 3.10; `0.1.4` was built on 3.10.1), and
  the same JDK and tmux range as [`libtmux-scala`](../libtmux-scala/README.md).
- **Releases.** Releases are numbered `0.1.N`, and each release increments
  `N`. The API is not settled: any release may change or remove exported
  identifiers, and the changelog marks each break. Pin an exact version to
  avoid one.

## Documentation

- The [Scala guides](../docs/guide/scala/getting-started.md) cover installation,
  [recipes](../docs/guide/scala/recipes.md),
  [ownership](../docs/guide/scala/ownership.md),
  [execution](../docs/guide/scala/execution.md) and
  [streaming](../docs/guide/scala/streaming.md).
- Runnable programs live in [`examples/`](../examples/).
- The [direct-style facade](../libtmux-scala/README.md) introduces the handles.
- [Changelog](CHANGELOG.md) — what each release of this module changed

[buffers]: https://libtmux.org/en/scala/latest/reference/io-github-libtmux-scaladsl-catseffect-buffers/
[commands]: https://libtmux.org/en/scala/latest/reference/io-github-libtmux-scaladsl-catseffect-commands/
[control]: https://libtmux.org/en/scala/latest/reference/io-github-libtmux-scaladsl-catseffect-controlclient/
[environment]: https://libtmux.org/en/scala/latest/reference/io-github-libtmux-scaladsl-catseffect-environment/
[hooks]: https://libtmux.org/en/scala/latest/reference/io-github-libtmux-scaladsl-catseffect-hooks/
[javadoc]: https://javadoc.io/doc/io.github.libtmux/libtmux-scala-cats_3
[keys]: https://libtmux.org/en/scala/latest/reference/io-github-libtmux-scaladsl-catseffect-keys/
[message-log]: https://libtmux.org/en/scala/latest/reference/io-github-libtmux-scaladsl-catseffect-messagelog/
[notification]: https://libtmux.org/en/scala/latest/reference/io-github-libtmux-scaladsl-notification/
[observation]: https://libtmux.org/en/scala/latest/reference/io-github-libtmux-scaladsl-catseffect-observation/
[options]: https://libtmux.org/en/scala/latest/reference/io-github-libtmux-scaladsl-catseffect-options/
[prompt]: https://libtmux.org/en/scala/latest/reference/io-github-libtmux-scaladsl-catseffect-prompt/
[reference]: https://libtmux.org/en/scala/latest/reference/
[server]: https://libtmux.org/en/scala/latest/reference/io-github-libtmux-scaladsl-catseffect-server/
[shell]: https://libtmux.org/en/scala/latest/reference/io-github-libtmux-scaladsl-catseffect-shell/
