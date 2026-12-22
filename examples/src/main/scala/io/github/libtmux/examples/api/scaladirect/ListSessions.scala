package io.github.libtmux.examples.api.scaladirect

import io.github.libtmux.scaladsl.{
  PaneStart,
  Server,
  Session,
  SessionSpec,
  SplitDirection,
  SplitSpec,
  Window,
  WindowSpec
}
import scala.util.Using
import scala.util.control.NonFatal

/** List the sessions returned by a server read. */
object ListSessions {
  def main(args: Array[String]): Unit = {
    try {
      Using.resource(Server.start()) { server =>
        val workOne = server.newSession(
          SessionSpec(
            name = Some("work-one"),
            firstWindowName = Some("editor"),
            command = Seq("/bin/cat")
          )
        )
        workOne.windows.head.split(
          SplitSpec(
            direction = SplitDirection.Right,
            start = PaneStart.command("/bin/cat")
          )
        )
        workOne.newWindow(
          WindowSpec(
            name = Some("logs"),
            command = Seq("/bin/cat"),
            detached = true
          )
        )
        server.newSession(
          SessionSpec(
            name = Some("work-two"),
            firstWindowName = Some("editor"),
            command = Seq("/bin/cat")
          )
        )
        println(
          "sessions=" + server.sessions().map(_.name).sorted.mkString(",")
        )
      }
    } catch {
      case NonFatal(error) =>
        System.err.println("Example failed: " + error.getMessage)
        sys.exit(1)
    }
  }
}
