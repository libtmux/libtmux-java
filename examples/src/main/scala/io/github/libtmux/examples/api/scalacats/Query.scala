package io.github.libtmux.examples.api.scalacats

import io.github.libtmux.scaladsl.catseffect.{
  Server,
  Session,
  SessionSpec,
  SplitDirection,
  PaneStart,
  SplitSpec,
  WindowSpec
}
import cats.effect.{ExitCode, IO, IOApp}

/** Select sessions with a typed name filter. */
object Query extends IOApp {
  def run(args: List[String]): IO[ExitCode] = {
    val program = Server.start[IO]().use { server =>
      for {
        workOne <- server.newSession(
          SessionSpec(
            name = Some("work-one"),
            firstWindowName = Some("editor"),
            command = Seq("/bin/cat")
          )
        )
        _ <- workOne.windows.head.split(
          SplitSpec(
            direction = SplitDirection.Right,
            start = PaneStart.command("/bin/cat")
          )
        )
        _ <- workOne.newWindow(
          WindowSpec(
            name = Some("logs"),
            command = Seq("/bin/cat"),
            detached = true
          )
        )
        _ <- server.newSession(
          SessionSpec(
            name = Some("work-two"),
            firstWindowName = Some("editor"),
            command = Seq("/bin/cat")
          )
        )
        matches <- server.sessions(Session.name.is("work-one"))
        _ <- IO.println("matches=" + matches.map(_.name).sorted.mkString(","))
      } yield ()
    }
    program.as(ExitCode.Success).handleErrorWith { error =>
      IO(System.err.println("Example failed: " + error.getMessage))
        .as(ExitCode.Error)
    }
  }
}
