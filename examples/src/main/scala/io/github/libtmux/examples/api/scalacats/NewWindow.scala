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

/** Create a window and read the updated session. */
object NewWindow extends IOApp {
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
        found <- server.session("work-one")
        session <- IO.fromOption(found)(
          new IllegalStateException("missing work-one")
        )
        window <- session.newWindow(
          WindowSpec(name = Some("api-window"), command = Seq("/bin/cat"))
        )
        _ <- IO.println(s"created=${window.name}")
        updated <- server.session("work-one")
        refreshed <- IO.fromOption(updated)(
          new IllegalStateException("missing work-one")
        )
        _ <- IO.println(
          "windows=" + refreshed.windows.map(_.name).sorted.mkString(",")
        )
      } yield ()
    }
    program.as(ExitCode.Success).handleErrorWith { error =>
      IO(System.err.println("Example failed: " + error.getMessage))
        .as(ExitCode.Error)
    }
  }
}
