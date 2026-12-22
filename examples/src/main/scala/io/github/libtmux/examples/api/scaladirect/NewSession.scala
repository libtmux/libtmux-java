package io.github.libtmux.examples.api.scaladirect

import io.github.libtmux.scaladsl.{Server, Session, SessionSpec}
import scala.util.Using
import scala.util.control.NonFatal

/** Create a session running cat. */
object NewSession {
  def main(args: Array[String]): Unit = {
    try {
      Using.resource(Server.start()) { server =>
        val session = server.newSession(
          SessionSpec(name = Some("api-session"), command = Seq("/bin/cat"))
        )
        println(s"created=${session.name}")
      }
    } catch {
      case NonFatal(error) =>
        System.err.println("Example failed: " + error.getMessage)
        sys.exit(1)
    }
  }
}
