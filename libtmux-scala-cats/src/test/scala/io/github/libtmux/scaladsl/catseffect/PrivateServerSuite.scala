package io.github.libtmux.scaladsl.catseffect

import cats.effect.IO
import cats.effect.unsafe.implicits.global
import java.nio.file.{Files, Path}
import munit.FunSuite

final class PrivateServerSuite extends FunSuite {
  private def launch(): ServerLaunch = {
    val root = Path.of("/tmp/libtmux-java-test")
    Files.createDirectories(root)
    ServerLaunch(
      binary = System.getProperty("libtmux.tmux", "tmux"),
      root = Files.createTempDirectory(root, "c-")
    )
  }

  test("the Resource ends the server and removes its directory on release") {
    val directory = Server
      .start[IO](launch())
      .use { server =>
        IO.blocking {
          server.config.endpoint match {
            case ServerEndpoint.SocketPath(path) => path.getParent
            case other                           =>
              fail(s"expected SocketPath endpoint, got $other")
          }
        }.flatTap { _ =>
          import scala.concurrent.duration.*
          for {
            reply <- server.run(5.seconds, "display-message", "-p", "ok")
            _ <- IO(assertEquals(reply.stdout, Vector("ok")))
            _ <- server.newSession("cats")
          } yield ()
        }
      }
      .unsafeRunSync()
    assert(!Files.exists(directory), "the server left its directory behind")
  }
}
