package io.github.libtmux.scaladsl.examples

import io.github.libtmux.scaladsl.{
  Layout,
  Pane,
  PaneStart,
  Server,
  ServerConfig,
  SessionSpec,
  SplitSpec,
  TextOutcome
}
import io.github.libtmux.scaladsl.query.*
import scala.concurrent.duration.*
import scala.util.Using

/** Builds a small workspace with the direct-style facade: a session with a
  * split window, queried with the typed field DSL, then torn down. Every handle
  * here is an opaque alias of the Java one — `server.newSession(...)` returns
  * the same object `io.github.libtmux.Server.newSession` would, with a
  * generated Scala-shaped signature.
  */
object BlockingWorkspace {
  def main(arguments: Array[String]): Unit = run(
    ExampleRuntime.config(arguments)
  )

  def run(config: ServerConfig): Unit = Using.resource(Server.open(config)) {
    server =>
      require(server.isAlive(), "example requires an existing tmux server")
      val name = ExampleRuntime.name("scala-blocking")
      val session = server.newSession(
        SessionSpec(name = Some(name), command = Seq("/bin/sh"))
      )
      try {
        val window = session.windows.head
        val shell = window.panes.head
        val second = window.split(SplitSpec(start = PaneStart.command("cat")))
        window.selectLayout(Layout.EvenHorizontal)
        shell.select()

        shell.sendLine("printf 'line-%s\\n' submitted")
        val outcome = shell.awaitText("line-submitted", 5.seconds)
        assert(
          outcome == TextOutcome.Appeared ||
            outcome == TextOutcome.PresentAtEntry
        )
        val screen = shell.capture()
        assert(screen.exists(_.contains("line-submitted")))

        val panes = Vector(shell, second)
        assert(
          panes
            .matching(Pane.active.is(true) || Pane.active.is(false))
            .size == 2
        )
        val onlyShell = panes.matching(Pane.id.is(shell.id))
        assert(onlyShell.exactlyOne == Right(shell), onlyShell)
        assert(server.session(name + "-missing").isEmpty)
      } finally session.kill()
      assert(server.isAlive())
  }
}
