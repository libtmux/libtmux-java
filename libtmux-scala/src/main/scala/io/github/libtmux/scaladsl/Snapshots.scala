package io.github.libtmux.scaladsl

import io.github.libtmux.{
  CapturedServer as JavaCapturedServer,
  ClientAttachment as JavaClientAttachment,
  ServerIdentity as JavaServerIdentity
}
import io.github.libtmux.snapshot.{
  ClientState as JavaClientState,
  PaneState as JavaPaneState,
  ServerSnapshot as JavaServerSnapshot,
  SessionState as JavaSessionState,
  WindowContext as JavaWindowContext,
  WindowState as JavaWindowState
}
import java.time.Instant
import scala.jdk.CollectionConverters.*
import scala.jdk.OptionConverters.*

// Zero-cost opaque mirrors over Java snapshot and identity records.

/** Session, index, and underlying window id for one window link. */
opaque type WindowContext = JavaWindowContext
object WindowContext {

  /** Constructs a window context for `session`, `index`, and `window`. */
  def apply(
      session: SessionId,
      index: WindowIndex,
      window: WindowId
  ): WindowContext =
    new JavaWindowContext(session.asJava, index.asJava, window.asJava)

  /** Zero-cost wrapper over a Java `WindowContext`. */
  def apply(java: JavaWindowContext): WindowContext = java

  /** Zero-cost wrapper over a Java `WindowContext`. */
  def fromJava(java: JavaWindowContext): WindowContext = java

  /** Extracts `(session, index, window)` for pattern matching. */
  def unapply(
      context: WindowContext
  ): Some[(session: SessionId, index: WindowIndex, window: WindowId)] =
    Some(
      (
        session = SessionId.wrap(context.session()),
        index = WindowIndex.wrap(context.index()),
        window = WindowId.wrap(context.window())
      )
    )
  private[scaladsl] def wrap(java: JavaWindowContext): WindowContext = java
  given CanEqual[WindowContext, WindowContext] = CanEqual.derived
  given CanEqual[WindowContext, JavaWindowContext] = CanEqual.derived
  given CanEqual[JavaWindowContext, WindowContext] = CanEqual.derived
  extension (self: WindowContext) {

    /** The underlying Java window context. */
    def asJava: JavaWindowContext = self

    /** The session containing this window link. */
    def session: SessionId = SessionId.wrap(self.session())

    /** The position of this window link within its session. */
    def index: WindowIndex = WindowIndex.wrap(self.index())

    /** The underlying tmux window identifier. */
    def window: WindowId = WindowId.wrap(self.window())
  }
}

/** Identity of a tmux server handle. */
opaque type ServerIdentity = JavaServerIdentity
object ServerIdentity {

  /** Zero-cost wrapper over a Java `ServerIdentity`. */
  def fromJava(java: JavaServerIdentity): ServerIdentity = java

  /** Extracts `(realm, server, processId)` for pattern matching. */
  def unapply(
      identity: ServerIdentity
  ): Some[(realm: String, server: String, processId: Option[Long])] =
    Some(
      (
        realm = identity.realm(),
        server = identity.server(),
        processId = identity.processId().toScala
      )
    )
  private[scaladsl] def wrap(java: JavaServerIdentity): ServerIdentity = java
  given CanEqual[ServerIdentity, ServerIdentity] = CanEqual.derived
  given CanEqual[ServerIdentity, JavaServerIdentity] = CanEqual.derived
  given CanEqual[JavaServerIdentity, ServerIdentity] = CanEqual.derived
  extension (self: ServerIdentity) {

    /** The underlying Java `ServerIdentity`. */
    def asJava: JavaServerIdentity = self

    /** The realm identifying the server endpoint namespace. */
    def realm: String = self.realm()

    /** The tmux server identifier within its realm. */
    def server: String = self.server()

    /** The daemon process id, if known. */
    def processId: Option[Long] = self.processId().toScala
  }
}

/** Captured state of a pane, with Scala `Option` accessors. */
opaque type PaneState = JavaPaneState
object PaneState {

  /** Zero-cost wrapper over a Java `PaneState`. */
  def fromJava(java: JavaPaneState): PaneState = java

  /** Extracts this pane state's captured fields as a named tuple, supporting
    * both positional matching and partial named matching such as
    * `case PaneState(id = id, title = title) => ...`.
    */
  def unapply(
      state: PaneState
  ): Some[
    (
        context: WindowContext,
        id: PaneId,
        index: Int,
        active: Boolean,
        currentCommand: String,
        size: Dimensions,
        position: PanePosition,
        title: String,
        currentPath: String,
        pid: Option[Long],
        edges: PaneEdges,
        floating: Option[Boolean]
    )
  ] =
    Some(
      (
        context = WindowContext.wrap(state.context()),
        id = PaneId.wrap(state.id()),
        index = state.index(),
        active = state.active(),
        currentCommand = state.currentCommand(),
        size = Dimensions.wrap(state.size()),
        position = PanePosition.wrap(state.position()),
        title = state.title(),
        currentPath = state.currentPath(),
        pid = state.pid().toScala,
        edges = PaneEdges.wrap(state.edges()),
        floating = state.floating().toScala.map(_.booleanValue)
      )
    )
  private[scaladsl] def wrap(java: JavaPaneState): PaneState = java
  given CanEqual[PaneState, PaneState] = CanEqual.derived
  given CanEqual[PaneState, JavaPaneState] = CanEqual.derived
  given CanEqual[JavaPaneState, PaneState] = CanEqual.derived
  extension (self: PaneState) {

    /** The underlying Java `PaneState`. */
    def asJava: JavaPaneState = self

    /** Session, index, and window containing this pane occurrence. */
    def context: WindowContext = self.context()

    /** The stable tmux pane identifier. */
    def id: PaneId = PaneId.wrap(self.id())

    /** Zero-based position of this pane inside its window. */
    def index: Int = self.index()

    /** Whether this pane was active in its window at capture time. */
    def active: Boolean = self.active()

    /** Command name reported by tmux for the pane's foreground job. */
    def currentCommand: String = self.currentCommand()

    /** Pane dimensions in terminal cells. */
    def size: Dimensions = Dimensions.wrap(self.size())

    /** Top-left column and row of this pane within its window. */
    def position: PanePosition = PanePosition.wrap(self.position())

    /** The pane title reported by tmux. */
    def title: String = self.title()

    /** Raw working directory text reported by tmux. Kept as `String` (like Java
      * `PaneState`) so an unrepresentable path never fails an entire capture;
      * `Pane.currentPath` converts to `Path` on request.
      */
    def currentPath: String = self.currentPath()

    /** Process id of the pane's shell or root command, if reported. */
    def pid: Option[Long] = self.pid().toScala

    /** Which edges of its window this pane touches. */
    def edges: PaneEdges = PaneEdges.wrap(self.edges())

    /** Whether this pane is floating, when reported by tmux. */
    def floating: Option[Boolean] = self.floating().toScala.map(_.booleanValue)
  }
}

/** Captured state of a window link. */
opaque type WindowState = JavaWindowState
object WindowState {

  /** Zero-cost wrapper over a Java `WindowState`. */
  def fromJava(java: JavaWindowState): WindowState = java

  /** Extracts `(context, name, active, panes, linked, size, layout)` for
    * pattern matching.
    */
  def unapply(
      state: WindowState
  ): Some[
    (
        context: WindowContext,
        name: String,
        active: Boolean,
        panes: Int,
        linked: Boolean,
        size: Dimensions,
        layout: String
    )
  ] =
    Some(
      (
        context = WindowContext.wrap(state.context()),
        name = state.name(),
        active = state.active(),
        panes = state.panes(),
        linked = state.linked(),
        size = Dimensions.wrap(state.size()),
        layout = state.layout()
      )
    )
  private[scaladsl] def wrap(java: JavaWindowState): WindowState = java
  given CanEqual[WindowState, WindowState] = CanEqual.derived
  given CanEqual[WindowState, JavaWindowState] = CanEqual.derived
  given CanEqual[JavaWindowState, WindowState] = CanEqual.derived
  extension (self: WindowState) {

    /** The underlying Java `WindowState`. */
    def asJava: JavaWindowState = self

    /** Session, index, and window identifier for this window link. */
    def context: WindowContext = self.context()

    /** The window name reported by tmux. */
    def name: String = self.name()

    /** Whether this window was active in its session at capture time. */
    def active: Boolean = self.active()

    /** Number of panes in this window. */
    def panes: Int = self.panes()

    /** Whether this window is linked into more than one session. */
    def linked: Boolean = self.linked()

    /** Window dimensions in terminal cells. */
    def size: Dimensions = Dimensions.wrap(self.size())

    /** Raw layout string reported by tmux for this window. */
    def layout: String = self.layout()
  }
}

/** Captured state of a session. */
opaque type SessionState = JavaSessionState
object SessionState {

  /** Zero-cost wrapper over a Java `SessionState`. */
  def fromJava(java: JavaSessionState): SessionState = java

  /** Extracts `(id, name, attached, windows)` for pattern matching. */
  def unapply(
      state: SessionState
  ): Some[(id: SessionId, name: String, attached: Boolean, windows: Int)] =
    Some(
      (
        id = SessionId.wrap(state.id()),
        name = state.name(),
        attached = state.attached(),
        windows = state.windows()
      )
    )
  private[scaladsl] def wrap(java: JavaSessionState): SessionState = java
  given CanEqual[SessionState, SessionState] = CanEqual.derived
  given CanEqual[SessionState, JavaSessionState] = CanEqual.derived
  given CanEqual[JavaSessionState, SessionState] = CanEqual.derived
  extension (self: SessionState) {

    /** The underlying Java `SessionState`. */
    def asJava: JavaSessionState = self

    /** The stable tmux session identifier. */
    def id: SessionId = SessionId.wrap(self.id())

    /** The session name reported by tmux. */
    def name: String = self.name()

    /** Whether at least one client was attached at capture time. */
    def attached: Boolean = self.attached()

    /** Number of window links in this session. */
    def windows: Int = self.windows()
  }
}

/** Captured state of an attached client. */
opaque type ClientState = JavaClientState
object ClientState {

  /** Zero-cost wrapper over a Java `ClientState`. */
  def fromJava(java: JavaClientState): ClientState = java

  /** Extracts `(name, session)` for pattern matching. */
  def unapply(
      state: ClientState
  ): Some[(name: String, session: Option[SessionId])] =
    Some(
      (
        name = state.name(),
        session = state.session().toScala.map(SessionId.wrap)
      )
    )
  private[scaladsl] def wrap(java: JavaClientState): ClientState = java
  given CanEqual[ClientState, ClientState] = CanEqual.derived
  given CanEqual[ClientState, JavaClientState] = CanEqual.derived
  given CanEqual[JavaClientState, ClientState] = CanEqual.derived
  extension (self: ClientState) {

    /** The underlying Java `ClientState`. */
    def asJava: JavaClientState = self

    /** The client device name reported by tmux. */
    def name: String = self.name()

    /** Identifier of the session the client is attached to, if any. */
    def session: Option[SessionId] = self.session().toScala.map(SessionId.wrap)
  }
}

/** Captured server hierarchy with Scala collections and options. */
opaque type ServerSnapshot = JavaServerSnapshot
object ServerSnapshot {

  /** Zero-cost wrapper over a Java `ServerSnapshot`. */
  def fromJava(java: JavaServerSnapshot): ServerSnapshot = java

  /** Extracts captured server metadata and collections as a named tuple,
    * supporting both positional matching and partial named matching such as
    * `case ServerSnapshot(serverVersion = v, panes = ps) => ...`.
    */
  def unapply(
      snapshot: ServerSnapshot
  ): Some[
    (
        capturedAt: Instant,
        serverPid: Option[Long],
        serverStartTime: Option[Long],
        serverVersion: Option[TmuxVersion],
        sessions: Vector[SessionState],
        windows: Vector[WindowState],
        panes: Vector[PaneState],
        clients: Vector[ClientState]
    )
  ] =
    Some(
      (
        capturedAt = snapshot.capturedAt(),
        serverPid = snapshot.serverPid().toScala,
        serverStartTime = snapshot.serverStartTime().toScala,
        serverVersion = snapshot.serverVersion().toScala.map(TmuxVersion.wrap),
        sessions = snapshot.sessions().asScala.toVector,
        windows = snapshot.windows().asScala.toVector,
        panes = snapshot.panes().asScala.toVector,
        clients = snapshot.clients().asScala.toVector
      )
    )
  private[scaladsl] def wrap(java: JavaServerSnapshot): ServerSnapshot = java
  given CanEqual[ServerSnapshot, ServerSnapshot] = CanEqual.derived
  given CanEqual[ServerSnapshot, JavaServerSnapshot] = CanEqual.derived
  given CanEqual[JavaServerSnapshot, ServerSnapshot] = CanEqual.derived
  extension (self: ServerSnapshot) {

    /** The underlying Java `ServerSnapshot`. */
    def asJava: JavaServerSnapshot = self

    /** Instant when this snapshot was captured. */
    def capturedAt: Instant = self.capturedAt()

    /** Daemon PID reported in the capture, if available. */
    def serverPid: Option[Long] = self.serverPid().toScala

    /** Daemon start time in epoch seconds, if reported. */
    def serverStartTime: Option[Long] = self.serverStartTime().toScala

    /** Parsed tmux server version, if reported. */
    def serverVersion: Option[TmuxVersion] =
      self.serverVersion().toScala.map(TmuxVersion.wrap)

    /** Captured sessions in tmux order. */
    def sessions: Vector[SessionState] = self.sessions().asScala.toVector

    /** Captured window links in tmux order. */
    def windows: Vector[WindowState] = self.windows().asScala.toVector

    /** Captured pane states in tmux order. */
    def panes: Vector[PaneState] = self.panes().asScala.toVector

    /** Captured attached clients in tmux order. */
    def clients: Vector[ClientState] = self.clients().asScala.toVector

    /** Looks up a captured session by identifier. */
    def session(id: SessionId): Option[SessionState] =
      self.session(id.asJava).toScala

    /** Looks up a captured session by name. */
    def session(name: String): Option[SessionState] =
      self.session(name).toScala

    /** Looks up a captured window link by its context. */
    def window(context: WindowContext): Option[WindowState] =
      self.window(context).toScala

    /** Returns all captured window links belonging to `session`. */
    def windowsOf(session: SessionId): Vector[WindowState] =
      self.windowsOf(session.asJava).asScala.toVector

    /** Returns all captured panes belonging to `context`. */
    def panesOf(context: WindowContext): Vector[PaneState] =
      self.panesOf(context).asScala.toVector
  }
}

/** What a client was viewing at capture time. */
opaque type ClientAttachment = JavaClientAttachment
object ClientAttachment {

  /** Zero-cost wrapper over a Java `ClientAttachment`. */
  def fromJava(java: JavaClientAttachment): ClientAttachment = java

  /** Extracts `(session, activeWindow, activePane)` for pattern matching. */
  def unapply(
      attachment: ClientAttachment
  ): Some[(session: Session, activeWindow: Window, activePane: Pane)] =
    Some(
      (
        session = Session.wrap(attachment.session()),
        activeWindow = Window.wrap(attachment.activeWindow()),
        activePane = Pane.wrap(attachment.activePane())
      )
    )
  private[scaladsl] def wrap(java: JavaClientAttachment): ClientAttachment =
    java
  given CanEqual[ClientAttachment, ClientAttachment] = CanEqual.derived
  given CanEqual[ClientAttachment, JavaClientAttachment] = CanEqual.derived
  given CanEqual[JavaClientAttachment, ClientAttachment] = CanEqual.derived
  extension (self: ClientAttachment) {

    /** The underlying Java `ClientAttachment`. */
    def asJava: JavaClientAttachment = self

    /** The session this client was attached to at capture time. */
    def session: Session = Session.wrap(self.session())

    /** The active window viewed by this client at capture time. */
    def activeWindow: Window = Window.wrap(self.activeWindow())

    /** The active pane viewed by this client at capture time. */
    def activePane: Pane = Pane.wrap(self.activePane())
  }
}

/** Captured metadata and handles from one authenticated server capture. */
opaque type CapturedServer = JavaCapturedServer
object CapturedServer {

  /** Zero-cost wrapper over a Java `CapturedServer`. */
  def fromJava(java: JavaCapturedServer): CapturedServer = java

  /** Extracts captured server metadata and live handles as a named tuple,
    * supporting both positional matching and partial named matching such as
    * `case CapturedServer(identity = id, panes = ps) => ...`.
    */
  def unapply(
      captured: CapturedServer
  ): Some[
    (
        server: Server,
        identity: ServerIdentity,
        snapshot: ServerSnapshot,
        sessions: Vector[Session],
        windows: Vector[Window],
        panes: Vector[Pane],
        clients: Vector[Client]
    )
  ] =
    Some(
      (
        server = Server.wrap(captured.server()),
        identity = ServerIdentity.wrap(captured.identity()),
        snapshot = ServerSnapshot.wrap(captured.snapshot()),
        sessions =
          captured.sessions().asScala.iterator.map(Session.wrap).toVector,
        windows = captured.windows().asScala.iterator.map(Window.wrap).toVector,
        panes = captured.panes().asScala.iterator.map(Pane.wrap).toVector,
        clients = captured.clients().asScala.iterator.map(Client.wrap).toVector
      )
    )
  private[scaladsl] def wrap(java: JavaCapturedServer): CapturedServer = java
  given CanEqual[CapturedServer, CapturedServer] = CanEqual.derived
  given CanEqual[CapturedServer, JavaCapturedServer] = CanEqual.derived
  given CanEqual[JavaCapturedServer, CapturedServer] = CanEqual.derived
  extension (self: CapturedServer) {

    /** The underlying Java captured server. */
    def asJava: JavaCapturedServer = self

    /** The server that acquired this capture. */
    def server: Server = Server.wrap(self.server())

    /** Identity bound to the captured daemon PID without probing tmux. */
    def identity: ServerIdentity = ServerIdentity.wrap(self.identity())

    /** Immutable snapshot supplying every handle in this view. */
    def snapshot: ServerSnapshot = ServerSnapshot.wrap(self.snapshot())

    /** Captured sessions in tmux order. */
    def sessions: Vector[Session] =
      self.sessions().asScala.iterator.map(Session.wrap).toVector

    /** Captured window links in tmux order, retaining each placement. */
    def windows: Vector[Window] =
      self.windows().asScala.iterator.map(Window.wrap).toVector

    /** Captured pane occurrences in tmux order, retaining each placement. */
    def panes: Vector[Pane] =
      self.panes().asScala.iterator.map(Pane.wrap).toVector

    /** Captured attached clients in tmux order. */
    def clients: Vector[Client] =
      self.clients().asScala.iterator.map(Client.wrap).toVector
  }
}
