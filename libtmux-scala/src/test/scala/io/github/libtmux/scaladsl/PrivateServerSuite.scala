package io.github.libtmux.scaladsl

import java.nio.file.{Files, Path}
import munit.FunSuite
import scala.util.Using

final class PrivateServerSuite extends FunSuite {
  private def launch(): ServerLaunch = {
    val root = Path.of("/tmp/libtmux-java-test")
    Files.createDirectories(root)
    ServerLaunch(
      binary = System.getProperty("libtmux.tmux", "tmux"),
      root = Files.createTempDirectory(root, "s-")
    )
  }

  test("Using.resource ends the server and removes its directory") {
    var directory: Path = null
    val name = Using.resource(Server.start(launch())) { server =>
      directory = server.config.endpoint match {
        case ServerEndpoint.SocketPath(path) => path.getParent
        case other                           =>
          fail(s"expected SocketPath endpoint, got $other")
      }
      assert(server.isAlive())
      import scala.concurrent.duration.*
      val reply = server.run(5.seconds, "display-message", "-p", "ok")
      assertEquals(reply.stdout, Vector("ok"))
      server.newSession("direct").name
    }
    assertEquals(name, "direct")
    assert(!Files.exists(directory), "the server left its directory behind")
  }
}
