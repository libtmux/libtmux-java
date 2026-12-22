package consumer

import cats.effect.IO
import io.github.libtmux.scaladsl.catseffect.{
  LiveView,
  Pane,
  QueryTarget,
  Server,
  SessionSpec
}
import scala.concurrent.duration.*

// Exercises Cats re-exports, LiveView.View/Capture, QueryTarget, and F-typed
// Server/Pane extensions under -language:strictEquality.
@main def run(): Unit = {
  val spec = SessionSpec(name = Some("sbt-cats")).withCommand("cat")
  val _: Option[LiveView.View] = None
  val _: Option[LiveView.Capture[IO]] = None
  val _ = summon[QueryTarget[io.github.libtmux.scaladsl.Pane]]
  assert(spec.command == Vector("cat"))
  println("resolved " + Server.getClass.getName)
}

def checkCatsCalls(server: Server[IO], pane: Pane[IO]): IO[Unit] =
  for {
    _ <- server.run(Seq("list-sessions"), 5.seconds)
    _ <- pane.currentPath
  } yield ()
