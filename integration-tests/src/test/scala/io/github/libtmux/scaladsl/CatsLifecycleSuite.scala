package io.github.libtmux.scaladsl

import io.github.libtmux.exception.ServerClosedException
import cats.effect.IO
import cats.effect.unsafe.implicits.global
import io.github.libtmux.{Server as JavaServer, WakeReason as JavaWakeReason}
import io.github.libtmux.scaladsl.catseffect.*
import io.github.libtmux.scaladsl.fixture.OwnedTmux
import io.github.libtmux.transport.{
  CommandRequest,
  CommandResult,
  DispatchOutcome,
  ProcessTransport,
  TmuxTransport
}
import java.time.Duration
import java.util.List
import java.util.concurrent.atomic.{AtomicInteger, AtomicReference}
import munit.FunSuite
import scala.concurrent.duration.*
import scala.jdk.CollectionConverters.*
import scala.jdk.DurationConverters.*

final class CatsLifecycleSuite extends FunSuite {
  private val deadline = Duration.ofMillis(800)

  // Cats operations take FiniteDuration; fixture.server's raw Java calls keep java.time.Duration.
  private val deadlineFD: FiniteDuration = deadline.toScala

  private def shellWord(value: String): String =
    "'" + value.replace("'", "'\"'\"'") + "'"

  private final class SignaledTransport(delegate: ProcessTransport)
      extends TmuxTransport {
    val waits = new AtomicInteger()
    val closes = new AtomicInteger()
    val failure = new AtomicReference[Option[ServerClosedException]](None)
    override def execute(request: CommandRequest): CommandResult =
      delegate.execute(request)
    override def executeWaiting(request: CommandRequest): CommandResult = {
      val number = waits.incrementAndGet()
      val commands = List.of("wait-for", "-S", s"dispatched-$number") +:
        request.commands().asScala.toVector
      try {
        delegate.executeWaiting(
          new CommandRequest(
            request.endpoint(),
            commands.asJava,
            request.timeout(),
            request.input()
          )
        )
      } catch {
        case problem: ServerClosedException =>
          failure.set(Some(problem))
          throw problem
      }
    }
    override def close(): Unit = { closes.incrementAndGet(); delegate.close() }
  }

  test(
    "shared waits retain signal capacity and cancellation releases live clients"
  ) {
    OwnedTmux.use { fixture =>
      val transport =
        fixture.own(new SignaledTransport(new ProcessTransport(2)))
      val java = fixture.own(
        JavaServer.using(
          fixture.config,
          transport
        )
      )
      val program = Server
        .borrow[IO](java, maxConcurrentCalls = 2)
        .use { server =>
          for {
            first <- server.channel("first").await(deadlineFD).start
            ready <- IO.interruptible(
              fixture.server.channel("dispatched-1").await(deadline)
            )
            _ <- IO(assertEquals(ready, JavaWakeReason.SIGNALLED))
            queued <- server.channel("second").await(deadlineFD).start
            _ <- server.channel("first").signal
            firstResult <- first.joinWithNever
            _ <- IO(assertEquals(firstResult, WakeReason.Signalled))
            secondReady <- IO.interruptible(
              fixture.server.channel("dispatched-2").await(deadline)
            )
            _ <- IO(assertEquals(secondReady, JavaWakeReason.SIGNALLED))
            _ <- queued.cancel
            canceled <- queued.join
            sessions <- server.sessions
            _ <- IO {
              assert(canceled.isCanceled)
              assert(sessions.nonEmpty)
            }
          } yield sessions.head
        }
        .flatMap { escaped =>
          for {
            closed <- escaped.refresh.attempt
            _ <- IO {
              assert(closed.isLeft)
              assertEquals(transport.closes.get(), 0)
              assert(java.isAlive())
            }
          } yield ()
        }
      program.timeout(5.seconds).unsafeRunSync()
    }
  }

  test("owned release cancels live escaped waits and preserves the daemon") {
    OwnedTmux.use { fixture =>
      Server
        .resource[IO](
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
        .use { server =>
          for {
            session <- server.newSession(
              io.github.libtmux.scaladsl.SessionSpec(
                name = Some("cats-owned-shell"),
                command = Seq("sh")
              )
            )
            pane = session.activePane.get
            _ <- pane.sendLine("printf '%s\\n' cats-owned-marker")
            captured <- pane.awaitText("cats-owned-marker", deadlineFD)
            _ <- IO(
              assert(
                Set(TextOutcome.Appeared, TextOutcome.PresentAtEntry)(
                  captured
                )
              )
            )
            fiber <- server
              .cmd(
                Vector(
                  "if-shell",
                  "-F",
                  "1",
                  "wait-for -S owned-escaped-ready ; wait-for owned-escaped"
                ),
                deadlineFD
              )
              .start
            ready <- IO.interruptible(
              fixture.server.channel("owned-escaped-ready").await(deadline)
            )
            _ <- IO(assertEquals(ready, JavaWakeReason.SIGNALLED))
          } yield fiber
        }
        .flatMap { fiber =>
          fiber.join.flatMap { outcome =>
            IO {
              assert(outcome.isCanceled)
              assert(fixture.server.isAlive())
            }
          }
        }
        .timeout(5.seconds)
        .unsafeRunSync()
    }
  }

  test("cancelling dispatched shell work does not roll back its daemon job") {
    OwnedTmux.use { fixture =>
      val command =
        fixture.config.endpointCommand().asScala.map(shellWord).mkString(" ")
      val script =
        s"$command wait-for -S cats-shell-started; " +
          s"$command wait-for cats-shell-release; " +
          s"$command wait-for -S cats-shell-completed"
      Server
        .resource[IO](
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
        .use { server =>
          for {
            operation <- server
              .cmd(Vector("run-shell", script), deadlineFD)
              .start
            started <- IO.interruptible(
              fixture.server.channel("cats-shell-started").await(deadline)
            )
            _ <- IO(assertEquals(started, JavaWakeReason.SIGNALLED))
            _ <- operation.cancel
            outcome <- operation.join
            _ <- IO(assert(outcome.isCanceled))
            _ <- IO.interruptible(
              fixture.server.channel("cats-shell-release").signal()
            )
            completed <- IO.interruptible(
              fixture.server.channel("cats-shell-completed").await(deadline)
            )
            sessions <- server.sessions
            _ <- IO {
              assertEquals(completed, JavaWakeReason.SIGNALLED)
              assert(sessions.nonEmpty)
            }
          } yield ()
        }
        .timeout(1.second)
        .unsafeRunSync()
    }
  }

  test(
    "partial resource acquisition closes the client and preserves its cause"
  ) {
    OwnedTmux.use { fixture =>
      val acquired = new AtomicReference[Option[JavaServer]](None)
      val expected = new IllegalStateException("failed after acquisition")
      val resource = Server
        .resource[IO](
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
        .evalMap { server =>
          IO(acquired.set(Some(server.asJava))) *> server.sessions *>
            IO.raiseError[Unit](expected)
        }
      val result =
        resource.use(_ => IO.unit).attempt.timeout(1.second).unsafeRunSync()
      assert(result.left.toOption.exists(_ eq expected))
      val java = acquired.get().get
      intercept[IllegalStateException](java.cmd("list-sessions"))
      assert(fixture.server.isAlive())
    }
  }

  test(
    "a borrowed owner closing a dispatched wait preserves its Java failure"
  ) {
    OwnedTmux.use { fixture =>
      val transport =
        fixture.own(new SignaledTransport(new ProcessTransport(2)))
      val java = fixture.own(
        JavaServer.using(
          fixture.config,
          transport
        )
      )
      Server
        .borrow[IO](java, maxConcurrentCalls = 2)
        .use { server =>
          for {
            operation <- server
              .channel("owner-closes")
              .await(deadlineFD)
              .attempt
              .start
            ready <- IO.interruptible(
              fixture.server.channel("dispatched-1").await(deadline)
            )
            _ <- IO(assertEquals(ready, JavaWakeReason.SIGNALLED))
            _ <- IO.blocking(transport.close())
            result <- operation.joinWithNever
            independent <- IO.interruptible(fixture.server.sessions())
            _ <- IO {
              val javaFailure = transport.failure.get().get
              assert(result.left.toOption.exists(_ eq javaFailure))
              assertEquals(javaFailure.outcome(), DispatchOutcome.UNKNOWN)
              assert(!independent.isEmpty)
              assertEquals(transport.closes.get(), 1)
            }
          } yield ()
        }
        .timeout(1.second)
        .unsafeRunSync()
      assertEquals(transport.closes.get(), 1)
    }
  }

  test("capacity one permits Pane.run through ordinary admission") {
    OwnedTmux.use { fixture =>
      val program = Server
        .resource[IO](
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config),
          maxConcurrentCalls = 1
        )
        .use { server =>
          for {
            session <- server.newSession("run-cap1")
            pane = session.windows.head.panes.head
            ran <- pane.run("echo cap1-ok", 5.seconds)
          } yield ran
        }
      val ran = program.unsafeRunSync()
      assert(ran.succeeded, s"expected Pane.run to succeed, got $ran")
      assertEquals(ran.output.mkString("\n").trim, "cap1-ok")
    }
  }

  test("Server.within shares execution and rejects calls after scope closes") {
    OwnedTmux.use { fixture =>
      val program = Server
        .resource[IO](
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config),
          maxConcurrentCalls = 2
        )
        .use { server =>
          val bounded = server.within(5.seconds)
          bounded.sessions.map(sessions => (bounded, sessions.nonEmpty))
        }
        .flatMap { case (escaped, hadSessions) =>
          escaped.sessions.attempt.map(after => (hadSessions, after))
        }
      val (hadSessions, after) = program.unsafeRunSync()
      assert(hadSessions)
      assert(
        after.left.exists(_.isInstanceOf[ServerClosedException]),
        s"expected ServerClosedException after close, got $after"
      )
    }
  }
}
