package io.github.libtmux.scaladsl.cats

import _root_.cats.effect.{Deferred, IO}
import _root_.cats.effect.unsafe.implicits.global
import io.github.libtmux.ProgramExit.{Exited, Unavailable}
import io.github.libtmux.ProgramExit.Unavailable.Reason.STATUS_MISSING
import io.github.libtmux.{ServerEndpoint, ServerLaunch}
import io.github.libtmux.scaladsl as direct
import java.nio.file.{Files, Path}
import munit.FunSuite
import scala.concurrent.duration.*

final class PrivateServerSuite extends FunSuite {
  private def launch(): ServerLaunch = {
    val root = Path.of("/tmp/libtmux-java-test")
    Files.createDirectories(root)
    ServerLaunch
      .builder()
      .binary(System.getProperty("libtmux.tmux", "tmux"))
      .root(Files.createTempDirectory(root, "c-"))
      .build()
  }

  test(
    "cancel an exit wait without ending the application, then cancel an owner"
  ) {
    val spec = direct.Program.Spec(
      "/bin/sh",
      Seq(
        "-c",
        "IFS= read -r answer; printf 'ANSWER=%s\\n' \"$answer\"; exit 7"
      )
    )
    Server
      .start[IO](launch())
      .use { server =>
        for {
          _ <- server.newSession("anchor")
          _ <- server.program(spec).use { program =>
            for {
              wait <- program.awaitExit(30.seconds).start
              _ <- IO.sleep(100.millis)
              _ <- wait.cancel
              outcome <- wait.join
              _ <- IO(assert(outcome.isCanceled))
              _ <- program.pane.sendLine("42")
              exit <- program.awaitExit(5.seconds)
              screen <- program.pane.capture()
              version <- server.version()
              _ <- IO {
                assert(
                  exit.equals(new Exited(7)) ||
                    (version.toString == "3.4" && exit
                      .equals(new Unavailable(STATUS_MISSING))),
                  s"tmux $version reported $exit"
                )
                assert(screen.contains("ANSWER=42"))
              }
            } yield ()
          }
          started <- Deferred[IO, Unit]
          owner <- server
            .program(spec)
            .use(_ => started.complete(()) *> IO.never[Unit])
            .start
          _ <- started.get.timeout(5.seconds)
          _ <- owner.cancel
          outcome <- owner.join
          sessions <- server.sessions()
          _ <- IO {
            assert(outcome.isCanceled)
            assertEquals(sessions.map(_.name), Vector("anchor"))
          }
        } yield ()
      }
      .unsafeRunSync()
  }

  test("the Resource ends the server and removes its directory on release") {
    val directory = Server
      .start[IO](launch())
      .use { server =>
        IO.blocking(
          server.asJava.config.endpoint
            .asInstanceOf[ServerEndpoint.SocketPath]
            .path
            .getParent
        ).flatTap(_ => server.newSession("cats"))
      }
      .unsafeRunSync()
    assert(!Files.exists(directory), "the server left its directory behind")
  }
}
