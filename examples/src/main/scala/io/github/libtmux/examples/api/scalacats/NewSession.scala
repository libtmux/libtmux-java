package io.github.libtmux.examples.api.scalacats

import io.github.libtmux.scaladsl.{SessionSpec}
import io.github.libtmux.scaladsl.catseffect.Server
import cats.effect.{ExitCode, IO, IOApp}

/** Create a session running cat. */
object NewSession extends IOApp {
  def run(args: List[String]): IO[ExitCode] = {
    val program = Server.start[IO]().use { server =>
      for {
        session <- server.newSession(
          SessionSpec(name = Some("api-session"), command = Seq("/bin/cat"))
        )
        _ <- IO.println(s"created=${session.name}")
      } yield ()
    }
    program.as(ExitCode.Success).handleErrorWith { error =>
      IO(System.err.println("Example failed: " + error.getMessage))
        .as(ExitCode.Error)
    }
  }
}
