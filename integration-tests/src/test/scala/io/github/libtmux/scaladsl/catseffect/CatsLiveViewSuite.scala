package io.github.libtmux.scaladsl.catseffect

import cats.effect.IO
import cats.effect.unsafe.implicits.global
import io.github.libtmux.scaladsl.fixture.OwnedTmux
import munit.FunSuite
import scala.concurrent.duration.*

/** The Cats module's live view: a `Signal` over Java's own `ServerMirror`,
  * whose background listener fiber's outcome is observed and surfaced through
  * [[LiveView#cause]] rather than discarded.
  */
final class CatsLiveViewSuite extends FunSuite {

  test(
    "LiveView's signal advances on a real window creation, and cause stays None while live"
  ) {
    OwnedTmux.use { fixture =>
      val program = Server
        .resource[IO](
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
        .use { server =>
          for {
            session <- server.newSession("live-cats")
            result <- LiveView.attach[IO](session, 10.seconds, 5.seconds).use {
              live =>
                for {
                  initial <- live.current
                  fromSignal <- live.signal.get
                  _ <- IO(assert(initial.epoch <= fromSignal.epoch))
                  initialCapture <- live.currentCapture
                  _ <- IO(assert(initialCapture.epoch >= initial.epoch))
                  _ <- IO(
                    assert(
                      initialCapture.capture.sessions.exists(_.id == session.id)
                    )
                  )
                  _ <- IO.blocking(
                    session.underlying.asJava.newWindow("second")
                  )
                  observed <- live.signal.discrete
                    .filter(_.epoch > initial.epoch)
                    .take(1)
                    .compile
                    .lastOrError
                    .timeoutTo(
                      20.seconds,
                      IO.raiseError(
                        new AssertionError("no newer view within 20s")
                      )
                    )
                  after <- live
                    .updatesAfter(initial.epoch)
                    .take(1)
                    .compile
                    .lastOrError
                    .timeoutTo(
                      20.seconds,
                      IO.raiseError(
                        new AssertionError(
                          "no view from updatesAfter within 20s"
                        )
                      )
                    )
                  cause <- live.cause
                  ended <- live.isEnded
                } yield (
                  initial,
                  observed,
                  after,
                  cause,
                  ended,
                  live.asJava.current().epoch()
                )
            }
          } yield result
        }
      // A live view is managed control: below tmux 3.7 it is refused before attaching.
      if (!fixture.supportsControl) {
        intercept[io.github.libtmux.exception.UnsupportedFeatureException](
          program.unsafeRunSync()
        )
        assert(fixture.server.clients().isEmpty())
      } else {
        val (initial, observed, after, cause, ended, javaEpoch) =
          program.unsafeRunSync()
        assert(
          observed.epoch > initial.epoch,
          s"expected a newer epoch, got ${observed.epoch} after ${initial.epoch}"
        )
        assert(
          after.epoch > initial.epoch,
          s"expected updatesAfter epoch > ${initial.epoch}, got ${after.epoch}"
        )
        assertEquals(
          observed.snapshot.windows.size,
          initial.snapshot.windows.size + 1
        )
        assertEquals(cause, None)
        assert(!ended)
        assert(javaEpoch >= initial.epoch)
      }
    }
  }

  test("LiveView.attach accepts a direct-style Session") {
    OwnedTmux.use { fixture =>
      assume(
        fixture.supportsControl,
        "managed control requires tmux 3.7+"
      )
      scala.util.Using.resource(
        io.github.libtmux.scaladsl.Server.open(
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
      ) { directServer =>
        val session = directServer.newSession("live-cats-direct")
        val (observed, escapedCapture) = LiveView
          .attach[IO](session, 10.seconds, 5.seconds, maxConcurrentCalls = 2)
          .use { live =>
            for {
              v <- live.signal.get
              c <- live.currentCapture
            } yield (v, c)
          }
          .timeout(10.seconds)
          .unsafeRunSync()
        assert(observed.snapshot.sessions.exists(_.id == session.id))
        val afterClose =
          escapedCapture.capture.panes.head.refresh.attempt.unsafeRunSync()
        assert(
          afterClose.left.exists(
            _.isInstanceOf[io.github.libtmux.exception.ServerClosedException]
          ),
          s"expected ServerClosedException after LiveView close, got $afterClose"
        )
      }
    }
  }

  test("LiveView.attach(Session[F]) rejects a closed Server scope") {
    OwnedTmux.use { fixture =>
      assume(
        fixture.supportsControl,
        "managed control requires tmux 3.7+"
      )
      val escaped = Server
        .resource[IO](
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
        .use(_.newSession("live-cats-closed"))
        .unsafeRunSync()
      val afterClose = LiveView
        .attach[IO](escaped)
        .use(_ => IO.unit)
        .attempt
        .timeout(5.seconds)
        .unsafeRunSync()
      assert(
        afterClose.left.exists(
          _.isInstanceOf[io.github.libtmux.exception.ServerClosedException]
        ),
        s"expected ServerClosedException after Server close, got $afterClose"
      )
    }
  }

  test(
    "LiveView propagates background anchor-session loss to cause and updates"
  ) {
    OwnedTmux.use { fixture =>
      assume(
        fixture.supportsControl,
        "managed control requires tmux 3.7+"
      )
      val program = Server
        .resource[IO](
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
        .use { server =>
          for {
            anchor <- server.newSession("live-cats-ephemeral")
            result <- LiveView.attach[IO](anchor, 10.seconds, 5.seconds).use {
              live =>
                for {
                  _ <- anchor.kill
                  streamResult <- live.updates.compile.drain.attempt.timeout(
                    15.seconds
                  )
                  ended <- live.isEnded
                  cause <- live.cause
                } yield (streamResult, ended, cause)
            }
          } yield result
        }
      val (streamResult, ended, cause) = program.unsafeRunSync()
      assert(ended, "expected LiveView.isEnded to be true after anchor kill")
      assert(
        streamResult.isLeft,
        s"expected LiveView.updates to fail after anchor kill, got $streamResult"
      )
      assert(
        cause.exists(
          _.isInstanceOf[io.github.libtmux.exception.TargetGoneException]
        ),
        s"expected TargetGoneException in LiveView.cause, got $cause"
      )
      assertEquals(streamResult.left.toOption, cause)
    }
  }
}
