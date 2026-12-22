package io.github.libtmux.outside

import io.github.libtmux.scaladsl.{
  Client,
  Layout,
  Pane,
  Server,
  Session,
  TextOutcome,
  Window
}
import munit.FunSuite

/** Proves generated operations resolve through companion objects without
  * wildcard imports, wildcard imports shadow no common local names, and enum
  * mirrors preserve exhaustivity, `CanEqual`, and 1:1 ordinal parity with Java.
  */
final class CompanionScopeSuite extends FunSuite {

  def companionOnly(
      server: Server,
      session: Session,
      window: Window,
      pane: Pane,
      client: Client
  ): Unit = {
    val _ = server.panes()
    val _ = session.windows
    val _ = window.panes
    val _ = pane.info.pid
    val _ = pane.info.floating
    val _ = client.name
    val _ = pane.info.id == pane.info.id
    val _ = session.info.id == session.info.id
    val _ = window.info.context == window.info.context
    val _ = pane.sendKeys("echo hi", "Enter")
    val _ = pane.sendKeys(Seq("echo hi", "Enter"))
    val _ = pane.sendLiteral("C-c", "x")
    val _ = pane.sendLiteral(Seq("a", "b"))
    val _ = pane.respawn()
    val _ = pane.respawn("sh", "-c", "true")
    val _ = pane.respawn(Seq("sh", "-c", "true"))
  }

  def wildcardDoesNotShadow(server: Server): Unit = {
    import io.github.libtmux.scaladsl.*
    val config: ServerConfig = server.config
    val name = "s"
    val id = "id"
    val size = 1
    val options = "opt"
    val run = "run"
    assert(
      config.binary.nonEmpty || name == id || size == 0 || options == run
    )
  }

  def exhaustiveTextOutcome(outcome: TextOutcome): String = outcome match {
    case TextOutcome.Appeared       => "appeared"
    case TextOutcome.PresentAtEntry => "present"
    case TextOutcome.TimedOut       => "timed-out"
    case TextOutcome.PaneGone       => "pane-gone"
    case TextOutcome.ServerGone     => "server-gone"
  }

  test("enum mirrors preserve exhaustive match, CanEqual, and Option statics") {
    assertEquals(exhaustiveTextOutcome(TextOutcome.Appeared), "appeared")
    assertEquals(exhaustiveTextOutcome(TextOutcome.PaneGone), "pane-gone")
    assert(TextOutcome.Appeared == TextOutcome.Appeared)
    assertEquals(Layout.byTmuxName("tiled"), Some(Layout.Tiled))
    assertEquals(Layout.byTmuxName("not-a-layout"), None)
    assertEquals(TextOutcome.values.length, 5)
    assert(exhaustiveTextOutcome(TextOutcome.ServerGone) == "server-gone")
  }

  test("enum mirrors match Java enum ordinals 1:1") {
    import io.github.libtmux.scaladsl.*
    assertEquals(
      Direction.values.map(_.asJava).toSeq,
      io.github.libtmux.Direction.values().toSeq
    )
    assertEquals(
      Layout.values.map(_.asJava).toSeq,
      io.github.libtmux.Layout.values().toSeq
    )
    assertEquals(
      PaneMode.values.map(_.asJava).toSeq,
      io.github.libtmux.PaneMode.values().toSeq
    )
    assertEquals(
      SplitDirection.values.map(_.asJava).toSeq,
      io.github.libtmux.SplitDirection.values().toSeq
    )
    assertEquals(
      TextOutcome.values.map(_.asJava).toSeq,
      io.github.libtmux.TextOutcome.values().toSeq
    )
    assertEquals(
      WakeReason.values.map(_.asJava).toSeq,
      io.github.libtmux.WakeReason.values().toSeq
    )
    assertEquals(
      WindowPlacement.values.map(_.asJava).toSeq,
      io.github.libtmux.WindowPlacement.values().toSeq
    )
    assertEquals(
      OperationOutcome.values.map(_.asJava).toSeq,
      io.github.libtmux.batch.OperationOutcome.values().toSeq
    )
    assertEquals(
      DispatchOutcome.values.map(_.asJava).toSeq,
      io.github.libtmux.transport.DispatchOutcome.values().toSeq
    )
    assertEquals(
      Idempotence.values.map(_.asJava).toSeq,
      io.github.libtmux.transport.Idempotence.values().toSeq
    )
    assertEquals(
      EndReason.values.map(_.asJava).toSeq,
      io.github.libtmux.control.EventSubscription.EndReason.values().toSeq
    )
    assertEquals(
      PaneRun.Outcome.values.map(_.asJava).toSeq,
      io.github.libtmux.PaneRun.Outcome.values().toSeq
    )
  }

  test("cardinality helpers are exported from io.github.libtmux.scaladsl") {
    import io.github.libtmux.scaladsl.{CardinalityError, atMostOne, exactlyOne}
    assertEquals(Vector(1).exactlyOne, Right(1))
    assertEquals(Vector.empty[Int].exactlyOne, Left(CardinalityError.NoMatch))
    assertEquals(Vector(1).atMostOne, Right(Some(1)))
  }

  test("spec, config, launch, and report support named-tuple unapply") {
    import io.github.libtmux.scaladsl.{
      DispatchOutcome,
      ExitBehavior,
      OperationReport,
      PaneSize,
      PaneStart,
      ServerConfig,
      ServerEndpoint,
      ServerLaunch,
      SessionSizing,
      SessionSpec,
      SplitDirection,
      SplitSpec,
      WindowCollision,
      WindowIndex,
      WindowPlacement,
      WindowSpec
    }
    import java.nio.file.Path
    import java.time.Duration
    import scala.concurrent.duration.*

    val session = SessionSpec(
      name = Some("demo"),
      firstWindowName = Some("main"),
      command = Seq("cat"),
      sizing = SessionSizing.WithoutSize,
      detachOthers = true,
      clientFlags = Seq("ignore-size")
    )
    session match {
      case SessionSpec(
            name = n,
            command = cmd,
            detachOthers = doOthers,
            sizing = sz
          ) =>
        assertEquals(n, Some("demo"))
        assertEquals(cmd, Vector("cat"))
        assertEquals(doOthers, true)
        assertEquals(sz, SessionSizing.WithoutSize)
    }
    session match {
      case SessionSpec(n, firstWin, _, _, _, detached, _, _, flags) =>
        assertEquals(n, Some("demo"))
        assertEquals(firstWin, Some("main"))
        assertEquals(detached, true)
        assertEquals(flags, Vector("ignore-size"))
    }

    val window = WindowSpec(
      name = Some("logs"),
      command = Seq("tail"),
      placement = Some(WindowPlacement.After),
      index = Some(WindowIndex(3)),
      onExisting = WindowCollision.Replace
    )
    window match {
      case WindowSpec(name = n, index = idx, onExisting = onEx) =>
        assertEquals(n, Some("logs"))
        assertEquals(idx, Some(WindowIndex(3)))
        assertEquals(onEx, WindowCollision.Replace)
    }

    val split = SplitSpec(
      direction = SplitDirection.Right,
      size = Some(PaneSize.Percent(40)),
      start = PaneStart.command("sh", "-c", "true"),
      exitBehavior = ExitBehavior.Keep(Some("done")),
      style = Some("fg=green")
    )
    split match {
      case SplitSpec(
            direction = d,
            size = s,
            exitBehavior = eb,
            style = st
          ) =>
        assertEquals(d, SplitDirection.Right)
        assertEquals(s, Some(PaneSize.Percent(40)))
        assertEquals(eb, ExitBehavior.Keep(Some("done")))
        assertEquals(st, Some("fg=green"))
    }

    val cfg = ServerConfig(
      binary = "tmux",
      endpoint = ServerEndpoint.NamedSocket("w46-test"),
      defaultTimeout = 5.seconds,
      force256Colors = true,
      maxConcurrentCommands = 4
    )
    cfg match {
      case ServerConfig(
            binary = bin,
            endpoint = ep,
            defaultTimeout = dt,
            maxConcurrentCommands = max
          ) =>
        assertEquals(bin, "tmux")
        assertEquals(ep, ServerEndpoint.NamedSocket("w46-test"))
        assertEquals(dt, 5.seconds)
        assertEquals(max, 4)
    }

    val launch = ServerLaunch(
      binary = "tmux",
      root = Path.of("/tmp/libtmux-java-test"),
      timeout = 10.seconds
    )
    launch match {
      case ServerLaunch(binary = bin, root = r, timeout = t) =>
        assertEquals(bin, "tmux")
        assertEquals(r, Path.of("/tmp/libtmux-java-test"))
        assertEquals(t, 10.seconds)
    }

    val report = OperationReport.fromJava(
      new io.github.libtmux.transport.OperationReport(
        7L,
        java.util.List.of("list-panes"),
        io.github.libtmux.transport.DispatchOutcome.COMPLETE,
        java.util.OptionalInt.of(0),
        2,
        0,
        "",
        Duration.ofMillis(3),
        Duration.ofMillis(9)
      )
    )
    report match {
      case OperationReport(
            id = id,
            verbs = verbs,
            certainty = cert,
            exitCode = code,
            elapsed = el
          ) =>
        assertEquals(id, 7L)
        assertEquals(verbs, Vector("list-panes"))
        assertEquals(cert, DispatchOutcome.Complete)
        assertEquals(code, Some(0))
        assertEquals(el, 9.millis)
    }
  }
}
