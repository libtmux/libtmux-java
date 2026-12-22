package io.github.libtmux.scaladsl.examples

import io.github.libtmux.scaladsl.catseffect.{
  LiveView,
  Server,
  ServerConfig,
  SessionSpec
}
import cats.effect.{ExitCode, IO, IOApp, Resource}

/** Watches a session's live state as a `Signal`, reconciling it against a
  * window rename — the Cats module's live view is a thin `Signal` over Java's
  * own `ServerMirror`, never a hand-rolled resnapshot loop.
  */
object ObserveChanges extends IOApp {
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
                name = Some(ExampleRuntime.name("scala-events")),
                firstWindowName = Some("observed"),
                command = Seq("cat")
              )
            )
          )(_.kill)
          .use { session =>
            val window = session.windows.head
            LiveView.attach[IO](session).use { live =>
              for {
                initial <- live.current
                _ <- window.rename("renamed")
                observed <- live
                  .updatesAfter(initial.epoch)
                  .filter(view =>
                    view.snapshot
                      .window(window.info.context)
                      .exists(_.name == "renamed")
                  )
                  .take(1)
                  .compile
                  .lastOrError
                  .timeoutTo(
                    ExampleRuntime.deadline,
                    IO.raiseError(new AssertionError("no newer view"))
                  )
                cause <- live.cause
                _ <- IO {
                  assert(
                    observed.snapshot
                      .window(window.info.context)
                      .exists(_.name == "renamed"),
                    "the live view did not observe the rename"
                  )
                  assert(
                    cause.isEmpty,
                    "the background listener must not have failed while still in use"
                  )
                }
              } yield ()
            }
          }
    }
}
