package io.github.libtmux.examples.api.scalacats

import io.github.libtmux.scaladsl.{
  SessionSpec,
  PaneStart,
  SplitSpec,
  WindowSpec,
  SplitDirection
}
import io.github.libtmux.scaladsl.catseffect.Server
import cats.effect.{ExitCode, IO, IOApp}

/** List all windows, then the windows captured for one session. */
object ListWindows extends IOApp {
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
        windows <- server.windows
        _ <- IO.println("windows=" + windows.map(_.name).sorted.mkString(","))
        found <- server.session("work-one")
        session <- IO.fromOption(found)(
          new IllegalStateException("missing work-one")
        )
        _ <- IO.println(
          "session-windows=" + session.windows
            .map(_.name)
            .sorted
            .mkString(",")
        )
      } yield ()
    }
    program.as(ExitCode.Success).handleErrorWith { error =>
      IO(System.err.println("Example failed: " + error.getMessage))
        .as(ExitCode.Error)
    }
  }
}
