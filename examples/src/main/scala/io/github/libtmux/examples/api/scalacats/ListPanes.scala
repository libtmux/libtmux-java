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

/** List all panes, then the panes captured for one window. */
object ListPanes extends IOApp {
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
        panes <- server.panes
        _ <- IO.println(s"panes=${panes.size}")
        found <- server.session("work-one")
        session <- IO.fromOption(found)(
          new IllegalStateException("missing work-one")
        )
        window <- IO.fromOption(
          session.windows.find(_.name == "editor")
        )(
          new IllegalStateException("missing editor")
        )
        _ <- IO.println(s"window-panes=${window.panes.size}")
      } yield ()
    }
    program.as(ExitCode.Success).handleErrorWith { error =>
      IO(System.err.println("Example failed: " + error.getMessage))
        .as(ExitCode.Error)
    }
  }
}
