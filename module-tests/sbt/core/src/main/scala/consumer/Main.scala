package consumer

import io.github.libtmux.scaladsl.{
  Pane,
  PaneId,
  Server,
  SessionSpec,
  TextOutcome
}
import scala.concurrent.duration.*

// Exercises generated fields, strict equality, public spec copy, varargs
// withCommand, and server extensions under -language:strictEquality.
@main def run(): Unit = {
  val spec = SessionSpec(name = Some("sbt-core"))
    .copy(firstWindowName = Some("main"))
    .withCommand("sh", "-c", "true")
  val id = PaneId("%1")
  val outcome = TextOutcome.Appeared
  assert(spec.name.contains("sbt-core") && id == id && outcome == TextOutcome.Appeared)
  println("resolved " + Pane.id.getClass.getName)
}

def checkDirectCalls(server: Server): Unit = {
  val _ = server.run(Seq("list-sessions"), 5.seconds)
  val _ = server.panes(Pane.id.is(PaneId("%1")))
}
