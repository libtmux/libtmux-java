package io.github.libtmux.scaladsl.examples

import cats.effect.{ExitCode, IO, IOApp, Resource}
import cats.syntax.all.*
import fs2.Stream
import io.github.libtmux.scaladsl.catseffect.{
  PaneStart,
  Server,
  ServerConfig,
  SessionSpec,
  SplitSpec,
  TextOutcome
}
import scala.concurrent.duration.*

/** Captures several panes concurrently, retaining each pane's own identity in
  * the result.
  */
object CaptureConcurrently extends IOApp {
  def run(arguments: List[String]): IO[ExitCode] =
    run(ExampleRuntime.config(arguments.toArray)).as(ExitCode.Success)

  def run(config: ServerConfig): IO[Unit] =
    Server.resource[IO](config).use { server =>
      server.isAlive
        .flatMap(alive =>
          IO(require(alive, "example requires an existing tmux server"))
        ) *>
        Resource
          .make(
            server.newSession(
              SessionSpec(
                name = Some(ExampleRuntime.name("scala-capture")),
                command = Seq("/bin/sh")
              )
            )
          )(_.kill)
          .use { session =>
            val first = session.windows.head.panes.head
            for {
              second <- first.split(
                SplitSpec(start = PaneStart.command("/bin/sh"))
              )
              third <- second.split(
                SplitSpec(start = PaneStart.command("/bin/sh"))
              )
              panes = Vector(first, second, third)
              _ <- panes.traverse_(pane =>
                pane.sendLine("printf 'capture-%s\\n' " + pane.id.value)
              )
              _ <- panes.traverse_ { pane =>
                pane
                  .awaitText("capture-" + pane.id.value, 5.seconds)
                  .flatMap(outcome =>
                    IO.raiseUnless(
                      outcome == TextOutcome.Appeared ||
                        outcome == TextOutcome.PresentAtEntry
                    )(
                      new AssertionError(
                        s"awaitText for ${pane.id} ended with $outcome"
                      )
                    )
                  )
              }
              captures <- Stream
                .emits(panes)
                .covary[IO]
                .parEvalMap(2)(pane =>
                  pane.capture.map(lines => (pane.id, lines))
                )
                .compile
                .toVector
              _ <- IO {
                assert(captures.map(_._1).toSet == panes.map(_.id).toSet)
                assert(captures.forall { case (id, lines) =>
                  lines.exists(_.contains("capture-" + id.value))
                })
              }
            } yield ()
          }
    }
}
