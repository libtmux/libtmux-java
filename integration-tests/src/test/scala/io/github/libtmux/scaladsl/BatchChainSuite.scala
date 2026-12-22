package io.github.libtmux.scaladsl

import io.github.libtmux.exception.{
  DispatchException,
  ServerClosedException,
  TargetGoneException
}
import cats.effect.IO
import cats.effect.unsafe.implicits.global
import cats.syntax.all.*
import io.github.libtmux.{
  Server => JavaServer,
  SessionSpec,
  WakeReason => JavaWakeReason
}
import io.github.libtmux.junit5.NamedServerFixture
import io.github.libtmux.scaladsl.fixture.OwnedTmux
import io.github.libtmux.transport.{
  CommandRequest,
  CommandResult => JavaCommandResult,
  DispatchOutcome,
  OperationReport,
  ProcessTransport,
  TmuxTransport
}
import java.nio.file.Files
import java.time.Duration
import java.util.concurrent.{ExecutionException, FutureTask, TimeUnit}
import java.util.concurrent.atomic.AtomicInteger
import munit.FunSuite
import scala.concurrent.duration.FiniteDuration
import scala.jdk.CollectionConverters.*
import scala.jdk.DurationConverters.*

/** Verifies immutable `Batch` and `CommandChain` plans on both the direct
  * facade and `catseffect.Batch`/`catseffect.CommandChain`: each run builds and
  * dispatches a fresh Java plan, preserving order, output rows, and unproven
  * failure reports, while cancelling one Cats run never affects a concurrent
  * one.
  */
final class BatchChainSuite extends FunSuite {
  private val deadline = Duration.ofMillis(800)
  private val deadlineFD: FiniteDuration = deadline.toScala

  test(
    "batches preserve order, output rows and unproven Java failure reports"
  ) {
    OwnedTmux.use { fixture =>
      val server = Server.adopt(fixture.server)
      val pane = server.panes().head
      val batch = pane.batch
        .add("display-message", "-p", "first; still one argument")
        .add(Vector("capture-pane", "-p", "-t", pane.info.id.value))
        .add("display-message", "-p", "last")
      assertEquals(batch.size, 3)
      assert(batch.length > 0)
      val result = batch.run()
      assert(result.succeeded)
      assertEquals(
        result.operations.map(_.outcome),
        Vector.fill(3)(OperationOutcome.Complete)
      )
      assertEquals(
        result.operations.head.stdout,
        Vector("first; still one argument")
      )
      assert(result.operations(1).stdout.nonEmpty)
      assert(result.operations(1).stdout.forall(_.isEmpty))
      assertEquals(pane.capture(), Vector.empty[String])
      assertEquals(
        result.operations.last.stdout,
        Vector("last")
      )
      assertEquals(result.failure, None)

      val runtime = server.batch
        .add("display-message", "-p", "before")
        .add("select-window", "-t", "__scala_batch_missing__")
        .add("display-message", "-p", "after")
        .run()
      assertEquals(
        runtime.operations.map(_.outcome),
        Vector(
          OperationOutcome.Complete,
          OperationOutcome.Failed,
          OperationOutcome.Skipped
        )
      )
      assertEquals(
        runtime.operations.head.stdout,
        Vector("before")
      )
      assertEquals(
        runtime.failure.map(_.argv.head),
        Some("select-window")
      )

      val rejected = server.batch
        .add("set-option", "-g", "@scala-batch-parse", "must-not-run")
        .add("no-such-scala-batch-command")
        .add("display-message", "-p", "after")
        .run()
      assert(!rejected.succeeded)
      assertEquals(
        rejected.operations.map(_.outcome),
        Vector(
          OperationOutcome.Failed,
          OperationOutcome.Skipped,
          OperationOutcome.Skipped
        )
      )
      assertEquals(
        rejected.failure.map(_.argv.head),
        Some("set-option")
      )
      assert(
        rejected.operations.head.stderr
          .exists(_.contains("no-such-scala-batch-command"))
      )
      assertEquals(
        server.cmd("show-options", "-gqv", "@scala-batch-parse").stdout,
        Vector.empty[String]
      )
      assertEquals(
        server.cmd("display-message", "-p", "following").stdout,
        Vector("following")
      )
      // A second, throwaway client: Server.adopt transfers ownership, so
      // closing server here would close the fixture's daemon connection out from under its own
      // teardown. This proves the same "closed transport fails a batch built before the close"
      // behavior against a client this test owns instead.
      val throwaway = fixture.own(
        Server.open(
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
      )
      val escaped = throwaway.batch.add("display-message", "-p", "closed")
      throwaway.close()
      val err = intercept[ServerClosedException](escaped.run())
      assertEquals(err.outcome(), DispatchOutcome.NOT_DISPATCHED)
    }
  }

  test("chains act on the windows and panes created by preceding steps") {
    OwnedTmux.use { fixture =>
      val server = Server.adopt(fixture.server)
      val original = server.windows().head.info.context
      val result = server.chain
        .newWindow("created")
        .splitLeftRight
        .renameWindow("renamed")
        .arrange("even-horizontal")
        .step("select-pane", "-T", "chain-target")
        .step(Vector("display-message", "-p", "#{pane_id}"))
        .run()
      assert(result.succeeded)
      val created = server.windows().find(_.info.name == "renamed").get
      assert(!created.info.context.equals(original))
      assertEquals(created.panes.size, 2)
      assertEquals(
        result.operations.last.stdout,
        Vector(created.activePane.get.info.id.value)
      )
      assertEquals(
        created.activePane.get.expand("#{pane_title}"),
        "chain-target"
      )
      val prefix =
        fixture.config.endpointCommand().asScala.map(shell).mkString(" ")
      assert(
        server.chain.splitTopBottom
          .sendLine(prefix + " wait-for -S chain-line")
          .run()
          .succeeded
      )
      assertEquals(
        server.channel("chain-line").await(deadlineFD),
        WakeReason.Signalled
      )
      assertEquals(
        server.windows().find(_.info.name == "renamed").get.panes.size,
        3
      )
      val failed = server.chain
        .newWindow("partial")
        .step("select-pane", "-t", "__scala_chain_missing__")
        .newWindow("unreachable")
        .run()
      assertEquals(
        failed.operations.map(_.outcome),
        Vector(
          OperationOutcome.Complete,
          OperationOutcome.Failed,
          OperationOutcome.Skipped
        )
      )
      assert(server.windows().exists(_.info.name == "partial"))
      assert(!server.windows().exists(_.info.name == "unreachable"))
      val invalidChain = server.chain.arrange("not-a-layout")
      intercept[IllegalArgumentException](
        invalidChain.run()
      )
    }
  }

  test(
    "pane batches retain the captured incarnation guard across replacement"
  ) {
    OwnedTmux.use { fixture =>
      val server = Server.adopt(fixture.server)
      val pane = server.panes().head
      val batch =
        pane.batch.add("set-option", "-g", "@replacement", "must-not-run")
      fixture.server.killServer()
      fixture.serverProcess.onExit().get(800, TimeUnit.MILLISECONDS)
      fixture.server.newSession(
        SessionSpec.builder().named("replacement").running("cat").build()
      )
      fixture.own(
        NamedServerFixture.own(
          fixture.server,
          fixture.socket,
          fixture.directory
        )
      )
      assert(server.panes().head.info.id.equals(pane.info.id))
      intercept[TargetGoneException](batch.run())
      assertEquals(
        server.cmd("show-options", "-gqv", "@replacement").stdout,
        Vector.empty[String]
      )
    }
  }

  test(
    "process batches await deferred work without blocking following requests"
  ) {
    OwnedTmux.use { fixture =>
      val server = Server.adopt(fixture.server)
      val prefix =
        fixture.config.endpointCommand().asScala.map(shell).mkString(" ")
      val marker = fixture.directory.resolve("batch-completed")
      val script = prefix + " wait-for -S batch-entered; " + prefix +
        " wait-for batch-release; : > " + shell(marker.toString)
      val (worker, result) = start(
        server.batch
          .add("run-shell", script)
          .add("display-message", "-p", "after-deferred")
          .run()
      )
      try {
        assertEquals(
          server.channel("batch-entered").await(deadlineFD),
          WakeReason.Signalled
        )
        assert(!result.isDone)
        assert(!Files.exists(marker))
        assertEquals(
          server.cmd("display-message", "-p", "following").stdout,
          Vector("following")
        )
        server.channel("batch-release").signal()
        val completed = result.get(800, TimeUnit.MILLISECONDS)
        assert(completed.succeeded)
        assertEquals(
          completed.operations.last.stdout,
          Vector("after-deferred")
        )
        assert(Files.exists(marker))
      } finally {
        server.channel("batch-release").signal()
        worker.interrupt()
        assert(worker.join(deadline), "batch worker did not exit")
        Files.deleteIfExists(marker)
      }
    }
  }

  test(
    "interrupted batches retain unknown dispatch and already applied effects"
  ) {
    OwnedTmux.use { fixture =>
      val server = Server.adopt(fixture.server)
      val prefix =
        fixture.config.endpointCommand().asScala.map(shell).mkString(" ")
      val script = prefix + " wait-for -S cancel-entered; " + prefix +
        " wait-for cancel-release; " + prefix + " wait-for -S cancel-finished"
      val (worker, result) = start(
        server.batch
          .add("set-option", "-g", "@scala-partial", "applied")
          .add("run-shell", script)
          .add("set-option", "-g", "@scala-after-cancel", "possible")
          .run()
      )
      try {
        assertEquals(
          server.channel("cancel-entered").await(deadlineFD),
          WakeReason.Signalled
        )
        worker.interrupt()
        val failure = intercept[ExecutionException](
          result.get(800, TimeUnit.MILLISECONDS)
        ).getCause
        assert(failure.isInstanceOf[DispatchException])
        assertEquals(
          failure.asInstanceOf[DispatchException].outcome(),
          DispatchOutcome.UNKNOWN
        )
        assert(failure.getCause.isInstanceOf[InterruptedException])
        assertEquals(
          server.cmd("show-options", "-gqv", "@scala-partial").stdout,
          Vector("applied")
        )
        assertEquals(
          server.cmd("display-message", "-p", "following-cancel").stdout,
          Vector("following-cancel")
        )
        server.channel("cancel-release").signal()
        assertEquals(
          server.channel("cancel-finished").await(deadlineFD),
          WakeReason.Signalled
        )
      } finally {
        server.channel("cancel-release").signal()
        worker.interrupt()
        assert(worker.join(deadline), "cancelled batch worker did not exit")
      }
    }
  }

  test("Cats plans are immutable and each run allocates a fresh Java builder") {
    OwnedTmux.use { fixture =>
      val calls = new AtomicInteger()
      val transport = fixture.own(new TmuxTransport {
        private val delegate = new ProcessTransport()
        override def execute(request: CommandRequest): JavaCommandResult = {
          calls.incrementAndGet()
          delegate.execute(request)
        }
        override def close(): Unit = delegate.close()
      })
      val java = fixture.own(
        JavaServer.using(
          fixture.config,
          transport
        )
      )
      catseffect.Server
        .borrow[IO](java)
        .use { server =>
          val base = server.batch
          val plan = base.add("new-window", "-n", "lazy-batch", "cat")
          val chain =
            server.chain.newWindow("lazy-chain").arrange("even-horizontal")
          val runBatch = plan.run
          val runChain = chain.run
          for {
            _ <- IO {
              assertEquals(calls.get(), 0)
              assertEquals(base.size, 0)
              assertEquals(plan.size, 1)
            }
            first <- runBatch
            second <- runBatch
            chainFirst <- runChain
            chainSecond <- runChain
            windows <- server.windows
            _ <- IO {
              assertEquals(first.operations.size, 1)
              assertEquals(second.operations.size, 1)
              assertEquals(chainFirst.operations.size, 2)
              assertEquals(chainSecond.operations.size, 2)
              assertEquals(windows.count(_.info.name == "lazy-batch"), 2)
              assertEquals(windows.count(_.info.name == "lazy-chain"), 2)
            }
          } yield (plan, chain)
        }
        .flatMap { case (batch, chain) =>
          (batch.run.attempt, chain.run.attempt).tupled.flatMap {
            case (batchResult, chainResult) =>
              IO {
                val batchErr = batchResult.left.toOption
                val chainErr = chainResult.left.toOption
                assert(
                  batchErr.exists(_.isInstanceOf[ServerClosedException]),
                  s"expected ServerClosedException, got $batchErr"
                )
                assertEquals(
                  batchErr.get.asInstanceOf[ServerClosedException].outcome(),
                  DispatchOutcome.NOT_DISPATCHED
                )
                assert(
                  chainErr.exists(_.isInstanceOf[ServerClosedException]),
                  s"expected ServerClosedException, got $chainErr"
                )
                assertEquals(
                  chainErr.get.asInstanceOf[ServerClosedException].outcome(),
                  DispatchOutcome.NOT_DISPATCHED
                )
                assert(batch.length > 0)
              }
          }
        }
        .unsafeRunSync()
    }
  }

  test(
    "Cats batch cancellation is canceled and the observer sees it as unknown"
  ) {
    OwnedTmux.use { fixture =>
      val prefix =
        fixture.config.endpointCommand().asScala.map(shell).mkString(" ")
      val script = prefix + " wait-for -S cats-batch-entered; " + prefix +
        " wait-for cats-batch-release; " + prefix + " wait-for -S cats-batch-finished"
      val reports =
        new java.util.concurrent.ConcurrentLinkedQueue[OperationReport]()
      val observed = fixture.own(
        JavaServer.open(
          fixture.config
            .toBuilder()
            .observer(report => reports.add(report))
            .build()
        )
      )
      catseffect.Server
        .borrow[IO](observed)
        .use { server =>
          val plan = server.batch
            .add("set-option", "-g", "@cats-batch-partial", "applied")
            .add("run-shell", script)
            .add("set-option", "-g", "@cats-batch-after-cancel", "possible")
          val work = for {
            fiber <- plan.run.start
            entered <- IO.interruptible(
              fixture.server.channel("cats-batch-entered").await(deadline)
            )
            _ <- IO(assertEquals(entered, JavaWakeReason.SIGNALLED))
            _ <- fiber.cancel
            outcome <- fiber.join
            before <- server.cmd("show-options", "-gqv", "@cats-batch-partial")
            following <- server.cmd("display-message", "-p", "cats-following")
            _ <- IO {
              assert(outcome.isCanceled)
              assert(
                reports.asScala.exists(report =>
                  report.verbs().contains("run-shell") &&
                    report.certainty().equals(DispatchOutcome.UNKNOWN)
                ),
                reports.asScala.map(_.toString).mkString("\n")
              )
              assertEquals(before.stdout, Vector("applied"))
              assertEquals(following.stdout, Vector("cats-following"))
            }
            _ <- server.channel("cats-batch-release").signal
            finished <- server
              .channel("cats-batch-finished")
              .await(deadline.toScala)
            _ <- IO(assertEquals(finished, WakeReason.Signalled))
          } yield ()
          work.guarantee(
            IO.interruptible(
              fixture.server.channel("cats-batch-release").signal()
            )
          )
        }
        .unsafeRunSync()
    }
  }

  private def shell(text: String): String =
    "'" + text.replace("'", "'\"'\"'") + "'"

  private def start[A](body: => A): (Thread, FutureTask[A]) = {
    val result = new FutureTask[A](() => body)
    (Thread.ofPlatform().start(result), result)
  }
}
