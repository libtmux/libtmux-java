package io.github.libtmux.scaladsl

import io.github.libtmux.ProgramExit.{Exited, Unavailable}
import io.github.libtmux.ProgramExit.Unavailable.Reason.STATUS_MISSING
import io.github.libtmux.{ServerEndpoint, ServerLaunch}
import java.nio.file.{Files, Path}
import munit.FunSuite
import scala.concurrent.duration.*
import scala.util.Using

final class PrivateServerSuite extends FunSuite {
  private def launch(): ServerLaunch = {
    val root = Path.of("/tmp/libtmux-java-test")
    Files.createDirectories(root)
    ServerLaunch
      .builder()
      .binary(System.getProperty("libtmux.tmux", "tmux"))
      .root(Files.createTempDirectory(root, "s-"))
      .build()
  }

  test(
    "a private application accepts a line and retains its exit and screen until release"
  ) {
    val spec = Program.Spec(
      "/bin/sh",
      Seq(
        "-c",
        "IFS= read -r answer; printf 'ANSWER=%s\\n' \"$answer\"; exit 7"
      )
    )
    val directory = Using.resource(Program.start(spec, launch())) { program =>
      program.pane.sendLine("42")
      val exit = program.awaitExit(5.seconds)
      val version = program.pane.server.version()
      assert(
        exit.equals(new Exited(7)) ||
          (version.toString == "3.4" && exit.equals(
            new Unavailable(STATUS_MISSING)
          )),
        s"tmux $version reported $exit"
      )
      assert(program.pane.capture().contains("ANSWER=42"))
      program.pane.server.config.endpoint
        .asInstanceOf[ServerEndpoint.SocketPath]
        .path
        .getParent
    }
    assert(
      !Files.exists(directory),
      "the application left its server directory behind"
    )
  }

  test("Using.resource ends the server and removes its directory") {
    var directory: Path = null
    val name = Using.resource(Server.start(launch())) { server =>
      directory = server.config.endpoint
        .asInstanceOf[ServerEndpoint.SocketPath]
        .path
        .getParent
      assert(server.isAlive())
      server.newSession("direct").name
    }
    assertEquals(name, "direct")
    assert(!Files.exists(directory), "the server left its directory behind")
  }
}
