package io.github.libtmux.scaladsl

import cats.effect.{Deferred, IO}
import cats.effect.unsafe.implicits.global
import cats.syntax.all.*
import io.github.libtmux.WakeReason
import io.github.libtmux.control.EventSubscription
import io.github.libtmux.scaladsl.catseffect.ControlClient
import io.github.libtmux.scaladsl.fixture.OwnedTmux
import java.io.BufferedWriter
import java.nio.file.Files
import java.time.Duration
import java.util.concurrent.{ArrayBlockingQueue, CompletableFuture, TimeUnit}
import munit.FunSuite
import scala.concurrent.duration.*
import scala.jdk.CollectionConverters.*
import scala.jdk.DurationConverters.*

final class ControlObservationSuite extends FunSuite {
  private val deadline = Duration.ofMillis(800)
  private val deadlineFD: FiniteDuration = deadline.toScala

  private def attach(fixture: OwnedTmux) = ControlClient.attachUnfenced[IO](
    io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config),
    SessionId(fixture.server.sessions().get(0).id().value()),
    deadlineFD
  )

  // Observation.stream suspends the fiber on EventSubscription's callback-based onReady, not a
  // blocked platform thread on a Condition, so "parked" means "has armed a readiness callback" —
  // reflect into the private `ready` field a stream's own pull loop arms, and
  // spin-poll for it.
  private def parked[A](subscription: EventSubscription[A]): IO[Unit] = {
    val readyField = classOf[EventSubscription[?]].getDeclaredField("ready")
    readyField.setAccessible(true)
    def loop(remaining: Int): IO[Unit] =
      IO(readyField.get(subscription) != null).flatMap { armed =>
        if (armed) IO.unit
        else if (remaining <= 0)
          IO.raiseError(
            new AssertionError("reader did not arm a readiness callback")
          )
        else IO.sleep(1.millis) *> loop(remaining - 1)
      }
    loop(2000)
  }

  private def writer(control: ControlClient[IO]): AnyRef = {
    val field = control.asJava.getClass.getDeclaredField("writer")
    field.setAccessible(true)
    field.get(control.asJava)
  }

  private def written(control: ControlClient[IO]): IO[Unit] = {
    val completed = new CompletableFuture[Unit]()
    val target = writer(control)
    val field = target.getClass.getDeclaredField("output")
    field.setAccessible(true)
    val original = field.get(target).asInstanceOf[BufferedWriter]
    field.set(
      target,
      new BufferedWriter(original) {
        override def flush(): Unit = {
          super.flush()
          completed.complete(())
          ()
        }
      }
    )
    IO.fromCompletableFuture(IO.pure(completed))
  }

  private def enqueued(control: ControlClient[IO]): IO[Unit] = {
    val completed = new CompletableFuture[Unit]()
    val target = writer(control)
    val field = target.getClass.getDeclaredField("waiting")
    field.setAccessible(true)
    val original = field.get(target).asInstanceOf[ArrayBlockingQueue[AnyRef]]
    assert(original.isEmpty())
    field.set(
      target,
      new ArrayBlockingQueue[AnyRef](original.remainingCapacity(), true) {
        override def offer(
            value: AnyRef,
            timeout: Long,
            unit: TimeUnit
        ): Boolean = {
          val accepted = super.offer(value, timeout, unit)
          if (accepted) completed.complete(())
          accepted
        }
      }
    )
    IO.fromCompletableFuture(IO.pure(completed))
  }

  test("registered output retains pane identity across forced marker chunks") {
    OwnedTmux.use { fixture =>
      assume(
        fixture.supportsControl,
        "managed control requires tmux 3.7+"
      )
      val pane = fixture.server.panes().get(0)
      val workersBefore = Thread.getAllStackTraces
        .keySet()
        .asScala
        .filter(_.getName.startsWith("libtmux-control"))
        .map(_.threadId())
        .toSet
      var subscription: EventSubscription[?] = null
      attach(fixture)
        .use { control =>
          control
            .subscribeOutput(16)
            .use { observation =>
              subscription = observation.asJava
              for {
                _ <- IO {
                  val workers = Thread.getAllStackTraces
                    .keySet()
                    .asScala
                    .filter(thread =>
                      thread.isAlive && thread.getName.startsWith(
                        "libtmux-control"
                      ) && !workersBefore(thread.threadId())
                    )
                  assertEquals(workers.size, 3)
                }
                first <- Deferred[IO, Unit]
                reader <- observation.values
                  .evalTap(output =>
                    IO(assertEquals(output.pane, PaneId(pane.id())))
                  )
                  .scan(Vector.empty[String])((parts, output) =>
                    parts :+ output.data
                  )
                  .evalTap(parts =>
                    if (parts.mkString.contains("chunk-"))
                      first.complete(()).void
                    else IO.unit
                  )
                  .filter(_.mkString.contains("chunk-boundary"))
                  .take(1)
                  .compile
                  .lastOrError
                  .start
                _ <- IO.interruptible(
                  pane.sendLiteral(java.util.List.of("chunk-"))
                )
                _ <- first.get.timeout(800.millis)
                _ <- IO.interruptible(pane.sendLine("boundary"))
                parts <- reader.joinWithNever.timeout(800.millis)
                loss <- observation.droppedCount
                _ <- IO {
                  assert(parts.size >= 2)
                  assert(!parts.head.contains("chunk-boundary"))
                  assertEquals(loss, 0L)
                }
              } yield ()
            }
            .flatMap(_ => IO(assert(subscription.isClosed())))
        }
        .unsafeRunSync()
      assert(subscription.isClosed())
      assert(fixture.server.isAlive())
    }
  }

  test("a parked reader cancels and releases the single consumer slot") {
    OwnedTmux.use { fixture =>
      assume(
        fixture.supportsControl,
        "managed control requires tmux 3.7+"
      )
      attach(fixture)
        .use { control =>
          control.subscribeOutput(4).use { observation =>
            val awaited = parked(observation.asJava)
            for {
              reader <- observation.stream.compile.drain.start
              _ <- awaited
              competing <- observation.stream.take(1).compile.drain.attempt
              _ <- IO {
                assert(
                  competing.left.exists(_.isInstanceOf[IllegalStateException])
                )
              }
              _ <- reader.cancel
              outcome <- reader.join
              _ <- IO(assert(outcome.isCanceled))
              next <- observation.stream.take(1).compile.lastOrError.start
              _ <- IO.interruptible(
                fixture.server.panes().get(0).sendLine("after-cancel")
              )
              output <- next.joinWithNever
              _ <- IO(
                assert(output.toOption.exists(_.data.nonEmpty))
              )
            } yield ()
          }
        }
        .timeout(1.second)
        .unsafeRunSync()
    }
  }

  test("attachment is lazy and failed acquisition reclaims its client") {
    OwnedTmux.use { fixture =>
      assume(
        fixture.supportsControl,
        "managed control requires tmux 3.7+"
      )
      val before = fixture.server.clients().size()
      val acquisition = ControlClient
        .attachUnfenced[IO](
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config),
          SessionId("$2147483647"),
          deadlineFD
        )
      assertEquals(fixture.server.clients().size(), before)
      val failed =
        acquisition.use(_ => IO.unit).attempt.timeout(1.second).unsafeRunSync()
      assert(failed.isLeft)
      assertEquals(fixture.server.clients().size(), before)
      val invalid = ControlClient
        .attachUnfenced[IO](
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config),
          SessionId("$2147483647"),
          deadlineFD,
          maxConcurrentCalls = 0
        )
        .use(_ => IO.unit)
        .attempt
        .timeout(1.second)
        .unsafeRunSync()
      assert(invalid.left.exists(_.isInstanceOf[IllegalArgumentException]))
      assertEquals(fixture.server.clients().size(), before)
      val invalidNegative = ControlClient
        .attachUnfenced[IO](
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config),
          SessionId("$2147483647"),
          deadlineFD,
          maxConcurrentCalls = -1
        )
        .use(_ => IO.unit)
        .attempt
        .timeout(1.second)
        .unsafeRunSync()
      assert(
        invalidNegative.left.exists(_.isInstanceOf[IllegalArgumentException])
      )
      assertEquals(fixture.server.clients().size(), before)
      val higherCapacity = ControlClient
        .attachUnfenced[IO](
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config),
          SessionId("$2147483647"),
          deadlineFD,
          maxConcurrentCalls = 5
        )
        .use(_ => IO.unit)
        .attempt
        .timeout(1.second)
        .unsafeRunSync()
      assert(
        !higherCapacity.left.exists(_.isInstanceOf[IllegalArgumentException])
      )
      assertEquals(fixture.server.clients().size(), before)
    }
  }

  test("typed notifications report overflow and reconcile current state") {
    OwnedTmux.use { fixture =>
      assume(
        fixture.supportsControl,
        "managed control requires tmux 3.7+"
      )
      val window = fixture.server.windows().get(0)
      window.options().set("automatic-rename", "off")
      attach(fixture)
        .use { control =>
          val slowCapacity = 2
          (
            control.subscribeEvents(slowCapacity),
            control.subscribeEvents(16)
          ).tupled.use { case (slow, witness) =>
            val names = Vector.tabulate(5)(index => "overflow-" + index)
            val minimumExpectedLoss = (names.size - slowCapacity).toLong
            for {
              _ <- names.traverse_ { name =>
                for {
                  received <- witness.values
                    .filter(_.notification match {
                      case event: Notification.WindowRenamed =>
                        event.name == name
                      case _ => false
                    })
                    .take(1)
                    .compile
                    .lastOrError
                    .start
                  reply <- control.send(
                    Vector("rename-window", "-t", window.id().value(), name),
                    deadlineFD
                  )
                  _ <- IO(assert(reply.succeeded))
                  _ <- received.joinWithNever
                } yield ()
              }
              loss <- slow.droppedCount
              snapshot <- IO.interruptible(fixture.server.snapshot())
              _ <- IO {
                assert(
                  loss >= minimumExpectedLoss,
                  "loss=" + loss + ", expected at least " +
                    minimumExpectedLoss
                )
                assertEquals(snapshot.windows().get(0).name(), names.last)
              }
            } yield ()
          }
        }
        .timeout(1.second)
        .unsafeRunSync()
    }
  }

  test(
    "scope close ends a parked stream and server loss fails it with the client's cause"
  ) {
    OwnedTmux.use { fixture =>
      assume(
        fixture.supportsControl,
        "managed control requires tmux 3.7+"
      )
      val result = attach(fixture).allocated.flatMap { case (control, close) =>
        control.subscribeOutput(4).allocated.flatMap {
          case (observation, unsubscribe) =>
            val awaited = parked(observation.asJava)
            (for {
              reader <- observation.stream.compile.drain.start
              _ <- awaited
              _ <- control.send(Vector("wait-for", "owner-gate"), deadlineFD)
              dispatched <- IO(written(control))
              escaped <- control
                .send(
                  Vector("display-message", "-p", "escaped"),
                  deadlineFD
                )
                .start
              _ <- dispatched
              _ <- close
              outcome <- reader.join
              escapedOutcome <- escaped.join
              _ <- IO {
                assert(outcome.isSuccess)
                assert(escapedOutcome.isCanceled)
                assert(observation.asJava.isClosed())
              }
            } yield ()).guarantee(unsubscribe *> close)
        }
      }
      result.timeout(1.second).unsafeRunSync()
      assert(fixture.server.isAlive())
      attach(fixture)
        .use { control =>
          control.subscribeOutput(4).use { observation =>
            val awaited = parked(observation.asJava)
            for {
              reader <- observation.stream.compile.drain.attempt.start
              _ <- awaited
              _ <- IO.interruptible(fixture.server.killServer())
              outcome <- reader.joinWithNever
              _ <- IO {
                assert(
                  outcome.left.exists(
                    _.isInstanceOf[
                      io.github.libtmux.exception.ControlEndedException
                    ]
                  ),
                  outcome.toString
                )
                assert(observation.asJava.isClosed())
              }
            } yield ()
          }
        }
        .timeout(1.second)
        .unsafeRunSync()
    }
  }

  test(
    "acknowledgement retains raw reply without implying deferred completion"
  ) {
    OwnedTmux.use { fixture =>
      assume(
        fixture.supportsControl,
        "managed control requires tmux 3.7+"
      )
      val marker = fixture.directory.resolve("ack-completed")
      val prefix = fixture.config
        .endpointCommand()
        .asScala
        .map(word => "'" + word.replace("'", "'\"'\"'") + "'")
        .mkString(" ")
      val script = prefix + " wait-for scala-ack-release; : > '" + marker +
        "'; " + prefix + " wait-for -S scala-ack-completed"
      val program = attach(fixture)
        .use { control =>
          for {
            rejected <- control.send(
              Vector("no-such-scala-command"),
              deadlineFD
            )
            accepted <- control.send(
              Vector("run-shell", script),
              deadlineFD
            )
            _ <- IO {
              assert(!rejected.succeeded)
              assert(rejected.lines.nonEmpty)
              assert(accepted.succeeded)
              assert(!Files.exists(marker))
            }
            _ <- IO.interruptible(
              fixture.server.channel("scala-ack-release").signal()
            )
            done <- IO.interruptible(
              fixture.server.channel("scala-ack-completed").await(deadline)
            )
            _ <- IO {
              assertEquals(done, WakeReason.SIGNALLED)
              assert(Files.exists(marker))
            }
          } yield ()
        }
        .guarantee(
          IO.interruptible(fixture.server.channel("scala-ack-release").signal())
        )
      program.timeout(1.second).unsafeRunSync()
    }
  }

  test(
    "cancelling a queued or a dispatched call ends only that call"
  ) {
    OwnedTmux.use { fixture =>
      assume(
        fixture.supportsControl,
        "managed control requires tmux 3.7+"
      )
      attach(fixture)
        .use { control =>
          for {
            gate <- control.send(
              Vector("wait-for", "queued-gate"),
              deadlineFD
            )
            _ <- IO(assert(gate.succeeded))
            dispatched <- IO(written(control))
            active <- control
              .send(Vector("display-message", "-p", "active"), deadlineFD)
              .start
            _ <- dispatched
            admitted <- IO(enqueued(control))
            queued <- control
              .send(Vector("display-message", "-p", "queued"), deadlineFD)
              .start
            _ <- admitted
            _ <- queued.cancel
            canceled <- queued.join
            _ <- IO(assert(canceled.isCanceled))
            _ <- IO.interruptible(
              fixture.server.channel("queued-gate").signal()
            )
            reply <- active.joinWithNever
            _ <- IO(assertEquals(reply.lines, Vector("active")))
            following <- control.send(
              Vector("display-message", "-p", "following"),
              deadlineFD
            )
            _ <- IO(assertEquals(following.lines, Vector("following")))
            _ <- control.send(
              Vector("wait-for", "active-gate"),
              deadlineFD
            )
            dispatchedAgain <- IO(written(control))
            canceledActive <- control
              .send(
                Vector("display-message", "-p", "unanswered"),
                deadlineFD
              )
              .start
            _ <- dispatchedAgain
            admittedAgain <- IO(enqueued(control))
            peer <- control
              .send(Vector("display-message", "-p", "peer"), deadlineFD)
              .attempt
              .start
            _ <- admittedAgain
            _ <- canceledActive.cancel
            activeOutcome <- canceledActive.join
            _ <- IO.interruptible(
              fixture.server.channel("active-gate").signal()
            )
            peerOutcome <- peer.joinWithNever
            after <- control
              .send(Vector("display-message", "-p", "after"), deadlineFD)
            _ <- IO {
              assert(activeOutcome.isCanceled)
              assertEquals(peerOutcome.map(_.lines), Right(Vector("peer")))
              assertEquals(after.lines, Vector("after"))
            }
          } yield ()
        }
        .timeout(1.second)
        .unsafeRunSync()
    }
  }

  test(
    "catseffect.Server.control supervises attach under Execution and send accepts varargs timeout"
  ) {
    OwnedTmux.use { fixture =>
      assume(
        fixture.supportsControl,
        "managed control requires tmux 3.7+"
      )
      val closedPair = catseffect.Server
        .resource[IO](
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
        .use { server =>
          server.newSession("cats-ctrl-supervise").flatMap { session =>
            server
              .control(session, timeout = deadlineFD, maxConcurrentCalls = 2)
              .use { control =>
                control
                  .send(deadlineFD, "display-message", "-p", "cats-varargs")
                  .map(reply =>
                    assertEquals(reply.lines, Vector("cats-varargs"))
                  )
              }
              .as((server, session))
          }
        }
        .unsafeRunSync()
      val (closedServer, escapedSession) = closedPair
      val afterClose = closedServer
        .control(escapedSession)
        .use(_ => IO.unit)
        .attempt
        .unsafeRunSync()
      assert(
        afterClose.left.exists(
          _.isInstanceOf[io.github.libtmux.exception.ServerClosedException]
        ),
        s"expected ServerClosedException after Server close, got $afterClose"
      )
      scala.util.Using.resource(
        Server.open(
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
      ) { directServer =>
        val directSession = directServer.sessions().head
        scala.util.Using.resource(directServer.control(directSession)) { ctrl =>
          val reply =
            ctrl.send(deadlineFD, "display-message", "-p", "direct-varargs")
          assertEquals(reply.lines, Vector("direct-varargs"))
        }
      }
      OwnedTmux.use { other =>
        assume(other.supportsControl, "managed control requires tmux 3.7+")
        val crossServer = (
          catseffect.Server.resource[IO](
            io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
          ),
          catseffect.Server.resource[IO](
            io.github.libtmux.scaladsl.ServerConfig.fromJava(other.config)
          )
        ).tupled
          .use { case (serverA, serverB) =>
            serverB.newSession("cats-other-server").flatMap { sessionFromB =>
              serverA.control(sessionFromB).use(_ => IO.unit).attempt
            }
          }
          .unsafeRunSync()
        assert(
          crossServer.left.exists(
            _.isInstanceOf[IllegalArgumentException]
          ),
          s"expected cross-server IllegalArgumentException, got $crossServer"
        )
      }
    }
  }
}
