package io.github.libtmux.outside

import io.github.libtmux.exception.{
  MalformedResponseException,
  ServerClosedException
}
import io.github.libtmux.scaladsl.oxdirect.{
  BatchResult,
  BufferInfo,
  Buffers,
  CaptureSpec,
  CapturedServer,
  Channel,
  Client,
  ClientAttachment,
  ClientState,
  CommandResult,
  Commands,
  ControlClient,
  ControlEvent,
  ControlReply,
  Dimensions,
  Environment,
  Hooks,
  Keys,
  LiveView,
  MessageLog,
  OperationReport,
  OperationResult,
  Options,
  Pane,
  PaneEdges,
  PaneId,
  PaneOutput,
  PaneOutputDecoder,
  PanePosition,
  PaneRun,
  PaneState,
  Prompt,
  Server,
  ServerConfig,
  ServerEndpoint,
  ServerIdentity,
  ServerLaunch,
  ServerSnapshot,
  Session,
  SessionId,
  SessionSpec,
  SessionState,
  Shell,
  SplitSpec,
  Termination,
  TextWait,
  TmuxVersion,
  Window,
  WindowContext,
  WindowId,
  WindowIndex,
  WindowSpec,
  WindowState,
  adoptInScope,
  openInScope
}
import java.nio.file.Path
import munit.FunSuite
import ox.supervised

/** Exercises `io.github.libtmux.scaladsl.oxdirect` strictly from outside
  * `io.github.libtmux.scaladsl`, verifying companion extension resolution on
  * aliased opaque types and `supervised` scope teardown.
  */
final class OxEscapeSuite extends FunSuite {

  test(
    "aliased opaque mirrors in oxdirect resolve Scala extensions under strictEquality"
  ) {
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
    assert(PaneId("%1") == PaneId("%1"))
    assert(Dimensions(80, 24) == Dimensions(80, 24))
  }

  // Compiled, never called: checks extension resolution across the remaining
  // oxdirect aliased opaque types and handles.
  def checkAllAliases(
      server: Server,
      session: Session,
      window: Window,
      pane: Pane,
      client: Client,
      control: ControlClient,
      live: LiveView,
      channel: Channel,
      hooks: Hooks,
      options: Options,
      shell: Shell,
      commands: Commands,
      buffers: Buffers,
      env: Environment,
      log: MessageLog,
      prompt: Prompt,
      keys: Keys,
      captureSpec: CaptureSpec,
      batchResult: BatchResult,
      commandResult: CommandResult,
      opResult: OperationResult,
      opReport: OperationReport,
      paneRun: PaneRun,
      textWait: TextWait,
      reply: ControlReply,
      output: PaneOutput,
      event: ControlEvent,
      termination: Termination,
      identity: ServerIdentity,
      snapshot: ServerSnapshot,
      paneState: PaneState,
      windowState: WindowState,
      sessionState: SessionState,
      clientState: ClientState,
      captured: CapturedServer,
      attachment: ClientAttachment
  ): Unit = {
    val _ = (
      server.asJava,
      server.channel("x").name,
      session.id,
      window.name,
      pane.title,
      pane.refresh().title,
      client.name,
      control.isAlive,
      live.isEnded,
      channel.name,
      hooks.asJava,
      options.asJava,
      shell.asJava,
      commands.asJava,
      buffers.asJava,
      env.asJava,
      log.asJava,
      prompt.asJava,
      keys.asJava
    )
    val _ = (
      captureSpec.asJava,
      batchResult.operations,
      commandResult.stdout,
      opResult.argv,
      opReport.id,
      paneRun.exitStatus,
      textWait.outcome,
      reply.succeeded,
      output.data,
      event.notification,
      termination.reason,
      identity.asJava,
      snapshot.windows,
      paneState.title,
      windowState.name,
      sessionState.name,
      clientState.name,
      captured.sessions,
      attachment.activeWindow
    )
    ()
  }

  test("adoptInScope closes the adopted Java server when the scope ends") {
    val config = ServerConfig(
      binary = "true",
      endpoint =
        ServerEndpoint.SocketPath(Path.of("/tmp/libtmux-java-test/ox-adopt"))
    )
    val java = io.github.libtmux.Server.open(config.asJava)
    supervised {
      val server = adoptInScope(java)
      assert(server.asJava eq java)
    }
    intercept[ServerClosedException](java.cmd("list-sessions"))
  }

  test("openInScope closes its opened client when the scope ends") {
    val config = ServerConfig(
      binary = "true",
      endpoint =
        ServerEndpoint.SocketPath(Path.of("/tmp/libtmux-java-test/ox-open"))
    )
    val escaped = supervised {
      val server = openInScope(config)
      // Reaching Versions.probe proves the client is open inside the scope.
      intercept[MalformedResponseException](server.asJava.cmd("list-sessions"))
      server
    }
    intercept[ServerClosedException](escaped.asJava.cmd("list-sessions"))
  }
}
