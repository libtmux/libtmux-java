# Recipes

Short, executed recipes using the Scala facades. Every snippet runs against a
real tmux server in `:docs:test`.

## Start a private server and split panes

`Server.start()` launches an isolated tmux server and stops it when
`Using.resource` exits. Named `SessionSpec`, `WindowSpec`, and `SplitSpec`
factories avoid Java builders:

<!-- snippet: scala-main: recipe-private-server -->
```scala
import io.github.libtmux.scaladsl.{
  Layout,
  PaneStart,
  Server,
  SessionSpec,
  SplitSpec
}
import scala.util.Using

object Main {
  def main(args: Array[String]): Unit = {
    Using.resource(Server.start()) { server =>
      val session = server.newSession(
        SessionSpec(name = Some("recipe-start"), command = Seq("cat"))
      )
      val window = session.windows.head
      val right = window.split(SplitSpec(start = PaneStart.command("cat")))
      window.selectLayout(Layout.EvenHorizontal)
      assert(window.refresh().panes.exists(_.id == right.id))
    }
  }
}
```

## Find windows and panes with typed queries and `Regex`

Captured vectors filter locally with `.matching`, `Regex`, and strict
cardinality helpers:

<!-- snippet: scala-sync: recipe-find-with-regex -->
```scala
import io.github.libtmux.scaladsl.{Pane, Server, SessionSpec, Window}
import io.github.libtmux.scaladsl.query.*
import scala.util.Using

Using.resource(Server.open(config)) { server =>
  val session = server.newSession(
    SessionSpec(
      name = Some("recipe-query"),
      firstWindowName = Some("editor"),
      command = Seq("cat")
    )
  )
  try {
    val windows = session.windows
    val editor = windows.matching(Window.name.matches("^edit".r)).exactlyOne
    editor match {
      case Right(win) =>
        assert(win.name == "editor")
        assert(win.panes.matching(Pane.id.matches("^%[0-9]+$".r)).nonEmpty)
      case Left(err) => throw new AssertionError(s"expected editor window: $err")
    }
  } finally session.kill()
}
```

## Run a command with an exit status and timeout

`pane.run` executes a command on a pane and returns its exit status within a
`FiniteDuration` deadline:

<!-- snippet: scala-sync: recipe-run-with-timeout -->
```scala
import io.github.libtmux.scaladsl.{Server, SessionSpec}
import scala.concurrent.duration.*
import scala.util.Using

Using.resource(Server.open(config)) { server =>
  val session = server.newSession(
    SessionSpec(name = Some("recipe-run"), command = Seq("/bin/sh"))
  )
  try {
    val pane = session.windows.head.panes.head
    val status = pane.run("echo recipe-ok", 5.seconds)
    assert(status.exitStatus.contains(0))
  } finally session.kill()
}
```

## Compose an immutable batch or command chain

Both `Batch` and `CommandChain` are immutable plans; `step` avoids Scala's
`then` keyword. Both direct-style and Cats `CommandChain.arrange(String)`
validate layout syntax during `run` so plan construction stays pure:

<!-- snippet: scala-sync: recipe-batch-and-chain -->
```scala
import io.github.libtmux.scaladsl.{Layout, Server, SessionSpec}
import scala.util.Using

Using.resource(Server.open(config)) { server =>
  val session = server.newSession(
    SessionSpec(name = Some("recipe-chain"), command = Seq("cat"))
  )
  try {
    val chain = server.chain
      .newWindow("logs")
      .arrange(Layout.EvenHorizontal)
      .step("display-message", "-p", "ok")
    val result = chain.run()
    assert(result.succeeded)
    assert(session.refresh().windows.exists(_.name == "logs"))
  } finally session.kill()
}
```

## Watch a rename with Cats `LiveView`

Managed control requires tmux 3.7+ and a carrier-owned pinned socket.
`LiveView.attach` updates an FS2 `Signal` without parking a platform thread
while idle:

<!-- snippet: scala-io-control: recipe-cats-live-view -->
```scala
import cats.effect.IO
import io.github.libtmux.scaladsl.catseffect.{LiveView, Server}
import scala.concurrent.duration.*

Server.resource[IO](config).use { server =>
  server.sessions.flatMap { sessions =>
    val session = sessions.head
    val window = session.windows.head
    LiveView.attach[IO](session).use { live =>
      for {
        initial <- live.current
        _ <- window.rename("recipe-live")
        observed <- live.updatesAfter(initial.epoch)
          .filter(_.snapshot.window(window.context).exists(_.name == "recipe-live"))
          .take(1)
          .compile
          .lastOrError
          .timeout(5.seconds)
        cause <- live.cause
        _ <- IO {
          assert(observed.epoch > initial.epoch)
          assert(cause.isEmpty)
        }
      } yield ()
    }
  }
}
```

## Watch pane output with Cats `ControlClient`

A marker written by a pane may arrive split across consecutive `%output`
deliveries; join chunks while scanning for it:

<!-- snippet: scala-io-control: recipe-cats-output -->
```scala
import cats.effect.{IO, Resource}
import io.github.libtmux.scaladsl.catseffect.{
  ControlClient,
  Server,
  SessionSpec,
  values
}
import scala.concurrent.duration.*

Server.resource[IO](config).use { server =>
  Resource
    .make(
      server.newSession(
        SessionSpec(name = Some("recipe-output"), command = Seq("/bin/sh"))
      )
    )(_.kill)
    .use { session =>
      val pane = session.windows.head.panes.head
      ControlClient.attach[IO](session).use { control =>
        control.subscribeOutput(32).use { observation =>
          for {
            seen <- observation.decodeUtf8().values
              .map(_._2)
              .scan("")((acc, chunk) => (acc + chunk).takeRight(256))
              .filter(_.contains("RECIPE-MARKER"))
              .take(1)
              .compile
              .lastOrError
              .start
            _ <- pane.sendLine("printf 'RECIPE-%s\\n' MARKER")
            matched <- seen.joinWithNever.timeout(5.seconds)
            _ <- IO(assert(matched.contains("RECIPE-MARKER")))
          } yield ()
        }
      }
    }
}
```

## Watch a live view with Ox `supervised` and `Flows`

`openInScope` and `liveViewInScope` tie resource lifetimes to the `supervised`
block, and `Flows.liveView` exposes updates as a cold `Flow`:

<!-- snippet: scala-sync-control: recipe-ox-live-view -->
```scala
import ox.{fork, supervised}
import io.github.libtmux.scaladsl.oxdirect.{Flows, liveViewInScope, openInScope}
import java.util.concurrent.{CountDownLatch, TimeUnit}

supervised {
  val server = openInScope(config)
  val session = server.sessions().head
  val live = liveViewInScope(session)
  val before = live.current.snapshot.windows.size
  val listening = new CountDownLatch(1)
  val grown = fork {
    Flows
      .liveView(live)
      .tap(_ => listening.countDown())
      .filter(_.snapshot.windows.size > before)
      .take(1)
      .runToList()
  }
  assert(listening.await(10, TimeUnit.SECONDS))
  session.newWindow("recipe-ox")
  assert(grown.join().head.snapshot.windows.size > before)
}
```

## Typed options and `Server.cmd` vs `Server.run`

Use preset or custom `OptionKey`s for typed option reads/writes, `Server.cmd`
to inspect non-zero exit statuses as data, and `Server.run` to fail with
`CommandRejectedException`:

<!-- snippet: scala-sync: recipe-options-and-cmd -->
```scala
import io.github.libtmux.exception.CommandRejectedException
import io.github.libtmux.scaladsl.{OptionKey, Server}
import scala.util.Using

Using.resource(Server.open(config)) { server =>
  val custom = OptionKey.string("@recipe_env")
  server.options.set(OptionKey.EscapeTime, 120)
  server.options.set(custom, "dev")
  assert(server.options.get(OptionKey.EscapeTime).contains(120))
  assert(server.options.get(custom).contains("dev"))

  val probe = server.cmd("has-session", "-t", "missing-recipe-session")
  assert(!probe.succeeded)
  val failed = scala.util.Try(
    server.run("has-session", "-t", "missing-recipe-session")
  )
  assert(failed match {
    case scala.util.Failure(_: CommandRejectedException) => true
    case _                                               => false
  })
}
```
