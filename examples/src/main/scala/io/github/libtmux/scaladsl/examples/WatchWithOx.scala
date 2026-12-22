package io.github.libtmux.scaladsl.examples

import io.github.libtmux.scaladsl.oxdirect.{
  Flows,
  ServerConfig,
  SessionSpec,
  liveViewInScope,
  openInScope
}
import java.util.concurrent.{CountDownLatch, TimeUnit}
import ox.{fork, releaseAfterScope, supervised}

/** Watches a session's live view as an Ox `Flow` inside a supervised scope: a
  * fork waits for the window count to grow while the main body adds a window.
  * The scope owns the server, the session and the view, releasing them in
  * reverse when it ends.
  */
object WatchWithOx {
  def main(arguments: Array[String]): Unit = println(
    run(ExampleRuntime.config(arguments))
  )

  def run(config: ServerConfig): String = supervised {
    val server = openInScope(config)
    require(server.isAlive(), "example requires an existing tmux server")
    val session = server.newSession(
      SessionSpec(
        name = Some(ExampleRuntime.name("scala-ox")),
        command = Seq("cat")
      )
    )
    releaseAfterScope(session.kill())
    val live = liveViewInScope(session)
    val before = live.current.snapshot.windows.size
    val listening = new CountDownLatch(1)
    val grown = fork {
      Flows
        .liveView(live)
        .tap(_ => listening.countDown())
        .filter(_.snapshot.windows.size > before)
        .take(1)
        .runToList()
    }
    require(listening.await(10, TimeUnit.SECONDS), "the flow never started")
    session.newWindow("added")
    val after = grown.join().head.snapshot.windows.size
    s"windows went from $before to $after"
  }
}
