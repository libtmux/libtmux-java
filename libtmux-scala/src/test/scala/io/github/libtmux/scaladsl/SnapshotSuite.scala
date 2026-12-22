package io.github.libtmux.scaladsl

import io.github.libtmux.{
  Dimensions as JavaDimensions,
  PaneEdges as JavaPaneEdges,
  PaneId as JavaPaneId,
  PanePosition as JavaPanePosition,
  SessionId as JavaSessionId,
  TmuxVersion as JavaTmuxVersion
}
import io.github.libtmux.snapshot.{
  ClientState as JavaClientState,
  PaneState as JavaPaneState,
  ServerSnapshot as JavaServerSnapshot,
  SessionState as JavaSessionState,
  WindowState as JavaWindowState
}
import java.time.Instant
import java.util.{ArrayList, List as JList, Optional, OptionalLong}
import munit.FunSuite
import scala.jdk.OptionConverters.RichOptional

/** Exercises the Scala opaque mirrors [[ServerSnapshot]], [[PaneState]],
  * [[WindowState]], [[SessionState]], and [[ClientState]] over real Java
  * records, pinning grouping and `Option` boundary behavior.
  */
final class SnapshotSuite extends FunSuite {
  private val session = SessionId("$0")
  private val other = SessionId("$1")
  private val window = WindowId("@0")
  private val contexts = Vector(
    WindowContext(session, WindowIndex(0), window),
    WindowContext(session, WindowIndex(2), window),
    WindowContext(other, WindowIndex(1), window)
  )
  private val size = Dimensions(80, 24)

  private def buildSnapshot: ServerSnapshot = {
    val windows = new ArrayList[JavaWindowState]()
    val panes = new ArrayList[JavaPaneState]()
    contexts.foreach { context =>
      windows.add(
        new JavaWindowState(
          context.asJava,
          "editor",
          true,
          1,
          true,
          size.asJava,
          "layout"
        )
      )
      panes.add(
        new JavaPaneState(
          context.asJava,
          new JavaPaneId("%0"),
          0,
          true,
          "cat",
          size.asJava,
          new JavaPanePosition(0, 0),
          "",
          "",
          OptionalLong.empty(),
          new JavaPaneEdges(true, true, true, true),
          Optional.empty[java.lang.Boolean]()
        )
      )
    }
    ServerSnapshot.wrap(
      JavaServerSnapshot.of(
        Instant.EPOCH,
        123L,
        new JavaTmuxVersion(3, 3, "a"),
        JList.of(
          new JavaSessionState(session.asJava, "one", false, 2),
          new JavaSessionState(other.asJava, "two", false, 1)
        ),
        windows,
        panes,
        JList.of(new JavaClientState("client", Optional.empty[JavaSessionId]()))
      )
    )
  }

  test("opaque mirrors preserve linked occurrences and optional metadata") {
    val snapshot = buildSnapshot
    assertEquals(snapshot.capturedAt, Instant.EPOCH)
    assertEquals(snapshot.serverPid, Some(123L))
    assertEquals(snapshot.windows.map(_.context), contexts)
    assertEquals(snapshot.panes.map(_.context), contexts)
    assertEquals(snapshot.panes.map(_.id).distinct, Vector(PaneId("%0")))
    assertEquals(
      snapshot.windowsOf(session).map(_.context),
      contexts.take(2)
    )
    assertEquals(snapshot.panesOf(contexts(2)).size, 1)
    assertEquals(snapshot.panes.map(_.pid), Vector(None, None, None))
    assertEquals(snapshot.panes.map(_.floating), Vector(None, None, None))
    assertEquals(snapshot.panes.map(_.currentPath), Vector("", "", ""))
    assertEquals(snapshot.clients.head.session, None)
    assertEquals(snapshot.session("missing"), None)
  }

  test("opaque PaneState distinguishes absent from false and process zero") {
    val state = PaneState.wrap(
      new JavaPaneState(
        contexts.head.asJava,
        new JavaPaneId("%0"),
        0,
        false,
        "",
        new JavaDimensions(80, 24),
        new JavaPanePosition(0, 0),
        "",
        "/tmp",
        OptionalLong.of(0L),
        new JavaPaneEdges(false, false, false, false),
        Optional.of(java.lang.Boolean.FALSE)
      )
    )
    assertEquals(state.pid, Some(0L))
    assertEquals(state.floating, Some(false))
    assertEquals(state.currentPath, "/tmp")
    val PaneId(rawId) = state.id
    assertEquals(rawId, "%0")
    val WindowContext(s, i, w) = state.context
    assertEquals((s, i, w), (session, WindowIndex(0), window))
    val ctx = state.context
    val snap = buildSnapshot
    assertEquals(snap.session(ctx.session).map(_.id), Some(session))
    assertEquals(snap.windowsOf(ctx.session).map(_.context), contexts.take(2))
    assert(ctx.window == window)
    assert(SessionId(session.asJava) == session)
    assert(
      PaneStart.fromJava(PaneStart.command("cat").asJava) == PaneStart.Command(
        Vector("cat")
      )
    )
    val ver = TmuxVersion(3, 7, "a", true, "rc1")
    val TmuxVersion(maj, min, patch, dev, pre) = ver
    assertEquals((maj, min, patch, dev, pre), (3, 7, "a", true, "rc1"))
    val gap: Delivery[String] = Delivery.Gap(4L)
    val gapErr = intercept[ObservationGapException](gap.kept)
    assertEquals(gapErr.missed, 4L)
    assertEquals(Delivery.Event("abc").map(_.length), Delivery.Event(3))
    assertEquals(gap.map(_.length), Delivery.Gap(4L))
    assertEquals(Delivery.Event("abc").fold(_ => -1)(_.length), 3)
    assertEquals(gap.fold(identity)(_.length.toLong), 4L)
    assert(Delivery.Event("abc").isEvent)
    assert(!Delivery.Event("abc").isGap)
    assert(!gap.isEvent)
    assert(gap.isGap)
    assertEquals(Delivery.Event("abc").toEither, Right("abc"))
    assertEquals(gap.toEither, Left(4L))
    assertEquals(
      Delivery.Event("abc").flatMap(s => Delivery.Event(s.length)),
      Delivery.Event(3)
    )
    assertEquals(
      Delivery.Event("abc").flatMap(_ => Delivery.Gap(2L)),
      Delivery.Gap(2L)
    )
    assertEquals(gap.flatMap(s => Delivery.Event(s.length)), Delivery.Gap(4L))
    val namedPane = state match {
      case PaneState(id = pid, currentPath = path, pid = Some(osPid)) =>
        (pid, path, osPid)
      case _ => fail("expected PaneState named match")
    }
    assertEquals(namedPane, (PaneId("%0"), "/tmp", 0L))
    val namedSnap = snap match {
      case ServerSnapshot(serverPid = spid, panes = ps) => (spid, ps.size)
    }
    assertEquals(namedSnap, (Some(123L), 3))
    val sampleEvent = ControlEvent.fromJava(
      new io.github.libtmux.control.ControlEvent(
        "subscription-changed",
        java.util.List.of("sub1", "%0"),
        Optional.of("hi")
      )
    )
    val namedEv = sampleEvent match {
      case ControlEvent(
            kind = k,
            subscription = sub,
            paneId = Some(pid)
          ) =>
        (k, sub, pid)
      case _ => fail("expected ControlEvent named match")
    }
    assertEquals(namedEv, ("subscription-changed", Some("sub1"), PaneId("%0")))
  }

  test("OptionKey equality compares name and value kind") {
    val historyLimit = OptionKey.int("history-limit")
    assert(historyLimit == OptionKey.HistoryLimit)
    assertEquals(historyLimit.hashCode(), OptionKey.HistoryLimit.hashCode())
    assert(OptionKey.string("mouse") == OptionKey.string("mouse"))
    assert(OptionKey.boolean("mouse") == OptionKey.Mouse)
    assert(!OptionKey.string("mouse").equals(OptionKey.Mouse))
  }

  test("OptionKey.formatJavaValue fails fast on unsupported value types") {
    assertEquals(OptionKey.formatJavaValue(java.lang.Boolean.TRUE), "on")
    assertEquals(OptionKey.formatJavaValue(java.lang.Boolean.FALSE), "off")
    assertEquals(OptionKey.formatJavaValue(Integer.valueOf(42)), "42")
    assertEquals(OptionKey.formatJavaValue("xterm"), "xterm")
    val err = intercept[IllegalArgumentException](
      OptionKey.formatJavaValue(java.lang.Double.valueOf(1.5))
    )
    assert(err.getMessage.contains("java.lang.Double"), err.getMessage)
  }

  test(
    "algebraic spec enums round-trip through SessionSpec, WindowSpec, SplitSpec, and CaptureSpec"
  ) {
    val fixed = SessionSpec(sizing = SessionSizing.Fixed(Dimensions(80, 24)))
    assertEquals(fixed.sizing, SessionSizing.Fixed(Dimensions(80, 24)))
    assertEquals(fixed.size, Some(Dimensions(80, 24)))
    assert(!fixed.isWithoutSize)
    assertEquals(
      SessionSpec(sizing = SessionSizing.WithoutSize).sizing,
      SessionSizing.WithoutSize
    )
    assertEquals(SessionSpec().sizing, SessionSizing.Default)

    val replace = WindowSpec(onExisting = WindowCollision.Replace)
    assertEquals(replace.onExisting, WindowCollision.Replace)
    assert(replace.replaceExisting)
    assert(!replace.reuseExisting)
    val reuse = WindowSpec(onExisting = WindowCollision.Reuse)
    assertEquals(reuse.onExisting, WindowCollision.Reuse)
    assert(!reuse.replaceExisting)
    assert(reuse.reuseExisting)
    assertEquals(WindowSpec().onExisting, WindowCollision.Fail)

    val splitCmd = SplitSpec(
      size = Some(PaneSize.Percent(40)),
      start = PaneStart.command("cat")
    )
    assertEquals(splitCmd.size, Some(PaneSize.Percent(40)))
    assertEquals(splitCmd.start, PaneStart.Command(Vector("cat")))

    val capture = CaptureSpec(
      from = Some(CaptureStart.StartOfHistory),
      to = Some(CaptureEnd.EndOfHistory),
      trailingSpace = TrailingSpace.Trim
    )
    assert(capture.asJava.toString.nonEmpty)
  }

  test("value and enum mirrors expose uniform fromJava conversions") {
    val buf = new io.github.libtmux.BufferInfo("b0", 12)
    assertEquals(BufferInfo.fromJava(buf), BufferInfo("b0", 12))
    assertEquals(PaneId.fromJava(new JavaPaneId("%7")), PaneId("%7"))
    assertEquals(SessionId.fromJava(new JavaSessionId("$3")), SessionId("$3"))
    assertEquals(
      WindowId.fromJava(new io.github.libtmux.WindowId("@2")),
      WindowId("@2")
    )
    assertEquals(
      WindowIndex.fromJava(new io.github.libtmux.WindowIndex(4)),
      WindowIndex(4)
    )
    assertEquals(
      WindowContext.fromJava(contexts.head.asJava),
      contexts.head
    )
    assertEquals(
      Dimensions.fromJava(new JavaDimensions(80, 24)),
      Dimensions(80, 24)
    )
    assertEquals(
      PanePosition.fromJava(new JavaPanePosition(2, 5)),
      PanePosition(2, 5)
    )
    assertEquals(
      PaneEdges.fromJava(new JavaPaneEdges(true, false, true, false)),
      PaneEdges(true, false, true, false)
    )
    assertEquals(
      TmuxVersion.fromJava(new JavaTmuxVersion(3, 8, "")),
      TmuxVersion(3, 8, "")
    )
    assertEquals(
      Direction.fromJava(io.github.libtmux.Direction.LEFT),
      Direction.Left
    )
    assertEquals(
      Layout.fromJava(io.github.libtmux.Layout.TILED),
      Layout.Tiled
    )
    assertEquals(
      PaneMode.fromJava(io.github.libtmux.PaneMode.COPY),
      PaneMode.Copy
    )
    assertEquals(
      SplitDirection.fromJava(io.github.libtmux.SplitDirection.RIGHT),
      SplitDirection.Right
    )
    assertEquals(
      TextOutcome.fromJava(io.github.libtmux.TextOutcome.TIMED_OUT),
      TextOutcome.TimedOut
    )
    assertEquals(
      WakeReason.fromJava(io.github.libtmux.WakeReason.TIMED_OUT),
      WakeReason.TimedOut
    )
    assertEquals(
      WindowPlacement.fromJava(io.github.libtmux.WindowPlacement.AFTER),
      WindowPlacement.After
    )
    assertEquals(
      OperationOutcome.fromJava(
        io.github.libtmux.batch.OperationOutcome.COMPLETE
      ),
      OperationOutcome.Complete
    )
    assertEquals(
      DispatchOutcome.fromJava(
        io.github.libtmux.transport.DispatchOutcome.COMPLETE
      ),
      DispatchOutcome.Complete
    )
    assertEquals(
      Idempotence.fromJava(io.github.libtmux.transport.Idempotence.IDEMPOTENT),
      Idempotence.Idempotent
    )
    assertEquals(
      EndReason.fromJava(
        io.github.libtmux.control.EventSubscription.EndReason.CLOSED
      ),
      EndReason.Closed
    )
    assertEquals(
      PaneRun.Outcome.fromJava(io.github.libtmux.PaneRun.Outcome.FINISHED),
      PaneRun.Outcome.Finished
    )
  }

  test("ServerEndpoint supports exhaustive matching, flags, and env lookup") {
    val path = java.nio.file.Path.of("/tmp/libtmux-java-test/sock")
    val cases = Vector(
      ServerEndpoint.defaultSocket,
      ServerEndpoint.namedSocket("demo"),
      ServerEndpoint.socketPath(path)
    )
    val labels = cases.map {
      case ServerEndpoint.Default           => "default"
      case ServerEndpoint.NamedSocket(name) => s"named:$name"
      case ServerEndpoint.SocketPath(p)     => s"path:$p"
    }
    assertEquals(labels, Vector("default", "named:demo", s"path:$path"))
    assertEquals(ServerEndpoint.namedSocket("demo").flags, Vector("-L", "demo"))
    assertEquals(
      ServerEndpoint.fromEnvironment(Map("LIBTMUX_SOCKET" -> "env-sock")),
      ServerEndpoint.NamedSocket("env-sock")
    )
    cases.foreach { ep =>
      assertEquals(ServerEndpoint.fromJava(ep.asJava), ep)
    }
  }

  test("ServerConfig accessors and with* copies preserve settings") {
    import scala.concurrent.duration.*
    val cfg = ServerConfig(
      binary = "tmux",
      endpoint = ServerEndpoint.namedSocket("cfg"),
      defaultTimeout = 5.seconds,
      force256Colors = true,
      maxConcurrentCommands = 3
    )
    assertEquals(cfg.binary, "tmux")
    assertEquals(cfg.endpoint, ServerEndpoint.NamedSocket("cfg"))
    assertEquals(cfg.configFile, None)
    assertEquals(cfg.defaultTimeout, 5.seconds)
    assertEquals(cfg.force256Colors, true)
    assertEquals(cfg.maxConcurrentCommands, 3)
    val updated = cfg
      .withDefaultTimeout(9.seconds)
      .withMaxConcurrentCommands(6)
      .withObserver(_ => ())
    assertEquals(updated.defaultTimeout, 9.seconds)
    assertEquals(updated.maxConcurrentCommands, 6)
  }

  test("OperationReport exposes Scala-typed accessors") {
    import io.github.libtmux.transport.{
      DispatchOutcome as JavaDispatchOutcome,
      OperationReport as JavaOperationReport
    }
    import java.time.Duration
    import java.util.OptionalInt
    import scala.concurrent.duration.*
    val report = OperationReport.fromJava(
      new JavaOperationReport(
        7L,
        JList.of("list-panes"),
        JavaDispatchOutcome.COMPLETE,
        OptionalInt.of(0),
        3,
        1,
        "warn",
        Duration.ofMillis(12),
        Duration.ofMillis(34)
      )
    )
    assertEquals(report.id, 7L)
    assertEquals(report.verbs, Vector("list-panes"))
    assertEquals(report.certainty, DispatchOutcome.Complete)
    assertEquals(report.exitCode, Some(0))
    assertEquals(report.stdoutLines, 3)
    assertEquals(report.stderrLines, 1)
    assertEquals(report.boundedError, "warn")
    assertEquals(report.queued, 12.millis)
    assertEquals(report.elapsed, 34.millis)
  }

  test("value mirrors expose nullary Scala properties and cross-Java ==") {
    val paneId = PaneId("%3")
    val sessionId = SessionId("$2")
    val windowId = WindowId("@4")
    val idx = WindowIndex(5)
    val dims = Dimensions(120, 40)
    val pos = PanePosition(10, 20)
    val edges = PaneEdges(top = true, bottom = true, left = true, right = true)
    val buf = BufferInfo("clip", 9)
    val ver = TmuxVersion.parse("3.5a")
    val older = TmuxVersion(3, 4, "")
    assertEquals(paneId.value, "%3")
    assertEquals(sessionId.value, "$2")
    assertEquals(windowId.value, "@4")
    assertEquals(idx.value, 5)
    assertEquals((dims.width, dims.height), (120, 40))
    assertEquals((pos.left, pos.top), (10, 20))
    assert(edges.top && edges.bottom && edges.left && edges.right)
    assert(edges.fillsWindow)
    assertEquals((buf.name, buf.size), ("clip", 9))
    assertEquals((ver.major, ver.minor, ver.patch), (3, 5, "a"))
    assert(!ver.development)
    assertEquals(ver.preRelease, "")
    assert(ver.atLeast(older))
    assert(!older.atLeast(ver))
    assert(ver.sameRelease(TmuxVersion(3, 5, "a")))
    assert(!ver.sameRelease(TmuxVersion(3, 5, "b")))
    assert(!ver.sameRelease(TmuxVersion(3, 5, "a", development = true)))
    assert(paneId == new JavaPaneId("%3"))
    assert(dims == new JavaDimensions(120, 40))
    assert(ver == new JavaTmuxVersion(3, 5, "a"))
  }

  test(
    "PaneOutput.bytes returns an immutable copy and byteBuffer is read-only"
  ) {
    import io.github.libtmux.control.PaneOutput as JavaPaneOutput
    import java.nio.ByteBuffer
    import java.nio.charset.StandardCharsets
    val raw = "hello".getBytes(StandardCharsets.UTF_8)
    val out = PaneOutput.wrap(
      new JavaPaneOutput(new JavaPaneId("%0"), "hello", ByteBuffer.wrap(raw))
    )
    assertEquals(out.pane, PaneId("%0"))
    assertEquals(out.data, "hello")
    assertEquals(out.bytes.toSeq, raw.toSeq)
    val view = out.byteBuffer
    assert(view.isReadOnly)
    val copy = new Array[Byte](view.remaining())
    view.get(copy)
    assertEquals(copy.toSeq, raw.toSeq)
  }

  test("Notification round-trips all 21 cases between Scala and Java") {
    import io.github.libtmux.WindowLayout as JavaWindowLayout
    import io.github.libtmux.control.Notification as JavaNotification
    val layout = WindowLayout.wrap(JavaWindowLayout.of("abcd,80x24,0,0,0"))
    val all: Vector[Notification] = Vector(
      Notification.WindowAdded(WindowId("@1"), attached = true),
      Notification.WindowClosed(WindowId("@1"), attached = false),
      Notification.WindowRenamed(WindowId("@1"), "work", attached = true),
      Notification.WindowPaneChanged(WindowId("@1"), PaneId("%2")),
      Notification.LayoutChanged(WindowId("@1"), layout),
      Notification.SessionChanged(SessionId("$0"), "main"),
      Notification.SessionRenamed(SessionId("$0"), "renamed"),
      Notification.SessionsChanged,
      Notification.SessionWindowChanged(SessionId("$0"), WindowId("@1")),
      Notification.ClientSessionChanged("/dev/pts/1", SessionId("$0"), "main"),
      Notification.ClientDetached("/dev/pts/1"),
      Notification.PaneModeChanged(PaneId("%2")),
      Notification.PasteBufferChanged("buf0"),
      Notification.PasteBufferDeleted("buf0"),
      Notification.SubscriptionChanged(
        "sub",
        "val",
        Some(SessionId("$0")),
        Some(WindowId("@1")),
        Some(PaneId("%2"))
      ),
      Notification.SubscriptionChanged("sub", "val", None, None, None),
      Notification.Pause(PaneId("%2")),
      Notification.Continue(PaneId("%2")),
      Notification.Message("hi"),
      Notification.ConfigError("bad line"),
      Notification.Exit(Some("bye")),
      Notification.Exit(None),
      Notification.Unknown("future-event")
    )
    all.foreach { n =>
      val j: JavaNotification = n.asJava
      assertEquals(Notification.fromJava(j), n)
    }
  }

  test("PaneSize, spec getters, and ServerConfig with* helpers round-trip") {
    import java.nio.file.Path
    import scala.concurrent.duration.*
    assertEquals(PaneSize.cells(12).flagValue, "12")
    assertEquals(PaneSize.percent(35).flagValue, "35%")
    assertEquals(
      PaneSize.fromJava(PaneSize.Cells(12).asJava),
      PaneSize.Cells(12)
    )
    assertEquals(
      PaneSize.fromJava(PaneSize.Percent(35).asJava),
      PaneSize.Percent(35)
    )
    intercept[IllegalArgumentException](PaneSize.cells(0))
    intercept[IllegalArgumentException](PaneSize.Cells(0))
    intercept[IllegalArgumentException](PaneSize.Cells(-1))
    intercept[IllegalArgumentException](PaneSize.percent(0))
    intercept[IllegalArgumentException](PaneSize.Percent(0))
    intercept[IllegalArgumentException](PaneSize.Percent(101))
    intercept[IllegalArgumentException](PaneSize.percent(101))
    intercept[IllegalArgumentException](PaneSize.Cells(10).copy(count = 0))
    intercept[IllegalArgumentException](PaneSize.Percent(50).copy(share = 101))

    val dir = Path.of("/tmp/libtmux-java-test")
    val sessionSpec = SessionSpec(
      name = Some("s"),
      firstWindowName = Some("w0"),
      command = Seq("/bin/sh"),
      directory = Some(dir),
      environment = Map("A" -> "1"),
      sizing = SessionSizing.Fixed(Dimensions(80, 24)),
      detachOthers = true,
      clientFlags = Seq("no-output")
    )
    assertEquals(sessionSpec.name, Some("s"))
    assertEquals(sessionSpec.firstWindowName, Some("w0"))
    assertEquals(sessionSpec.command, Vector("/bin/sh"))
    assertEquals(sessionSpec.directory, Some(dir))
    assertEquals(sessionSpec.environment, Map("A" -> "1"))
    assertEquals(sessionSpec.size, Some(Dimensions(80, 24)))
    assert(!sessionSpec.isWithoutSize)
    assert(sessionSpec.detachOthers)
    assertEquals(sessionSpec.clientFlags, Vector("no-output"))

    val windowSpec = WindowSpec(
      name = Some("w1"),
      command = Seq("cat"),
      directory = Some(dir),
      environment = Map("B" -> "2"),
      detached = true,
      placement = Some(WindowPlacement.After),
      index = Some(3),
      onExisting = WindowCollision.Replace
    )
    assertEquals(windowSpec.name, Some("w1"))
    assertEquals(windowSpec.command, Vector("cat"))
    assertEquals(windowSpec.directory, Some(dir))
    assertEquals(windowSpec.environment, Map("B" -> "2"))
    assert(windowSpec.detached)
    assertEquals(windowSpec.placement, Some(WindowPlacement.After))
    assertEquals(windowSpec.index, Some(WindowIndex(3)))
    assertEquals(
      WindowSpec(index = Some(WindowIndex(4))).index,
      Some(WindowIndex(4))
    )
    assertEquals(
      windowSpec.copy(index = Some(WindowIndex(5))).index,
      Some(WindowIndex(5))
    )
    assertEquals(
      windowSpec.withIndex(WindowIndex(6)).index,
      Some(WindowIndex(6))
    )
    assertEquals(windowSpec.withIndex(7).index, Some(WindowIndex(7)))
    assert(windowSpec.replaceExisting)
    assert(!windowSpec.reuseExisting)

    val splitSpec = SplitSpec(
      direction = SplitDirection.Right,
      size = Some(PaneSize.Percent(40)),
      start = PaneStart.Empty,
      directory = Some(dir),
      environment = Map("C" -> "3"),
      detached = true,
      fullWindow = true,
      zoomed = true,
      exitBehavior = ExitBehavior.Keep(Some("done")),
      style = Some("bg=black"),
      activeBorderStyle = Some("fg=green"),
      inactiveBorderStyle = Some("fg=blue")
    )
    assertEquals(splitSpec.direction, SplitDirection.Right)
    assertEquals(splitSpec.size, Some(PaneSize.Percent(40)))
    assertEquals(splitSpec.start, PaneStart.Empty)
    assertEquals(splitSpec.directory, Some(dir))
    assertEquals(splitSpec.environment, Map("C" -> "3"))
    assert(splitSpec.detached && splitSpec.fullWindow && splitSpec.zoomed)
    assert(splitSpec.asJava.keepOnExit())
    assertEquals(splitSpec.asJava.exitMessage().toScala, Some("done"))
    assertEquals(splitSpec.exitBehavior, ExitBehavior.Keep(Some("done")))
    assertEquals(splitSpec.style, Some("bg=black"))
    assertEquals(splitSpec.activeBorderStyle, Some("fg=green"))
    assertEquals(splitSpec.inactiveBorderStyle, Some("fg=blue"))

    val launch = ServerLaunch(
      binary = "tmux",
      configFile = Some(dir.resolve("tmux.conf")),
      root = dir,
      timeout = 7.seconds
    )
    assertEquals(launch.binary, "tmux")
    assertEquals(launch.configFile, Some(dir.resolve("tmux.conf")))
    assertEquals(launch.root, dir)
    assertEquals(launch.timeout, 7.seconds)

    val cfg = ServerConfig(binary = "tmux")
      .withBinary("/usr/bin/tmux")
      .withEndpoint(ServerEndpoint.NamedSocket("alt"))
      .withConfigFile(dir.resolve("alt.conf"))
      .withForce256Colors(true)
    assertEquals(cfg.binary, "/usr/bin/tmux")
    assertEquals(cfg.endpoint, ServerEndpoint.NamedSocket("alt"))
    assertEquals(cfg.configFile, Some(dir.resolve("alt.conf")))
    assert(cfg.force256Colors)

    val sCopy = SessionSpec()
      .withName("s2")
      .withFirstWindowName("main")
      .withCommand(Seq("/bin/sh"))
      .withDirectory(dir)
      .withEnvironment(Map("K" -> "V"))
      .withSizing(SessionSizing.WithoutSize)
      .withDetachOthers(true)
      .withClientFlags(Seq("read-only"))
    assertEquals(sCopy.name, Some("s2"))
    assertEquals(sCopy.firstWindowName, Some("main"))
    assertEquals(sCopy.command, Vector("/bin/sh"))
    assertEquals(sCopy.directory, Some(dir))
    assertEquals(sCopy.environment, Map("K" -> "V"))
    assertEquals(sCopy.sizing, SessionSizing.WithoutSize)
    assert(sCopy.detachOthers)
    assertEquals(sCopy.clientFlags, Vector("read-only"))

    val wCopy = WindowSpec()
      .withName("w2")
      .withCommand(Seq("cat"))
      .withDirectory(dir)
      .withEnvironment(Map("X" -> "Y"))
      .withDetached(true)
      .withPlacement(WindowPlacement.Before)
      .withIndex(2)
      .withOnExisting(WindowCollision.Reuse)
    assertEquals(wCopy.name, Some("w2"))
    assertEquals(wCopy.command, Vector("cat"))
    assertEquals(wCopy.directory, Some(dir))
    assertEquals(wCopy.environment, Map("X" -> "Y"))
    assert(wCopy.detached)
    assertEquals(wCopy.placement, Some(WindowPlacement.Before))
    assertEquals(wCopy.index, Some(WindowIndex(2)))
    assertEquals(wCopy.onExisting, WindowCollision.Reuse)

    val spCopy = SplitSpec()
      .withDirection(SplitDirection.Left)
      .withSize(PaneSize.Cells(20))
      .withStart(PaneStart.Empty)
      .withDirectory(dir)
      .withEnvironment(Map("P" -> "Q"))
      .withDetached(true)
      .withFullWindow(true)
      .withZoomed(true)
      .withExitBehavior(ExitBehavior.Keep(Some("bye")))
      .withStyle("bg=black")
      .withActiveBorderStyle("fg=green")
      .withInactiveBorderStyle("fg=red")
    assertEquals(spCopy.direction, SplitDirection.Left)
    assertEquals(spCopy.size, Some(PaneSize.Cells(20)))
    assertEquals(spCopy.start, PaneStart.Empty)
    assertEquals(spCopy.directory, Some(dir))
    assertEquals(spCopy.environment, Map("P" -> "Q"))
    assert(spCopy.detached && spCopy.fullWindow && spCopy.zoomed)
    assertEquals(spCopy.exitBehavior, ExitBehavior.Keep(Some("bye")))
    assertEquals(spCopy.style, Some("bg=black"))
    assertEquals(spCopy.activeBorderStyle, Some("fg=green"))
    assertEquals(spCopy.inactiveBorderStyle, Some("fg=red"))

    val lCopy = ServerLaunch()
      .withBinary("/usr/bin/tmux")
      .withConfigFile(dir.resolve("l.conf"))
      .withRoot(dir)
      .withTimeout(9.seconds)
    assertEquals(lCopy.binary, "/usr/bin/tmux")
    assertEquals(lCopy.configFile, Some(dir.resolve("l.conf")))
    assertEquals(lCopy.root, dir)
    assertEquals(lCopy.timeout, 9.seconds)
    assert(sCopy == sCopy.asJava)
    assert(wCopy == wCopy.asJava)
    assert(spCopy == spCopy.asJava)
    assert(cfg == cfg.asJava)
    assert(lCopy == lCopy.asJava)
    assertEquals(sCopy.withoutName.name, None)
    assertEquals(sCopy.withoutFirstWindowName.firstWindowName, None)
    assertEquals(sCopy.withoutDirectory.directory, None)
    assertEquals(wCopy.withoutName.name, None)
    assertEquals(wCopy.withoutDirectory.directory, None)
    assertEquals(wCopy.withoutPlacement.placement, None)
    assertEquals(wCopy.withoutIndex.index, None)
    assertEquals(spCopy.withoutSize.size, None)
    assertEquals(spCopy.withoutDirectory.directory, None)
    assertEquals(spCopy.withoutStyle.style, None)
    assertEquals(spCopy.withoutActiveBorderStyle.activeBorderStyle, None)
    assertEquals(spCopy.withoutInactiveBorderStyle.inactiveBorderStyle, None)
    assertEquals(lCopy.withoutConfigFile.configFile, None)
    assert(TmuxVersion(3, 4, "") < TmuxVersion(3, 5, ""))
    assert(TmuxVersion(3, 4, "") <= TmuxVersion(3, 4, ""))
    assert(TmuxVersion(3, 8, "") > TmuxVersion(3, 7, "a"))
    assert(TmuxVersion(3, 8, "") >= TmuxVersion(3, 8, ""))
    assert(WindowIndex(0) < WindowIndex(2))
    assert(WindowIndex(2) <= WindowIndex(2))
    assert(WindowIndex(3) > WindowIndex(1))
    assert(WindowIndex(3) >= WindowIndex(3))
    assertEquals(
      Vector(WindowIndex(3), WindowIndex(0), WindowIndex(2)).sorted,
      Vector(WindowIndex(0), WindowIndex(2), WindowIndex(3))
    )
    val nonStaticServerConfigFields =
      classOf[io.github.libtmux.ServerConfig].getDeclaredFields.count(f =>
        !java.lang.reflect.Modifier.isStatic(f.getModifiers)
      )
    assertEquals(nonStaticServerConfigFields, 7)
    val observed = new java.util.concurrent.atomic.AtomicInteger()
    val sampleReport = new io.github.libtmux.transport.OperationReport(
      1L,
      java.util.List.of("list-sessions"),
      io.github.libtmux.transport.DispatchOutcome.COMPLETE,
      java.util.OptionalInt.of(0),
      0,
      0,
      "",
      java.time.Duration.ZERO,
      java.time.Duration.ofMillis(1)
    )
    val fullCfg = ServerConfig(
      binary = "/usr/bin/tmux",
      endpoint = ServerEndpoint.NamedSocket("alt"),
      configFile = Some(dir.resolve("alt.conf")),
      defaultTimeout = 17.seconds,
      force256Colors = true,
      observer = Some((_: OperationReport) => {
        val _ = observed.incrementAndGet()
      }),
      maxConcurrentCommands = 9
    )
    val cfgNoFile = fullCfg.withoutConfigFile
    assertEquals(cfgNoFile.configFile, None)
    assertEquals(cfgNoFile.binary, "/usr/bin/tmux")
    assertEquals(cfgNoFile.endpoint, ServerEndpoint.NamedSocket("alt"))
    assertEquals(cfgNoFile.defaultTimeout, 17.seconds)
    assert(cfgNoFile.force256Colors)
    assertEquals(cfgNoFile.maxConcurrentCommands, 9)
    assert(cfgNoFile.observer.isDefined)
    cfgNoFile.observer.foreach(_(OperationReport.fromJava(sampleReport)))
    assertEquals(observed.get(), 1)
    val cfgNoObs = fullCfg.withoutObserver
    assertEquals(cfgNoObs.configFile, Some(dir.resolve("alt.conf")))
    assertEquals(cfgNoObs.binary, "/usr/bin/tmux")
    assertEquals(cfgNoObs.endpoint, ServerEndpoint.NamedSocket("alt"))
    assertEquals(cfgNoObs.defaultTimeout, 17.seconds)
    assert(cfgNoObs.force256Colors)
    assertEquals(cfgNoObs.maxConcurrentCommands, 9)
    assertEquals(cfgNoObs.observer, None)
    assertEquals(ServerConfig().observer, None)
    assertEquals(observed.get(), 1)
    Direction.values.foreach(v => assertEquals(Direction.fromJava(v.asJava), v))
    Layout.values.foreach(v => assertEquals(Layout.fromJava(v.asJava), v))
    PaneMode.values.foreach(v => assertEquals(PaneMode.fromJava(v.asJava), v))
    SplitDirection.values.foreach(v =>
      assertEquals(SplitDirection.fromJava(v.asJava), v)
    )
    TextOutcome.values.foreach(v =>
      assertEquals(TextOutcome.fromJava(v.asJava), v)
    )
    WakeReason.values.foreach(v =>
      assertEquals(WakeReason.fromJava(v.asJava), v)
    )
    WindowPlacement.values.foreach(v =>
      assertEquals(WindowPlacement.fromJava(v.asJava), v)
    )
    OperationOutcome.values.foreach(v =>
      assertEquals(OperationOutcome.fromJava(v.asJava), v)
    )
    DispatchOutcome.values.foreach(v =>
      assertEquals(DispatchOutcome.fromJava(v.asJava), v)
    )
    Idempotence.values.foreach(v =>
      assertEquals(Idempotence.fromJava(v.asJava), v)
    )
    EndReason.values.foreach(v => assertEquals(EndReason.fromJava(v.asJava), v))
    PaneRun.Outcome.values.foreach(v =>
      assertEquals(PaneRun.Outcome.fromJava(v.asJava), v)
    )
  }

  test("matching accepts any Seq[Pane] including List") {
    val panes: List[Pane] = Nil
    assertEquals(panes.matching(Pane.command.is("cat")), Vector.empty)
  }

  test("WindowLayout enum matches Classic/Json and round-trips with Java") {
    import io.github.libtmux.WindowLayout as JavaWindowLayout
    val classic = WindowLayout.of("abcd,80x24,0,0,0")
    val json = WindowLayout.of("{\"id\":0}")
    classic match {
      case WindowLayout.Classic(v) => assertEquals(v, "abcd,80x24,0,0,0")
      case WindowLayout.Json(v)    => fail(s"expected Classic, got Json($v)")
    }
    json match {
      case WindowLayout.Json(v)    => assertEquals(v, "{\"id\":0}")
      case WindowLayout.Classic(v) => fail(s"expected Json, got Classic($v)")
    }
    assertEquals(classic.value, "abcd,80x24,0,0,0")
    assertEquals(json.value, "{\"id\":0}")
    assertEquals(WindowLayout.fromJava(classic.asJava), classic)
    assertEquals(WindowLayout.fromJava(json.asJava), json)
    assertEquals(
      WindowLayout.fromJava(JavaWindowLayout.of("{\"id\":1}")),
      WindowLayout.Json("{\"id\":1}")
    )
  }

  test("record mirrors expose fromJava, cross-Java ==, and ordered env") {
    import io.github.libtmux.control.{
      ControlReply as JavaControlReply,
      EventSubscription as JavaEventSubscription,
      PaneOutput as JavaPaneOutput
    }
    import io.github.libtmux.transport.{CommandResult as JavaCommandResult}
    import java.nio.ByteBuffer
    import java.nio.charset.StandardCharsets
    val snap = buildSnapshot
    val jSnap = snap.asJava
    assert(ServerSnapshot.fromJava(jSnap) == snap)
    assert(snap == jSnap)
    val pState = snap.panes.head
    assert(PaneState.fromJava(pState.asJava) == pState)
    assert(pState == pState.asJava)
    val jCmd = new JavaCommandResult(
      0,
      JList.of("ok"),
      JList.of()
    )
    assert(CommandResult.fromJava(jCmd) == jCmd)
    val jReply = new JavaControlReply(
      io.github.libtmux.batch.OperationOutcome.COMPLETE,
      JList.of("done")
    )
    assert(ControlReply.fromJava(jReply) == jReply)
    val jOut = new JavaPaneOutput(
      new JavaPaneId("%0"),
      "hi",
      ByteBuffer.wrap("hi".getBytes(StandardCharsets.UTF_8))
    )
    assert(PaneOutput.fromJava(jOut) == jOut)
    val jTerm = new JavaEventSubscription.Termination(
      JavaEventSubscription.EndReason.CLOSED,
      Optional.empty()
    )
    assert(Termination.fromJava(jTerm) == jTerm)

    val ordered = scala.collection.immutable.VectorMap(
      "Z" -> "last",
      "A" -> "first",
      "M" -> "mid"
    )
    assertEquals(
      SessionSpec(environment = ordered).environment.keys.toSeq,
      Seq("Z", "A", "M")
    )
    assertEquals(
      WindowSpec(environment = ordered).environment.keys.toSeq,
      Seq("Z", "A", "M")
    )
    assertEquals(
      SplitSpec(environment = ordered).environment.keys.toSeq,
      Seq("Z", "A", "M")
    )
  }

  test("unapply extracts snapshot, identity, control, and wait mirrors") {
    import io.github.libtmux.control.{
      ControlEvent as JavaControlEvent,
      ControlReply as JavaControlReply,
      EventSubscription as JavaEventSubscription,
      PaneOutput as JavaPaneOutput
    }
    import io.github.libtmux.{
      TextOutcome as JavaTextOutcome,
      TextWait as JavaTextWait
    }
    import java.nio.ByteBuffer
    import java.nio.charset.StandardCharsets
    import scala.util.Using
    val snap = buildSnapshot
    snap match {
      case ServerSnapshot(
            at,
            pid,
            start,
            ver,
            sessions,
            windows,
            panes,
            clients
          ) =>
        assertEquals(at, snap.capturedAt)
        assertEquals(pid, snap.serverPid)
        assertEquals(start, snap.serverStartTime)
        assertEquals(ver, snap.serverVersion)
        assertEquals(sessions, snap.sessions)
        assertEquals(windows, snap.windows)
        assertEquals(panes, snap.panes)
        assertEquals(clients, snap.clients)
    }
    snap.sessions.head match {
      case SessionState(id, name, attached, count) =>
        assertEquals(id, snap.sessions.head.id)
        assertEquals(name, snap.sessions.head.name)
        assertEquals(attached, snap.sessions.head.attached)
        assertEquals(count, snap.sessions.head.windows)
    }
    snap.windows.head match {
      case WindowState(ctx, name, active, panes, linked, size, layout) =>
        assertEquals(ctx, snap.windows.head.context)
        assertEquals(name, snap.windows.head.name)
        assertEquals(active, snap.windows.head.active)
        assertEquals(panes, snap.windows.head.panes)
        assertEquals(linked, snap.windows.head.linked)
        assertEquals(size, snap.windows.head.size)
        assertEquals(layout, snap.windows.head.layout)
    }
    snap.panes.head match {
      case PaneState(
            ctx,
            id,
            idx,
            active,
            cmd,
            size,
            pos,
            title,
            path,
            pid,
            edges,
            floating
          ) =>
        val p = snap.panes.head
        assertEquals(ctx, p.context)
        assertEquals(id, p.id)
        assertEquals(idx, p.index)
        assertEquals(active, p.active)
        assertEquals(cmd, p.currentCommand)
        assertEquals(size, p.size)
        assertEquals(pos, p.position)
        assertEquals(title, p.title)
        assertEquals(path, p.currentPath)
        assertEquals(pid, p.pid)
        assertEquals(edges, p.edges)
        assertEquals(floating, p.floating)
    }
    snap.clients.head match {
      case ClientState(name, session) =>
        assertEquals(name, snap.clients.head.name)
        assertEquals(session, snap.clients.head.session)
    }
    val id = Using.resource(
      Server.open(
        ServerConfig(endpoint = ServerEndpoint.NamedSocket("unapply-id"))
      )
    )(_.identity)
    id match {
      case ServerIdentity(realm, server, pid) =>
        assertEquals(realm, id.realm)
        assertEquals(server, id.server)
        assertEquals(pid, id.processId)
    }
    val wait = TextWait.fromJava(
      new JavaTextWait(JavaTextOutcome.APPEARED, JList.of("ready"))
    )
    wait match {
      case TextWait(outcome, output) =>
        assertEquals(outcome, TextOutcome.Appeared)
        assertEquals(output, Vector("ready"))
    }
    val reply = ControlReply.fromJava(
      new JavaControlReply(
        io.github.libtmux.batch.OperationOutcome.COMPLETE,
        JList.of("done")
      )
    )
    reply match {
      case ControlReply(outcome, lines) =>
        assertEquals(outcome, OperationOutcome.Complete)
        assertEquals(lines, Vector("done"))
    }
    val out = PaneOutput.fromJava(
      new JavaPaneOutput(
        new JavaPaneId("%0"),
        "hi",
        ByteBuffer.wrap("hi".getBytes(StandardCharsets.UTF_8))
      )
    )
    out match {
      case PaneOutput(pane, data, _) =>
        assertEquals(pane, PaneId("%0"))
        assertEquals(data, "hi")
    }
    out match {
      case PaneOutput(pane, data, bytes) =>
        assertEquals(pane, PaneId("%0"))
        assertEquals(data, "hi")
        assertEquals(bytes.length, 2)
    }
    val ext = PaneOutput.unapply(out)
    assertEquals(ext._1, PaneId("%0"))
    assertEquals(ext._2, "hi")
    assertEquals(ext._3.toSeq, "hi".getBytes(StandardCharsets.UTF_8).toSeq)
    val ev = ControlEvent.fromJava(
      new JavaControlEvent("sessions-changed", JList.of(), Optional.empty())
    )
    ev match {
      case ControlEvent(kind, fields, value, notif, sub, paneId, winId) =>
        assertEquals(kind, "sessions-changed")
        assertEquals(fields, Vector.empty)
        assertEquals(value, None)
        assertEquals(notif, Notification.SessionsChanged)
        assertEquals(sub, None)
        assertEquals(paneId, None)
        assertEquals(winId, None)
    }
    val term = Termination.fromJava(
      new JavaEventSubscription.Termination(
        JavaEventSubscription.EndReason.CLOSED,
        Optional.empty()
      )
    )
    term match {
      case Termination(reason, cause) =>
        assertEquals(reason, EndReason.Closed)
        assertEquals(cause, None)
    }
  }

  test(
    "ServerConfig exposes binaryPath/endpointCommand and OptionKey interop"
  ) {
    val cfg = ServerConfig(
      binary = "/usr/bin/tmux",
      endpoint = ServerEndpoint.NamedSocket("w24-cfg"),
      force256Colors = true
    )
    assertEquals(cfg.binaryPath, "/usr/bin/tmux")
    assertEquals(
      cfg.endpointCommand,
      Vector("/usr/bin/tmux", "-u", "-2", "-L", "w24-cfg")
    )
    assertEquals(OptionKey.EscapeTime.asJava.name(), "escape-time")
    val mouse = OptionKey.fromJava(io.github.libtmux.OptionKey.MOUSE)
    assertEquals(mouse.name, "mouse")
    assertEquals(mouse.asJava, io.github.libtmux.OptionKey.MOUSE)
    assertEquals(mouse, OptionKey.fromJava(io.github.libtmux.OptionKey.MOUSE))
  }

  test("PaneOutputDecoder decodes split UTF-8, tracks resets, and finishes") {
    intercept[IllegalArgumentException](PaneOutputDecoder(0))
    val decoder = PaneOutputDecoder(4)
    val same = PaneOutputDecoder.fromJava(decoder.asJava)
    assert(decoder == same)

    // UTF-8 encoding of "é" is 0xC3 0xA9; split across two PaneOutput chunks.
    val pane = PaneId("%1")
    val c1 = PaneOutput.fromJava(
      new io.github.libtmux.control.PaneOutput(
        pane.asJava,
        "",
        java.nio.ByteBuffer.wrap(Array(0xc3.toByte))
      )
    )
    val c2 = PaneOutput.fromJava(
      new io.github.libtmux.control.PaneOutput(
        pane.asJava,
        "",
        java.nio.ByteBuffer.wrap(Array(0xa9.toByte))
      )
    )
    assertEquals(decoder.decode(c1), "")
    assertEquals(decoder.decode(c2), "é")

    decoder.reset()
    assertEquals(decoder.resetCount, 1L)

    assertEquals(decoder.decode(c1), "")
    val trailing = decoder.finish()
    assertEquals(trailing, Map(pane -> "\\xc3"))
    assertEquals(decoder.finish(), Map.empty[PaneId, String])
  }

  test("Spec mirrors expose public copy and varargs withCommand") {
    val s = SessionSpec(name = Some("alpha"))
      .copy(firstWindowName = Some("main"))
      .withCommand("sh", "-c", "true")
    assertEquals(s.name, Some("alpha"))
    assertEquals(s.firstWindowName, Some("main"))
    assertEquals(s.command, Vector("sh", "-c", "true"))

    val w = WindowSpec(name = Some("w1"))
      .copy(detached = true)
      .withCommand("cat")
    assertEquals(w.name, Some("w1"))
    assertEquals(w.detached, true)
    assertEquals(w.command, Vector("cat"))

    val sp = SplitSpec().copy(
      zoomed = true,
      exitBehavior = ExitBehavior.Keep()
    )
    assertEquals(sp.zoomed, true)
    assertEquals(sp.asJava.keepOnExit(), true)
    assertEquals(sp.exitBehavior, ExitBehavior.Keep(None))
    assertEquals(
      sp.withEnvironment(Map("A" -> "1")).withoutEnvironment.environment,
      Map.empty
    )

    import scala.concurrent.duration.*
    val launch = ServerLaunch().copy(
      binary = "/usr/bin/tmux",
      timeout = 5.seconds
    )
    assertEquals(launch.binary, "/usr/bin/tmux")
    assertEquals(launch.timeout, 5.seconds)
    assertEquals(launch.copy(), launch)

    val clearedExit = SplitSpec(exitBehavior = ExitBehavior.Keep(Some("bye")))
      .copy(exitBehavior = ExitBehavior.Close)
    assertEquals(clearedExit.asJava.keepOnExit(), false)
    assertEquals(clearedExit.asJava.exitMessage().toScala, None)
    assertEquals(clearedExit.exitBehavior, ExitBehavior.Close)

    val enabledExit =
      SplitSpec().copy(exitBehavior = ExitBehavior.Keep(Some("bye")))
    assertEquals(enabledExit.asJava.keepOnExit(), true)
    assertEquals(enabledExit.asJava.exitMessage().toScala, Some("bye"))
    assertEquals(
      enabledExit.withExitBehavior(ExitBehavior.Close).exitBehavior,
      ExitBehavior.Close
    )
    assertEquals(
      enabledExit.withExitBehavior(ExitBehavior.Keep()).exitBehavior,
      ExitBehavior.Keep(None)
    )

    val cfgBase = ServerConfig().withObserver(_ => ())
    val cfgCopy = cfgBase.copy(
      binary = "/usr/bin/tmux",
      force256Colors = true,
      defaultTimeout = 5.seconds,
      maxConcurrentCommands = 2
    )
    assertEquals(cfgCopy.binary, "/usr/bin/tmux")
    assertEquals(cfgCopy.force256Colors, true)
    assertEquals(cfgCopy.defaultTimeout, 5.seconds)
    assertEquals(cfgCopy.maxConcurrentCommands, 2)
    assert(
      cfgCopy.asJava.observer() eq cfgBase.asJava.observer(),
      "expected ServerConfig.copy to preserve the command observer"
    )
    assertEquals(cfgBase.copy(), cfgBase)
    assert(
      cfgBase.observer.equals(cfgBase.observer),
      "expected ServerConfig.observer to satisfy self-equality"
    )
    assertEquals(
      cfgBase.observer.map(_.hashCode()),
      cfgBase.observer.map(_.hashCode())
    )
    assertEquals(cfgBase.copy(observer = None).observer, None)
    val calls = new java.util.concurrent.atomic.AtomicInteger(0)
    val replaced =
      cfgBase.copy(observer = Some(_ => { val _ = calls.incrementAndGet() }))
    assert(replaced.observer.isDefined)
    val fakeReport = OperationReport.fromJava(
      new io.github.libtmux.transport.OperationReport(
        1L,
        java.util.List.of("list-sessions"),
        io.github.libtmux.transport.DispatchOutcome.COMPLETE,
        java.util.OptionalInt.of(0),
        0,
        0,
        "",
        java.time.Duration.ZERO,
        java.time.Duration.ofMillis(1)
      )
    )
    replaced.observer.foreach(_(fakeReport))
    assertEquals(calls.get(), 1)

    val sCleared = s
      .withEnvironment(Map("K" -> "V"))
      .withClientFlags(Seq("read-only"))
      .withoutCommand
      .withoutEnvironment
      .withoutClientFlags
    assertEquals(sCleared.command, Vector.empty)
    assertEquals(sCleared.environment, Map.empty)
    assertEquals(sCleared.clientFlags, Vector.empty)

    val wCleared = w
      .withEnvironment(Map("K" -> "V"))
      .withoutCommand
      .withoutEnvironment
    assertEquals(wCleared.command, Vector.empty)
    assertEquals(wCleared.environment, Map.empty)
  }

  test("OptionKey.fromJava matches Scala preset equality and hashCode") {
    val jMouse = io.github.libtmux.OptionKey.MOUSE
    val jEscape = io.github.libtmux.OptionKey.ESCAPE_TIME
    val fromMouse = OptionKey.fromJava(jMouse)
    val fromEscape = OptionKey.fromJava(jEscape)

    assert(fromMouse == OptionKey.Mouse)
    assertEquals(fromMouse.hashCode(), OptionKey.Mouse.hashCode())
    assert(OptionKey.Mouse.asJava eq jMouse)

    assert(fromEscape == OptionKey.EscapeTime)
    assertEquals(fromEscape.hashCode(), OptionKey.EscapeTime.hashCode())
    assert(OptionKey.EscapeTime.asJava eq jEscape)

    assert(!OptionKey.string("mouse").equals(OptionKey.Mouse))
    assert(
      OptionKey.fromJava(
        io.github.libtmux.OptionKey.flag("mouse")
      ) != OptionKey.Mouse
    )
  }

  test("ServerConfig with explicit endpoint ignores malformed LIBTMUX_SOCKET") {
    import scala.concurrent.duration.*
    val cfg = ServerConfig(endpoint = ServerEndpoint.namedSocket("ok"))
    assertEquals(cfg.binary, "tmux")
    assertEquals(cfg.endpoint, ServerEndpoint.NamedSocket("ok"))
    assertEquals(cfg.defaultTimeout, 30.seconds)
    assertEquals(cfg.maxConcurrentCommands, 4)
  }

  test("PaneStart.Command rejects empty argv eagerly") {
    intercept[IllegalArgumentException] {
      val _ = PaneStart.Command(Vector.empty)
    }
    intercept[IllegalArgumentException] {
      val _ = PaneStart.command()
    }
  }

  test("ServerConfig observer preserves equality and original function") {
    val fn: OperationReport => Unit = _ => ()
    val a = ServerConfig(observer = Some(fn))
    val b = ServerConfig(observer = Some(fn))
    val c = ServerConfig().withObserver(fn)
    assert(a == b)
    assert(a == c)
    assertEquals(a.hashCode(), b.hashCode())
    assertEquals(a.hashCode(), c.hashCode())
    assert(a.observer.exists(_ eq fn))
  }
}
