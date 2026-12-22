package io.github.libtmux.outside

import cats.{Hash, Show}
import cats.effect.IO
import cats.effect.unsafe.implicits.global
import io.github.libtmux as lib
import io.github.libtmux.exception.{
  MalformedResponseException,
  ServerClosedException
}
import io.github.libtmux.{ServerConfig, ServerEndpoint}
import io.github.libtmux.scaladsl.catseffect.{
  Client,
  ControlClient,
  LiveView,
  Pane,
  Server,
  Session,
  Window
}
import java.nio.file.Path
import munit.FunSuite

/** From a package with no access to `io.github.libtmux.scaladsl`, every Cats
  * handle reaches its Java one through `.asJava`, resolves companion operations
  * without wildcard imports, and provides `Hash`, `Show`, and `CanEqual`
  * without importing `Instances`.
  */
final class CatsEscapeSuite extends FunSuite {

  // Compiled, never called: each line fails to compile if its `.asJava` is not
  // public, and names the Java type it must answer.
  def escapes(
      session: Session[IO],
      window: Window[IO],
      pane: Pane[IO],
      client: Client[IO]
  ): (lib.Session, lib.Window, lib.Pane, lib.Client) =
    (session.asJava, window.asJava, pane.asJava, client.asJava)

  def companionInstances(
      server: Server[IO],
      session: Session[IO],
      window: Window[IO],
      pane: Pane[IO],
      client: Client[IO]
  ): Unit = {
    val _ = summon[Hash[Server[IO]]]
    val _ = summon[Show[Server[IO]]]
    val _ = summon[Hash[Session[IO]]]
    val _ = summon[Show[Session[IO]]]
    val _ = summon[Hash[Window[IO]]]
    val _ = summon[Show[Window[IO]]]
    val _ = summon[Hash[Pane[IO]]]
    val _ = summon[Show[Pane[IO]]]
    val _ = summon[Hash[Client[IO]]]
    val _ = summon[Show[Client[IO]]]
    val _ = server == server
    val _ = session == session
    val _ = window == window
    val _ = pane == pane
    val _ = client == client
    val _ = server.panes
    val _ = server.hooks.all
    val _: IO[Unit] = pane.sendKeys("echo hi", "Enter")
    val _: IO[Unit] = pane.sendKeys(Seq("echo hi", "Enter"))
    val _: IO[Unit] = pane.sendLiteral("C-c", "x")
    val _: IO[Unit] = pane.sendLiteral(Seq("a", "b"))
    val _: IO[Unit] = pane.respawn
    val _: IO[Unit] = pane.respawn("sh", "-c", "true")
    val _: IO[Unit] = pane.respawn(Seq("sh", "-c", "true"))
    val _ = summon[Hash[io.github.libtmux.scaladsl.catseffect.Hooks[IO]]]
    val _ = summon[Show[io.github.libtmux.scaladsl.catseffect.Hooks[IO]]]
    val _ = summon[Hash[io.github.libtmux.scaladsl.catseffect.Options[IO]]]
    val _ = summon[Show[io.github.libtmux.scaladsl.catseffect.Options[IO]]]
    val _ = summon[Hash[io.github.libtmux.scaladsl.catseffect.Shell[IO]]]
    val _ = summon[Show[io.github.libtmux.scaladsl.catseffect.Commands[IO]]]
    val _ = summon[Hash[io.github.libtmux.scaladsl.catseffect.Buffers[IO]]]
    val _ = summon[Show[io.github.libtmux.scaladsl.catseffect.Environment[IO]]]
    val _ = summon[Hash[io.github.libtmux.scaladsl.catseffect.MessageLog[IO]]]
    val _ = summon[Show[io.github.libtmux.scaladsl.catseffect.Prompt[IO]]]
    val _ = summon[Hash[io.github.libtmux.scaladsl.catseffect.Keys[IO]]]
    import io.github.libtmux.scaladsl as direct
    import io.github.libtmux.scaladsl.catseffect.Instances.given
    val _ = summon[cats.Hash[direct.PaneId]]
    val _ = summon[cats.Hash[direct.SessionId]]
    val _ = summon[cats.Hash[direct.WindowId]]
    val _ = summon[cats.Order[direct.TmuxVersion]]
    val _ = summon[cats.Hash[direct.TmuxVersion]]
    val _ = summon[cats.Order[direct.WindowIndex]]
    val _ = summon[cats.Hash[direct.WindowIndex]]
    val _ = summon[cats.Hash[direct.PaneRun.Outcome]]
    val _ = summon[cats.Show[direct.PaneRun.Outcome]]
    val _ = summon[cats.Hash[direct.ServerSnapshot]]
    val _ = summon[cats.Show[direct.SessionSpec]]
    val _ = summon[cats.Hash[direct.ServerConfig]]
    val _ = summon[cats.Hash[direct.Delivery[direct.PaneId]]]
    val _ = summon[cats.Show[direct.Delivery[direct.PaneId]]]
    val _ = summon[cats.Hash[direct.CardinalityError]]
    val _ = summon[cats.Show[direct.CardinalityError]]
    val _ = summon[cats.Hash[direct.OptionKey[Boolean]]]
    val _ = summon[cats.Show[direct.OptionKey[Boolean]]]
    val _ = summon[cats.Hash[direct.live.LiveView.View]]
    val _ = summon[cats.Show[direct.live.LiveView.View]]
    val _ = summon[cats.Hash[direct.ControlClient]]
    val _ = summon[cats.Show[direct.ControlClient]]
    val _ = summon[cats.Hash[direct.Channel]]
    val _ = summon[cats.Show[direct.Channel]]
    val _ = summon[cats.Hash[direct.live.LiveView]]
    val _ = summon[cats.Show[direct.live.LiveView]]
    val _ =
      summon[cats.Hash[io.github.libtmux.scaladsl.catseffect.LiveView[IO]]]
    val _ =
      summon[cats.Show[io.github.libtmux.scaladsl.catseffect.LiveView[IO]]]
  }

  test("Instances.deliveryInstances compares Event and Gap accurately") {
    import io.github.libtmux.scaladsl.Delivery
    import io.github.libtmux.scaladsl.catseffect.Instances.given
    val dHash = summon[cats.Hash[Delivery[String]]]
    val dShow = summon[cats.Show[Delivery[String]]]
    val e1: Delivery[String] = Delivery.Event("a")
    val e2: Delivery[String] = Delivery.Event("a")
    val e3: Delivery[String] = Delivery.Event("b")
    val g1: Delivery[String] = Delivery.Gap(2L)
    val g2: Delivery[String] = Delivery.Gap(2L)
    val g3: Delivery[String] = Delivery.Gap(5L)
    assert(dHash.eqv(e1, e2))
    assert(!dHash.eqv(e1, e3))
    assert(dHash.eqv(g1, g2))
    assert(!dHash.eqv(g1, g3))
    assert(!dHash.eqv(e1, g1))
    assertEquals(dHash.hash(e1), dHash.hash(e2))
    assertEquals(dHash.hash(g1), dHash.hash(g2))
    assertEquals(dShow.show(e1), "Event(a)")
    assertEquals(dShow.show(g1), "Gap(2)")

    val _ = summon[cats.Hash[io.github.libtmux.scaladsl.live.LiveView.Capture]]
    val _ = summon[cats.Show[io.github.libtmux.scaladsl.live.LiveView.Capture]]
  }

  // Compiled, never called: wildcard import of scaladsl must NOT shadow root `cats`.
  def noCatsShadowing(): Unit = {
    import io.github.libtmux.scaladsl.*
    import cats.effect.IO as PlainIO
    val _: PlainIO[PaneId] = PlainIO.pure(PaneId("%0"))
    ()
  }

  def observationEscape(
      obs: io.github.libtmux.scaladsl.catseffect.Observation[IO, String]
  ): io.github.libtmux.control.EventSubscription[?] = obs.asJava

  def liveViewAccessors(
      liveView: io.github.libtmux.scaladsl.catseffect.LiveView[IO]
  ): (io.github.libtmux.snapshot.ServerMirror, IO[Boolean]) = {
    val _: Option[io.github.libtmux.scaladsl.catseffect.LiveView.View] = None
    (liveView.asJava, liveView.isEnded)
  }

  test("a borrowed Cats server wraps the Java client and leaves it open") {
    // `true` stands in for tmux: nothing here reaches a server.
    val config = ServerConfig
      .builder()
      .binary("true")
      .endpoint(
        ServerEndpoint.socketPath(
          Path.of("/tmp/libtmux-java-test/cats-escape")
        )
      )
      .build()
    val client = lib.Server.open(config)
    try {
      Server
        .borrow[IO](client)
        .use(server => IO(assert(server.asJava eq client)))
        .unsafeRunSync()
      // Reaching Versions.probe proves the client stayed open (a closed client
      // fails before dispatch with ServerClosedException).
      intercept[MalformedResponseException](client.cmd("list-sessions"))
    } finally client.close()
  }

  test("an adopted Cats server closes the Java client on release") {
    val config = ServerConfig
      .builder()
      .binary("true")
      .endpoint(
        ServerEndpoint.socketPath(
          Path.of("/tmp/libtmux-java-test/cats-adopt")
        )
      )
      .build()
    val client = lib.Server.open(config)
    Server
      .adopt[IO](client)
      .use(server => IO(assert(server.asJava eq client)))
      .unsafeRunSync()
    intercept[ServerClosedException](client.cmd("list-sessions"))
  }

  test(
    "re-exported opaque mirrors preserve extensions and Option getters in catseffect"
  ) {
    import io.github.libtmux.scaladsl.catseffect.{
      BatchResult,
      BufferInfo,
      CaptureSpec,
      ClientState,
      CommandResult,
      ControlEvent,
      ControlReply,
      Dimensions,
      Instances,
      OperationReport,
      OperationResult,
      PaneEdges,
      PaneId,
      PaneOutput,
      PaneOutputDecoder,
      PanePosition,
      PaneRun,
      PaneState,
      ServerConfig,
      ServerIdentity,
      ServerLaunch,
      ServerSnapshot,
      SessionId,
      SessionSpec,
      SessionState,
      SplitSpec,
      Termination,
      TextWait,
      TmuxVersion,
      WindowContext,
      WindowId,
      WindowIndex,
      WindowSpec,
      WindowState
    }
    val s: SessionSpec =
      SessionSpec(name = Some("a"))
        .copy(firstWindowName = Some("m"))
        .withCommand("cat")
    assertEquals(s.name, Some("a"))
    assertEquals(s.firstWindowName, Some("m"))
    assertEquals(s.command, Vector("cat"))
    assertEquals(WindowSpec().withName("w").name, Some("w"))
    assertEquals(SplitSpec().copy(zoomed = true).zoomed, true)
    assertEquals(ServerConfig().withBinary("x").binary, "x")
    assertEquals(ServerLaunch().copy(binary = "tmux").binary, "tmux")
    assertEquals(PaneId("%1").value, "%1")
    assertEquals(SessionId("$1").value, "$1")
    assertEquals(WindowId("@1").value, "@1")
    assertEquals(WindowIndex(2).value, 2)
    assertEquals(
      WindowContext(
        SessionId("$1"),
        WindowIndex(2),
        WindowId("@1")
      ).index.value,
      2
    )
    assertEquals(Dimensions(80, 24).width, 80)
    assertEquals(Dimensions(80, 24).height, 24)
    assertEquals(PanePosition(1, 2).top, 2)
    assertEquals(PaneEdges(false, false, true, true).right, true)
    assertEquals(BufferInfo("buf", 3).size, 3)
    assertEquals(TmuxVersion(3, 8, "").major, 3)
    assertEquals(PaneOutputDecoder(4).resetCount, 0L)

    import Instances.given
    val _ = summon[cats.Hash[PaneOutputDecoder]]
    val _ = summon[cats.Show[PaneOutputDecoder]]

    def checkRemaining(
        batchResult: BatchResult,
        captureSpec: CaptureSpec,
        clientState: ClientState,
        commandResult: CommandResult,
        controlEvent: ControlEvent,
        controlReply: ControlReply,
        opReport: OperationReport,
        opResult: OperationResult,
        paneOutput: PaneOutput,
        paneRun: PaneRun,
        paneState: PaneState,
        identity: ServerIdentity,
        snapshot: ServerSnapshot,
        sessionState: SessionState,
        termination: Termination,
        textWait: TextWait,
        windowState: WindowState
    ): Unit = {
      val _ = (
        batchResult.operations,
        captureSpec.asJava,
        clientState.name,
        commandResult.stdout,
        controlEvent.notification,
        controlReply.succeeded,
        opReport.id,
        opResult.argv,
        paneOutput.data,
        paneRun.exitStatus,
        paneState.title,
        identity.asJava,
        snapshot.windows,
        sessionState.name,
        termination.reason,
        textWait.outcome,
        windowState.name
      )
      ()
    }
    val _ = checkRemaining
  }

  test(
    "Instances provides ExitBehavior Hash/Show and Delivery Monad/Traverse plus LiveView.Capture"
  ) {
    import cats.{Hash, Monad, Show, Traverse}
    import io.github.libtmux.scaladsl.catseffect.{
      Delivery,
      ExitBehavior,
      LiveView
    }
    import io.github.libtmux.scaladsl.catseffect.Instances.given

    val _: Option[LiveView.Capture[IO]] = None
    val keep: ExitBehavior = ExitBehavior.Keep(Some("bye"))
    assert(Hash[ExitBehavior].eqv(keep, ExitBehavior.Keep(Some("bye"))))
    assertEquals(Show[ExitBehavior].show(ExitBehavior.Close), "Close")

    val ev: Delivery[Int] = Delivery.Event(1)
    val gap: Delivery[Int] = Delivery.Gap(2L)
    assertEquals(Monad[Delivery].pure(42), Delivery.Event(42))
    assertEquals(
      Monad[Delivery].flatMap(ev)(n => Delivery.Event(n * 3)),
      Delivery.Event(3)
    )
    assertEquals(
      Monad[Delivery].flatMap(gap)(n => Delivery.Event(n * 3)),
      Delivery.Gap(2L)
    )
    assertEquals(
      Monad[Delivery].tailRecM(0) { n =>
        if (n >= 5) Delivery.Event(Right(n))
        else Delivery.Event(Left(n + 1))
      },
      Delivery.Event(5)
    )
    assertEquals(
      Monad[Delivery].tailRecM(0) { n =>
        if (n == 2) Delivery.Gap(9L)
        else Delivery.Event(Left(n + 1))
      },
      Delivery.Gap(9L)
    )
    assertEquals(Traverse[Delivery].map(ev)(_ + 1), Delivery.Event(2))
    assertEquals(
      Traverse[Delivery].traverse(ev)(n => Option(n + 1)),
      Some(Delivery.Event(2))
    )
    assertEquals(
      Traverse[Delivery].traverse(gap)(n => Option(n + 1)),
      Some(Delivery.Gap(2L))
    )
    assertEquals(
      Traverse[Delivery].foldLeft(ev, 10)(_ + _),
      11
    )
    assertEquals(
      Traverse[Delivery].foldLeft(gap, 10)(_ + _),
      10
    )
  }

  test("LiveView[F] and Server[F].control need no extra effect givens") {
    def inspectLiveView[F[_]](
        lv: LiveView[F]
    ): (F[Boolean], F[Option[Throwable]], F[LiveView.Capture[F]]) =
      (lv.isEnded, lv.cause, lv.currentCapture)
    def attachControl[F[_]](
        server: Server[F],
        session: Session[F]
    ): cats.effect.Resource[F, ControlClient[F]] =
      server.control(session)
    val _ = inspectLiveView[cats.effect.IO]
    val _ = attachControl[cats.effect.IO]
  }
}
