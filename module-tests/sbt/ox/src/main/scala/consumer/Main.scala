package consumer

import io.github.libtmux.scaladsl.oxdirect.{
  Delivery,
  Flows,
  LiveView,
  Observation,
  PaneId,
  QueryTarget,
  Server,
  Session,
  SessionSpec
}
import io.github.libtmux.scaladsl.oxdirect.Flows.{failOnGap, values}

// Exercises oxdirect re-exports, opaque mirror extensions, Delivery helpers,
// QueryTarget, and Flow operators under -language:strictEquality.
@main def run(): Unit = {
  val d: Delivery[String] = Delivery.Event("ok")
  val spec = SessionSpec(name = Some("sbt-ox"))
    .copy(firstWindowName = Some("m"))
    .withCommand("cat")
  val id = PaneId("%1")
  val _: Option[Server] = None
  val _: Option[Session] = None
  val _: Option[LiveView] = None
  val _: Option[Observation[String]] = None
  val _ = summon[QueryTarget[io.github.libtmux.scaladsl.Pane]]
  assert(
    spec.name.contains("sbt-ox") &&
      id.value == "%1" &&
      d.toOption.contains("ok") &&
      d.getOrElse("no") == "ok"
  )
  println("resolved " + Flows.getClass.getName)
}

def checkOxFlows(live: LiveView): Unit = {
  val _ = Flows.liveView(live).take(1)
  val _ = Flows.liveViewAfter(live, 0L).take(1)
  val _ = (values[String], failOnGap[String])
}
