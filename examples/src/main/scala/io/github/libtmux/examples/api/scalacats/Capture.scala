package io.github.libtmux.examples.api.scalacats

import io.github.libtmux.scaladsl.catseffect.*
import scala.concurrent.duration.*
import cats.effect.{ExitCode, IO, IOApp}
import cats.syntax.all.*

/** Send input and wait for output before capturing the pane. */
object Capture extends IOApp {
  def run(args: List[String]): IO[ExitCode] = {
    val program = Server.start[IO]().use { server =>
      for {
        session <- server.newSession(
          SessionSpec(name = Some("api-capture"), command = Seq("/bin/sh"))
        )
        pane = session.windows.head.panes.head
        _ <- pane.sendKeys("printf 'api-%s\\n' keys", "Enter")
        keys <- pane.awaitText("api-keys", 5.seconds)
        _ <- IO.raiseUnless(
          keys == TextOutcome.Appeared || keys == TextOutcome.PresentAtEntry
        )(
          new IllegalStateException(s"waiting for keys output ended with $keys")
        )
        _ <- pane.sendLine("printf 'api-%s\\n' line")
        line <- pane.awaitText("api-line", 5.seconds)
        _ <- IO.raiseUnless(
          line == TextOutcome.Appeared || line == TextOutcome.PresentAtEntry
        )(
          new IllegalStateException(s"waiting for line output ended with $line")
        )
        lines <- pane.capture
        _ <- Vector("api-keys", "api-line").traverse_ { expected =>
          IO.raiseUnless(lines.exists(_.trim.endsWith(expected)))(
            new IllegalStateException("capture is missing " + expected)
          ) *> IO.println(expected)
        }
      } yield ()
    }
    program.as(ExitCode.Success).handleErrorWith { error =>
      IO(System.err.println("Example failed: " + error.getMessage))
        .as(ExitCode.Error)
    }
  }
}
