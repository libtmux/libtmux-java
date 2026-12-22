package io.github.libtmux.scaladsl.catseffect

import cats.effect.IO
import cats.effect.unsafe.implicits.global
import io.github.libtmux.OptionKey
import io.github.libtmux.scaladsl.fixture.OwnedTmux
import munit.FunSuite

/** `Server.hooks()`/`options()`/`environment()` and the rest answer wrapper
  * classes whose own operations run through this server's `Execution`, the same
  * as every other Cats operation. Proven against real tmux here;
  * `SubsystemSuite` proves the cancellation boundary itself with a fake
  * transport.
  */
final class CatsSubsystemSuite extends FunSuite {

  test("a hook set through Hooks[F] is read back through Hooks[F]") {
    OwnedTmux.use { fixture =>
      val program = Server
        .resource[IO](
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
        .use { server =>
          for {
            _ <- server.hooks.set("after-new-window", "display-message hello")
            all <- server.hooks.all
          } yield all
        }
      val hooks = program.unsafeRunSync()
      assert(
        hooks
          .get("after-new-window")
          .exists(_.contains("display-message hello")),
        hooks
      )
    }
  }

  test("Options[F].get/set read as an OptionKey's own type") {
    OwnedTmux.use { fixture =>
      val program = Server
        .resource[IO](
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
        .use { server =>
          for {
            _ <- server.options.set(OptionKey.ESCAPE_TIME, Integer.valueOf(140))
            read <- server.options.get(OptionKey.ESCAPE_TIME)
          } yield read
        }
      assertEquals(program.unsafeRunSync(), Some(Integer.valueOf(140)))
    }
  }

  test(
    "captureServer returns Cats handles that stay bound to Server Execution"
  ) {
    OwnedTmux.use { fixture =>
      val escaped = Server
        .resource[IO](
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
        .use { server =>
          for {
            captured <- server.captureServer
            pane = captured.panes.head
            refreshed <- pane.refresh
            _ <- IO(assert(captured.sessions.nonEmpty))
            _ <- IO(assertEquals(refreshed.id, pane.id))
          } yield captured
        }
        .unsafeRunSync()
      val afterClose = escaped.panes.head.refresh.attempt.unsafeRunSync()
      assert(
        afterClose.left.exists(
          _.isInstanceOf[io.github.libtmux.exception.ServerClosedException]
        ),
        s"expected ServerClosedException after Server close, got $afterClose"
      )
    }
  }

  test("Pane[F].await evaluates a pure PaneState predicate") {
    import scala.concurrent.duration.*
    OwnedTmux.use { fixture =>
      val reason = Server
        .resource[IO](
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
        .use { server =>
          for {
            session <- server.newSession("cats-await-pure")
            pane = session.windows.head.panes.head
            woke <- pane.await(state => state.id == pane.id, 2.seconds)
          } yield woke
        }
        .unsafeRunSync()
      assertEquals(reason, io.github.libtmux.scaladsl.WakeReason.Signalled)
    }
  }

  test("Pane[F].watchText returns outcome and captured output") {
    import scala.concurrent.duration.*
    OwnedTmux.use { fixture =>
      val (first, second) = Server
        .resource[IO](
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
        .use { server =>
          for {
            session <- server.newSession("cats-watch-text")
            pane = session.windows.head.panes.head
            _ <- pane.sendLine("echo cats-watch-one")
            w1 <- pane.watchText("cats-watch-one", 5.seconds)
            _ <- pane.sendLine("echo cats-watch-two")
            w2 <- pane.watchText("cats-watch-two", 5.seconds, 25.millis)
          } yield (w1, w2)
        }
        .unsafeRunSync()
      assert(
        first.outcome == TextOutcome.Appeared ||
          first.outcome == TextOutcome.PresentAtEntry,
        s"unexpected first outcome: ${first.outcome}"
      )
      assert(
        first.output.exists(_.contains("cats-watch-one")),
        s"expected marker in first output: ${first.output}"
      )
      assert(
        second.outcome == TextOutcome.Appeared ||
          second.outcome == TextOutcome.PresentAtEntry,
        s"unexpected second outcome: ${second.outcome}"
      )
      assert(
        second.output.exists(_.contains("cats-watch-two")),
        s"expected marker in second output: ${second.output}"
      )
    }
  }

  test("Channel[F] exposes name and drain") {
    OwnedTmux.use { fixture =>
      val (name, first, second) = Server
        .resource[IO](
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
        .use { server =>
          val ch = server.channel("scala-w25-cats-ch")
          // Signal before draining: on tmux 3.3a a timed-out drain leaves a
          // dead waiter queued that absorbs the next signal on that channel.
          for {
            _ <- ch.signal
            a <- ch.drain
            a2 <- ch.drain
          } yield (ch.name, a, a2)
        }
        .unsafeRunSync()
      assertEquals(name, "scala-w25-cats-ch")
      assertEquals(first, true)
      assertEquals(second, false)
    }
  }

  test("Pane[F].runHere executes in an idle POSIX shell at its captured link") {
    import scala.concurrent.duration.*
    OwnedTmux.use { fixture =>
      val result = Server
        .resource[IO](
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
        .use { server =>
          for {
            session <- server.newSession(
              SessionSpec(
                name = Some("cats-run-here"),
                command = Seq("/bin/sh")
              )
            )
            pane = session.windows.head.panes.head
            ran <- pane.runHere("echo cats-here-ok", 5.seconds)
          } yield ran
        }
        .unsafeRunSync()
      assertEquals(result.exitStatus, Some(0))
      assert(
        result.output.exists(_.contains("cats-here-ok")),
        s"unexpected output: ${result.output}"
      )
    }
  }

  test(
    "Server[F].run(Seq, timeout) runs a dynamic argv sequence with a deadline"
  ) {
    import scala.concurrent.duration.*
    OwnedTmux.use { fixture =>
      val result = Server
        .resource[IO](
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
        .use { server =>
          for {
            _ <- server.newSession("cats-run-seq-timeout")
            ran <- server.run(
              Seq("list-sessions", "-F", "#{session_name}"),
              5.seconds
            )
          } yield ran
        }
        .unsafeRunSync()
      assert(
        result.stdout.contains("cats-run-seq-timeout"),
        s"unexpected stdout: ${result.stdout}"
      )
    }
  }

  test(
    "Pane[F].currentPath is F[Path] and stays readable after Server closes"
  ) {
    OwnedTmux.use { fixture =>
      val escapedPane = Server
        .resource[IO](
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
        .use { server =>
          for {
            session <- server.newSession("cats-current-path")
            pane = session.windows.head.panes.head
            path <- pane.currentPath
            _ <- IO(assert(path.isAbsolute, s"expected absolute path: $path"))
          } yield pane
        }
        .unsafeRunSync()
      val afterClose: java.nio.file.Path =
        escapedPane.currentPath.unsafeRunSync()
      assert(afterClose.isAbsolute, s"expected absolute path: $afterClose")
    }
  }
}
