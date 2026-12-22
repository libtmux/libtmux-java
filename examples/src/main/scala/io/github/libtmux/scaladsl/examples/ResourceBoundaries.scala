package io.github.libtmux.scaladsl.examples

import io.github.libtmux.{Server as JavaServer}
import io.github.libtmux.scaladsl.catseffect.{Server, ServerConfig, SessionSpec}
import cats.effect.{ExitCode, IO, IOApp, Resource}
import scala.concurrent.duration.*

/** Borrows a Java client without owning it, and cancels a dispatched wait —
  * cancellation only interrupts local Java work, so the session and the daemon
  * it belongs to both outlive it.
  */
object ResourceBoundaries extends IOApp {
  def run(arguments: List[String]): IO[ExitCode] =
    run(ExampleRuntime.config(arguments.toArray)).as(ExitCode.Success)

  def run(config: ServerConfig): IO[Unit] =
    Resource
      .fromAutoCloseable(IO.blocking(JavaServer.open(config.asJava)))
      .use { java =>
        IO.blocking(
          require(java.isAlive(), "example requires an existing tmux server")
        ) *>
          Server.borrow[IO](java, maxConcurrentCalls = 2).use { server =>
            Resource
              .make(
                server.newSession(
                  SessionSpec(
                    name = Some(ExampleRuntime.name("scala-resources")),
                    command = Seq("cat")
                  )
                )
              )(_.kill)
              .use { session =>
                for {
                  _ <- IO(assert(server.asJava.eq(java)))
                  pane = session.windows.head.panes.head
                  waiting <- pane.awaitText("never printed", 1.hour).start
                  _ <- IO.sleep(200.millis)
                  _ <- waiting.cancel
                  outcome <- waiting.join
                  _ <- IO(assert(outcome.isCanceled, outcome))
                  stillAlive <- server.isAlive
                  _ <- IO(
                    assert(
                      stillAlive,
                      "cancelling the wait must not touch the daemon"
                    )
                  )
                } yield ()
              }
          } *> IO.blocking(assert(java.isAlive()))
      }
}
