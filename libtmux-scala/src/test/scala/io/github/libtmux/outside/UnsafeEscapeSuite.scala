package io.github.libtmux.outside

import io.github.libtmux.exception.{
  MalformedResponseException,
  ServerClosedException
}
import io.github.libtmux.Server as JavaServer
import io.github.libtmux.scaladsl.{Server, ServerConfig, ServerEndpoint}
import java.nio.file.Path
import munit.FunSuite

/** Proves the opaque direct-style facade is fully usable from a package with no
  * special access to `io.github.libtmux.scaladsl`: the handles are the Java
  * ones under opaque types, so `.asJava`, `Server.borrow`, and `Server.adopt`
  * are ordinary public API.
  */
final class UnsafeEscapeSuite extends FunSuite {

  // `true` stands in for tmux: a closed Java client refuses before it
  // starts a process, and an open one runs it and succeeds.
  private val config = ServerConfig(
    binary = "true",
    endpoint =
      ServerEndpoint.socketPath(Path.of("/tmp/libtmux-java-test/unsafe-escape"))
  )

  test("closing an owned server closes the Java client it opened") {
    val owned = Server.open(config)
    val escaped = owned.asJava
    owned.close()
    intercept[ServerClosedException](escaped.cmd("list-sessions"))
  }

  test("borrowing a Java server leaves it open after the block returns") {
    val java = JavaServer.open(config.asJava)
    try {
      val seen = Server.borrow(java)(_.asJava)
      assert(seen eq java)
      // Reaching Versions.probe proves the client stayed open (a closed client
      // fails before dispatch with ServerClosedException).
      intercept[MalformedResponseException](java.cmd("list-sessions"))
    } finally java.close()
  }

  test("closing an adopted server closes the Java client it adopted") {
    val java = JavaServer.open(config.asJava)
    Server.adopt(java).close()
    intercept[ServerClosedException](java.cmd("list-sessions"))
  }
}
