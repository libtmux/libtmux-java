package io.github.libtmux.scaladsl.catseffect

import io.github.libtmux.exception.{DispatchException, ServerClosedException}
import cats.effect.{Deferred, IO}
import cats.effect.unsafe.implicits.global
import io.github.libtmux.{Server as JavaServer, ServerConfig}
import io.github.libtmux.transport.{
  CommandRequest,
  CommandResult,
  DispatchOutcome,
  TmuxTransport
}
import java.util.List
import java.time.Duration
import java.util.concurrent.{CompletableFuture, CountDownLatch, TimeUnit}
import java.util.concurrent.atomic.AtomicInteger
import munit.FunSuite
import scala.concurrent.duration.*
import scala.jdk.DurationConverters.*

final class LifecycleSuite extends FunSuite {
  private val config = ServerConfig.builder().build()
  private def event(value: CompletableFuture[Unit]): IO[Unit] =
    IO.fromCompletableFuture(IO.pure(value))

  private final class Transport(holdInterrupted: Boolean = false)
      extends TmuxTransport {
    val calls = new AtomicInteger()
    val closes = new AtomicInteger()
    val entered = new CompletableFuture[Unit]()
    val interrupted = new CompletableFuture[Unit]()
    val finished = new CompletableFuture[Unit]()
    val release = new CountDownLatch(1)
    val settle = new CountDownLatch(1)
    val cause = new IllegalArgumentException("preserve this cause")
    val failure = new DispatchException.Failed(
      "preserve this failure",
      DispatchOutcome.UNKNOWN,
      cause
    )
    @volatile var thread = ""
    @volatile var lastCommand: Vector[String] = Vector.empty

    override def execute(request: CommandRequest): CommandResult = {
      val first = request.commands().getFirst()
      if (
        first.size() == 3 && first
          .get(0) == "run-shell" && first.get(1) == "-C" &&
        first.get(2).startsWith("libtmux-version-")
      )
        return new CommandResult(
          1,
          List.of(),
          List.of(
            "unknown command: " + first
              .get(2)
              .stripSuffix("#{version}") + "3.7c"
          )
        )
      calls.incrementAndGet()
      thread = Thread.currentThread().getName
      lastCommand = Vector.from(
        scala.jdk.CollectionConverters
          .ListHasAsScala(
            request.commands().getLast()
          )
          .asScala
      )
      request.commands().getLast().getFirst() match {
        case "block" =>
          entered.complete(())
          try {
            if (!release.await(1, TimeUnit.SECONDS))
              throw new AssertionError("blocking producer was not interrupted")
          } catch {
            case problem: InterruptedException =>
              interrupted.complete(())
              if (holdInterrupted && !settle.await(1, TimeUnit.SECONDS))
                throw new AssertionError("cleanup was not released")
              finished.complete(())
              throw problem
          }
        case "unknown-block" =>
          entered.complete(())
          try {
            if (!release.await(1, TimeUnit.SECONDS))
              throw new AssertionError("blocking producer was not interrupted")
          } catch {
            case _: InterruptedException =>
              interrupted.complete(())
              Thread.currentThread().interrupt()
              throw failure
          }
        case "fail"    => throw failure
        case "nonzero" =>
          return new CommandResult(17, List.of("partial"), List.of("failure"))
        case _ => ()
      }
      new CommandResult(0, List.of(calls.get().toString), List.of())
    }
    override def close(): Unit = { closes.incrementAndGet(); () }
  }

  test(
    "effects are lazy, repeat work, preserve errors and leave borrowed Java open"
  ) {
    val transport = new Transport
    val java = JavaServer.using(config, transport)
    val program = Server
      .borrow[IO](java)
      .use { server =>
        val command = server.cmd(Vector("read"))
        for {
          _ <- IO(assertEquals(transport.calls.get(), 0))
          first <- command
          second <- command
          _ <- IO {
            assertEquals(first.stdout, Vector("1"))
            assertEquals(second.stdout, Vector("2"))
            assert(
              transport.thread.startsWith("io-compute-blocker-") ||
                transport.thread.startsWith("io-blocking-"),
              transport.thread
            )
          }
          failed <- server.cmd(Vector("fail")).attempt
          nonzero <- server.cmd(Vector("nonzero"))
          _ <- IO {
            assert(failed.left.toOption.exists(_ eq transport.failure))
            assertEquals(transport.failure.outcome(), DispatchOutcome.UNKNOWN)
            assert(transport.failure.getCause eq transport.cause)
            assertEquals(nonzero.exitCode, 17)
            assertEquals(nonzero.stdout, Vector("partial"))
            assertEquals(nonzero.stderr, Vector("failure"))
          }
        } yield command
      }
      .flatMap { escaped =>
        for {
          failed <- escaped.attempt
          _ <- IO {
            assert(failed.isLeft)
            assertEquals(transport.closes.get(), 0)
            assertEquals(java.cmd("read").exitCode(), 0)
          }
        } yield ()
      }
    program.timeout(1.second).unsafeToFuture()
  }

  test("canceling a dispatched call is still a cancellation") {
    val transport = new Transport
    val java = JavaServer.using(config, transport)
    val program = Server.borrow[IO](java).use { server =>
      for {
        running <- server.cmd(Vector("unknown-block")).start
        _ <- event(transport.entered)
        _ <- running.cancel
        _ <- event(transport.interrupted)
        outcome <- running.join
        _ <- IO(assert(outcome.isCanceled, outcome.toString))
      } yield ()
    }
    program.timeout(2.seconds).unsafeToFuture()
  }

  test(
    "canceling queued and dispatched calls restores admission for siblings"
  ) {
    val transport = new Transport
    val java = JavaServer.using(config, transport)
    Server
      .borrow[IO](java, maxConcurrentCalls = 1)
      .use { server =>
        for {
          first <- server.cmd(Vector("block")).start
          _ <- event(transport.entered)
          queuedStarted <- Deferred[IO, Unit]
          queued <- (queuedStarted.complete(()) *> server.cmd(
            Vector("queued")
          )).start
          _ <- queuedStarted.get
          _ <- queued.cancel
          _ <- IO(assertEquals(transport.calls.get(), 1))
          _ <- first.cancel
          _ <- event(transport.interrupted)
          firstOutcome <- first.join
          queuedOutcome <- queued.join
          sibling <- server.cmd(Vector("sibling"))
          _ <- IO {
            assert(firstOutcome.isCanceled)
            assert(queuedOutcome.isCanceled)
            assertEquals(sibling.stdout, Vector("2"))
          }
        } yield ()
      }
      .timeout(1.second)
      .unsafeToFuture()
  }

  test(
    "canceling a call queued on the permit never dispatches and does not leak it"
  ) {
    val transport = new Transport
    val java = JavaServer.using(config, transport)
    Server
      .borrow[IO](java, maxConcurrentCalls = 1)
      .use { server =>
        for {
          holder <- server.cmd(Vector("block")).start
          _ <- event(transport.entered)
          queued <- server.cmd(Vector("queued")).start
          // The sole permit is held by "holder", so "queued" has nowhere to run
          // except blocked acquiring it. A short race against its own join,
          // rather than a bare sleep, turns that into an assertion instead of
          // an assumption.
          stillQueued <- IO
            .race(queued.join, IO.sleep(200.millis))
            .map(_.isRight)
          _ <- IO(
            assert(
              stillQueued,
              "expected the second call to queue on the permit"
            )
          )
          canceled <- (queued.cancel *> queued.join).timeout(500.millis)
          _ <- IO {
            assert(canceled.isCanceled, canceled.toString)
            assertEquals(transport.calls.get(), 1)
          }
          _ <- IO(transport.release.countDown())
          _ <- holder.joinWithNever
          sibling <- server.cmd(Vector("sibling"))
          _ <- IO(assertEquals(sibling.stdout, Vector("2")))
        } yield ()
      }
      .timeout(1.second)
      .unsafeToFuture()
  }

  test(
    "canceling a running call interrupts it and frees its permit for a sibling"
  ) {
    val transport = new Transport
    val java = JavaServer.using(config, transport)
    Server
      .borrow[IO](java, maxConcurrentCalls = 1)
      .use { server =>
        for {
          running <- server.cmd(Vector("block")).start
          _ <- event(transport.entered)
          outcome <- (running.cancel *> running.join).timeout(500.millis)
          _ <- IO(assert(outcome.isCanceled, outcome.toString))
          _ <- event(transport.interrupted)
          sibling <- server.cmd(Vector("sibling"))
          _ <- IO(assertEquals(sibling.stdout, Vector("2")))
        } yield ()
      }
      .timeout(1.second)
      .unsafeToFuture()
  }

  test(
    "resource release cancels escaped operations before closing the facade"
  ) {
    val transport = new Transport
    val java = JavaServer.using(config, transport)
    Server
      .borrow[IO](java)
      .use { server =>
        for {
          fiber <- server.cmd(Vector("block")).start
          _ <- event(transport.entered)
        } yield fiber
      }
      .flatMap { fiber =>
        for {
          _ <- event(transport.interrupted)
          outcome <- fiber.join
          _ <- IO {
            assert(outcome.isCanceled)
            assertEquals(transport.closes.get(), 0)
            assertEquals(java.cmd("after-release").exitCode(), 0)
          }
        } yield ()
      }
      .timeout(1.second)
      .unsafeToFuture()
  }

  test("capacity one rejects shared waits before Java dispatch") {
    val transport = new Transport
    val java = JavaServer.using(config, transport)
    Server
      .borrow[IO](java, maxConcurrentCalls = 1)
      .use { server =>
        server
          .channel("capacity")
          .await(Duration.ofMillis(500).toScala)
          .attempt
          .map { outcome =>
            assert(
              outcome.left.toOption.exists(_.getMessage.contains("capacity"))
            )
            assertEquals(transport.calls.get(), 0)
          }
      }
      .timeout(1.second)
      .unsafeToFuture()
  }

  test("Server.cmd and run snapshot argv eagerly before execution") {
    val transport = new Transport
    val java = JavaServer.using(config, transport)
    var backing = "before"
    val unstable: Seq[String] = new scala.collection.immutable.Seq[String] {
      def apply(i: Int): String = if (i == 0) backing else "arg"
      def length: Int = 2
      def iterator: Iterator[String] = Iterator(backing, "arg")
    }
    Server
      .borrow[IO](java)
      .use { server =>
        val cmdIo = server.cmd(unstable)
        backing = "after-cmd"
        val runIo = server.run(unstable)
        backing = "after-run"
        for {
          _ <- cmdIo
          cmdSeen = transport.lastCommand
          _ <- runIo
          runSeen = transport.lastCommand
          _ <- IO {
            assertEquals(cmdSeen, Vector("before", "arg"))
            assertEquals(runSeen, Vector("after-cmd", "arg"))
          }
        } yield ()
      }
      .timeout(1.second)
      .unsafeToFuture()
  }

  test("closed scope rejects empty cmd and run with ServerClosedException") {
    val transport = new Transport
    val java = JavaServer.using(config, transport)
    Server
      .borrow[IO](java)
      .use(IO.pure)
      .flatMap { server =>
        for {
          c1 <- server.cmd(Seq.empty[String]).attempt
          c2 <- server.cmd(Seq.empty[String], 1.second).attempt
          r1 <- server.run(Seq.empty[String]).attempt
          r2 <- server.run(Seq.empty[String], 1.second).attempt
          _ <- IO {
            Vector(c1, c2, r1, r2).foreach {
              case Left(err: ServerClosedException) =>
                assertEquals(err.outcome(), DispatchOutcome.NOT_DISPATCHED)
              case other =>
                fail(s"expected ServerClosedException, got $other")
            }
            assertEquals(transport.calls.get(), 0)
          }
        } yield ()
      }
      .timeout(1.second)
      .unsafeToFuture()
  }

  test("failed acquisition is lazy and leaves a borrowed owner usable") {
    val transport = new Transport
    val java = JavaServer.using(config, transport)
    val scalaConfig = io.github.libtmux.scaladsl.ServerConfig.fromJava(config)
    val borrowed = Server.borrow[IO](java, maxConcurrentCalls = 0)
    val owned = Server.resource[IO](scalaConfig, maxConcurrentCalls = -1)
    val program = for {
      _ <- IO(assertEquals(transport.calls.get(), 0))
      borrowedFailure <- borrowed.use(_ => IO.unit).attempt
      ownedFailure <- owned.use(_ => IO.unit).attempt
      _ <- IO {
        assert(
          borrowedFailure.left.toOption.exists(
            _.isInstanceOf[IllegalArgumentException]
          )
        )
        assert(
          ownedFailure.left.toOption.exists(
            _.isInstanceOf[IllegalArgumentException]
          )
        )
        assertEquals(transport.closes.get(), 0)
        assertEquals(java.cmd("after-failed-acquisition").exitCode(), 0)
      }
      _ <- Server.borrow[IO](java, maxConcurrentCalls = 5).use(_.isAlive)
    } yield ()
    program.timeout(1.second).unsafeToFuture()
  }

  test("failed use cancels running calls before propagating its cause") {
    val transport = new Transport
    val java = JavaServer.using(config, transport)
    val expected = new IllegalStateException("failed body")
    Server
      .borrow[IO](java)
      .use { server =>
        for {
          _ <- server.cmd(Vector("block")).start
          _ <- event(transport.entered)
          _ <- IO.raiseError[Unit](expected)
        } yield ()
      }
      .attempt
      .flatMap { result =>
        IO {
          assert(result.left.toOption.exists(_ eq expected))
          assert(transport.finished.isDone)
          assertEquals(transport.closes.get(), 0)
        }
      }
      .timeout(1.second)
      .unsafeToFuture()
  }

  test(
    "cancellation during finalization waits for interrupted work to finish"
  ) {
    val transport = new Transport(holdInterrupted = true)
    val java = JavaServer.using(config, transport)
    Server
      .borrow[IO](java)
      .allocated
      .flatMap { case (server, close) =>
        val program = for {
          operation <- server.cmd(Vector("block")).start
          _ <- event(transport.entered)
          finalizer <- close.start
          _ <- event(transport.interrupted)
          cancelFinalizer <- finalizer.cancel.start
          rejected <- server.cmd(Vector("after-close-started")).attempt
          _ <- IO {
            assert(rejected.isLeft)
            assertEquals(transport.calls.get(), 1)
            assert(!transport.finished.isDone)
            transport.settle.countDown()
          }
          _ <- cancelFinalizer.joinWithNever
          _ <- finalizer.join
          outcome <- operation.join
          _ <- IO {
            assert(outcome.isCanceled)
            assert(transport.finished.isDone)
            assertEquals(transport.closes.get(), 0)
          }
        } yield ()
        program.guarantee(IO(transport.settle.countDown()) *> close)
      }
      .timeout(1.second)
      .unsafeToFuture()
  }

  test(
    "a caller masking cancellation can finish when its server scope closes"
  ) {
    val transport = new Transport
    val java = JavaServer.using(config, transport)
    Server
      .borrow[IO](java)
      .allocated
      .flatMap { case (server, close) =>
        val program = for {
          operation <- IO
            .uncancelable(_ => server.cmd(Vector("block")).attempt)
            .start
          _ <- event(transport.entered)
          _ <- close
          outcome <- operation.join
          _ <- outcome match {
            case cats.effect.Outcome.Succeeded(result) =>
              result.map(value => {
                val err = value.left.toOption
                assert(
                  err.exists(_.isInstanceOf[ServerClosedException]),
                  s"expected ServerClosedException, got $err"
                )
                assertEquals(
                  err.get.asInstanceOf[ServerClosedException].outcome(),
                  DispatchOutcome.UNKNOWN
                )
              })
            case other =>
              IO(fail("masked caller did not receive closure: " + other))
          }
        } yield ()
        program.guarantee(close)
      }
      .timeout(1.second)
      .unsafeToFuture()
  }

  test(
    "a queued masked caller receives NOT_DISPATCHED when its server scope closes"
  ) {
    val transport = new Transport
    val java = JavaServer.using(config, transport)
    Server
      .borrow[IO](java, maxConcurrentCalls = 1)
      .allocated
      .flatMap { case (server, close) =>
        val program = for {
          holder <- server.cmd(Vector("block")).start
          _ <- event(transport.entered)
          queued <- IO
            .uncancelable(_ => server.cmd(Vector("queued")).attempt)
            .start
          _ <- awaitQueued(server)
          _ <- close
          outcome <- queued.join
          _ <- outcome match {
            case cats.effect.Outcome.Succeeded(result) =>
              result.map { value =>
                val err = value.left.toOption
                assert(
                  err.exists(_.isInstanceOf[ServerClosedException]),
                  s"expected ServerClosedException, got $err"
                )
                assertEquals(
                  err.get.asInstanceOf[ServerClosedException].outcome(),
                  DispatchOutcome.NOT_DISPATCHED
                )
              }
            case other =>
              IO(fail("queued masked caller did not receive closure: " + other))
          }
          _ <- holder.join.void
        } yield ()
        program.guarantee(close)
      }
      .timeout(2.seconds)
      .unsafeToFuture()
  }

  test(
    "reusing one F value concurrently isolates entered tracking per execution"
  ) {
    val transport = new Transport
    val java = JavaServer.using(config, transport)
    Server
      .borrow[IO](java, maxConcurrentCalls = 1)
      .allocated
      .flatMap { case (server, close) =>
        val shared = server.cmd(Vector("block"))
        val program = for {
          holder <- shared.start
          _ <- event(transport.entered)
          queued <- IO.uncancelable(_ => shared.attempt).start
          _ <- awaitQueued(server)
          _ <- close
          outcome <- queued.join
          _ <- outcome match {
            case cats.effect.Outcome.Succeeded(result) =>
              result.map { value =>
                val err = value.left.toOption
                assert(
                  err.exists(_.isInstanceOf[ServerClosedException]),
                  s"expected ServerClosedException, got $err"
                )
                assertEquals(
                  err.get.asInstanceOf[ServerClosedException].outcome(),
                  DispatchOutcome.NOT_DISPATCHED
                )
              }
            case other =>
              IO(fail("queued reused caller did not receive closure: " + other))
          }
          _ <- holder.join.void
        } yield ()
        program.guarantee(close)
      }
      .timeout(2.seconds)
      .unsafeToFuture()
  }

  test(
    "shared wait on a closed capacity-one server reports ServerClosedException"
  ) {
    val transport = new Transport
    val java = JavaServer.using(config, transport)
    Server
      .borrow[IO](java, maxConcurrentCalls = 1)
      .allocated
      .flatMap { case (server, close) =>
        close *> server
          .channel("closed-capacity")
          .await(Duration.ofMillis(500).toScala)
          .attempt
          .map { outcome =>
            val err = outcome.left.toOption
            assert(
              err.exists(_.isInstanceOf[ServerClosedException]),
              s"expected ServerClosedException, got $err"
            )
            assertEquals(
              err.get.asInstanceOf[ServerClosedException].outcome(),
              DispatchOutcome.NOT_DISPATCHED
            )
            assertEquals(transport.calls.get(), 0)
          }
      }
      .timeout(1.second)
      .unsafeToFuture()
  }

  test(
    "Server.run rejects empty Seq before acquiring a permit or dispatching"
  ) {
    val transport = new Transport
    val java = JavaServer.using(config, transport)
    Server
      .borrow[IO](java, maxConcurrentCalls = 1)
      .use { server =>
        for {
          holder <- server.cmd(Vector("block")).start
          _ <- event(transport.entered)
          callsBefore = transport.calls.get()
          outcome <- server.run(Seq.empty[String]).attempt.timeout(200.millis)
          outcomeTimed <- server
            .run(Seq.empty[String], 1.second)
            .attempt
            .timeout(200.millis)
          cmdOutcome <- server
            .cmd(Seq.empty[String])
            .attempt
            .timeout(200.millis)
          cmdOutcomeTimed <- server
            .cmd(Seq.empty[String], 1.second)
            .attempt
            .timeout(200.millis)
          _ <- holder.cancel
          _ <- IO {
            assert(
              outcome.left.toOption.exists(
                _.isInstanceOf[IllegalArgumentException]
              ),
              s"expected IllegalArgumentException, got $outcome"
            )
            assert(
              outcomeTimed.left.toOption.exists(
                _.isInstanceOf[IllegalArgumentException]
              ),
              s"expected IllegalArgumentException, got $outcomeTimed"
            )
            assert(
              cmdOutcome.left.toOption.exists(
                _.isInstanceOf[IllegalArgumentException]
              ),
              s"expected IllegalArgumentException, got $cmdOutcome"
            )
            assert(
              cmdOutcomeTimed.left.toOption.exists(
                _.isInstanceOf[IllegalArgumentException]
              ),
              s"expected IllegalArgumentException, got $cmdOutcomeTimed"
            )
            assertEquals(transport.calls.get(), callsBefore)
          }
        } yield ()
      }
      .timeout(2.seconds)
      .unsafeToFuture()
  }

  private def awaitQueued(server: Server[IO]): IO[Unit] = {
    def loop(remaining: FiniteDuration): IO[Unit] =
      server.execution.queuedCount.flatMap {
        case n if n > 0L                => IO.unit
        case _ if remaining <= 0.millis =>
          IO.raiseError(new AssertionError("expected a queued fiber"))
        case _ =>
          IO.sleep(5.millis) >> loop(remaining - 5.millis)
      }
    loop(1.second)
  }
}
