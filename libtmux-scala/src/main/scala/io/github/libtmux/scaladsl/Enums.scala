package io.github.libtmux.scaladsl

import io.github.libtmux.{
  Direction as JavaDirection,
  Layout as JavaLayout,
  PaneMode as JavaPaneMode,
  SplitDirection as JavaSplitDirection,
  TextOutcome as JavaTextOutcome,
  WakeReason as JavaWakeReason,
  WindowLayout as JavaWindowLayout,
  WindowPlacement as JavaWindowPlacement
}
import io.github.libtmux.batch.OperationOutcome as JavaOperationOutcome
import io.github.libtmux.control.{
  EventSubscription as JavaEventSubscription,
  Notification as JavaNotification
}
import io.github.libtmux.transport.{
  DispatchOutcome as JavaDispatchOutcome,
  Idempotence as JavaIdempotence
}
import scala.jdk.OptionConverters.*

// Native Scala 3 enums mirroring Java enums and closed sum types with
// exhaustive matching and `derives CanEqual`.

/** Window layout token (classic checksummed or JSON from tmux 3.8). */
enum WindowLayout derives CanEqual {
  case Classic(value: String)
  case Json(value: String)

  /** The layout string exactly as tmux reported it. */
  def value: String

  /** The underlying Java `WindowLayout`. */
  def asJava: JavaWindowLayout = this match {
    case Classic(v) => new JavaWindowLayout.Classic(v)
    case Json(v)    => new JavaWindowLayout.Json(v)
  }
}
object WindowLayout {

  /** Parses a reported tmux layout string as `Json` or `Classic`. */
  def of(reported: String): WindowLayout =
    fromJava(JavaWindowLayout.of(reported))

  /** Converts a Java `WindowLayout` into the Scala enum. */
  def fromJava(java: JavaWindowLayout): WindowLayout = java match {
    case c: JavaWindowLayout.Classic => Classic(c.value())
    case j: JavaWindowLayout.Json    => Json(j.value())
  }

  private[scaladsl] def wrap(java: JavaWindowLayout): WindowLayout =
    fromJava(java)
}

// ---------------------------------------------------------------------------
// Scala 3 enums (native exhaustivity, CanEqual, PascalCase, exhaustive mapping)
// ---------------------------------------------------------------------------

/** Direction to move or resize a pane. */
enum Direction derives CanEqual {
  case Up, Down, Left, Right

  /** Converts this direction to Java's `Direction`. */
  def asJava: JavaDirection = this match {
    case Up    => JavaDirection.UP
    case Down  => JavaDirection.DOWN
    case Left  => JavaDirection.LEFT
    case Right => JavaDirection.RIGHT
  }
}
object Direction {
  private given CanEqual[JavaDirection, JavaDirection] = CanEqual.derived

  /** Converts a Java `Direction` into the Scala enum. */
  def fromJava(java: JavaDirection): Direction = wrap(java)
  private[scaladsl] def wrap(java: JavaDirection): Direction = java match {
    case JavaDirection.UP    => Up
    case JavaDirection.DOWN  => Down
    case JavaDirection.LEFT  => Left
    case JavaDirection.RIGHT => Right
  }
}

/** Built-in tmux pane arrangement. */
enum Layout derives CanEqual {
  case EvenHorizontal, EvenVertical, MainHorizontal, MainVertical, Tiled
  case MainHorizontalMirrored, MainVerticalMirrored

  /** The layout name expected by tmux (for example `"even-horizontal"`). */
  def tmuxName: String = asJava.tmuxName()

  /** Converts this layout to Java's `Layout`. */
  def asJava: JavaLayout = this match {
    case EvenHorizontal         => JavaLayout.EVEN_HORIZONTAL
    case EvenVertical           => JavaLayout.EVEN_VERTICAL
    case MainHorizontal         => JavaLayout.MAIN_HORIZONTAL
    case MainVertical           => JavaLayout.MAIN_VERTICAL
    case Tiled                  => JavaLayout.TILED
    case MainHorizontalMirrored => JavaLayout.MAIN_HORIZONTAL_MIRRORED
    case MainVerticalMirrored   => JavaLayout.MAIN_VERTICAL_MIRRORED
  }
}
object Layout {
  private given CanEqual[JavaLayout, JavaLayout] = CanEqual.derived

  /** Looks up a built-in layout by its tmux name. */
  def byTmuxName(name: String): Option[Layout] =
    JavaLayout.byTmuxName(name).toScala.map(wrap)

  /** Converts a Java `Layout` into the Scala enum. */
  def fromJava(java: JavaLayout): Layout = wrap(java)
  private[scaladsl] def wrap(java: JavaLayout): Layout = java match {
    case JavaLayout.EVEN_HORIZONTAL          => EvenHorizontal
    case JavaLayout.EVEN_VERTICAL            => EvenVertical
    case JavaLayout.MAIN_HORIZONTAL          => MainHorizontal
    case JavaLayout.MAIN_VERTICAL            => MainVertical
    case JavaLayout.TILED                    => Tiled
    case JavaLayout.MAIN_HORIZONTAL_MIRRORED => MainHorizontalMirrored
    case JavaLayout.MAIN_VERTICAL_MIRRORED   => MainVerticalMirrored
  }
}

/** Mode a pane is displaying. */
enum PaneMode derives CanEqual {
  case Copy, View, Clock, Tree, Client, Buffer, Options

  /** The mode name reported by tmux. */
  def reported: String = asJava.reported()

  /** Converts this mode to Java's `PaneMode`. */
  def asJava: JavaPaneMode = this match {
    case Copy    => JavaPaneMode.COPY
    case View    => JavaPaneMode.VIEW
    case Clock   => JavaPaneMode.CLOCK
    case Tree    => JavaPaneMode.TREE
    case Client  => JavaPaneMode.CLIENT
    case Buffer  => JavaPaneMode.BUFFER
    case Options => JavaPaneMode.OPTIONS
  }
}
object PaneMode {
  private given CanEqual[JavaPaneMode, JavaPaneMode] = CanEqual.derived

  /** Converts a Java `PaneMode` into the Scala enum. */
  def fromJava(java: JavaPaneMode): PaneMode = wrap(java)
  private[scaladsl] def wrap(java: JavaPaneMode): PaneMode = java match {
    case JavaPaneMode.COPY    => Copy
    case JavaPaneMode.VIEW    => View
    case JavaPaneMode.CLOCK   => Clock
    case JavaPaneMode.TREE    => Tree
    case JavaPaneMode.CLIENT  => Client
    case JavaPaneMode.BUFFER  => Buffer
    case JavaPaneMode.OPTIONS => Options
  }
}

/** Where a split places the new pane relative to the target. */
enum SplitDirection derives CanEqual {
  case Below, Above, Right, Left

  /** Converts this split direction to Java's `SplitDirection`. */
  def asJava: JavaSplitDirection = this match {
    case Below => JavaSplitDirection.BELOW
    case Above => JavaSplitDirection.ABOVE
    case Right => JavaSplitDirection.RIGHT
    case Left  => JavaSplitDirection.LEFT
  }
}
object SplitDirection {
  private given CanEqual[JavaSplitDirection, JavaSplitDirection] =
    CanEqual.derived

  /** Converts a Java `SplitDirection` into the Scala enum. */
  def fromJava(java: JavaSplitDirection): SplitDirection = wrap(java)
  private[scaladsl] def wrap(java: JavaSplitDirection): SplitDirection =
    java match {
      case JavaSplitDirection.BELOW => Below
      case JavaSplitDirection.ABOVE => Above
      case JavaSplitDirection.RIGHT => Right
      case JavaSplitDirection.LEFT  => Left
    }
}

/** Why a wait for text on a pane ended. */
enum TextOutcome derives CanEqual {
  case Appeared, PresentAtEntry, TimedOut, PaneGone, ServerGone

  /** Converts this outcome to Java's `TextOutcome`. */
  def asJava: JavaTextOutcome = this match {
    case Appeared       => JavaTextOutcome.APPEARED
    case PresentAtEntry => JavaTextOutcome.PRESENT_AT_ENTRY
    case TimedOut       => JavaTextOutcome.TIMED_OUT
    case PaneGone       => JavaTextOutcome.PANE_GONE
    case ServerGone     => JavaTextOutcome.SERVER_GONE
  }
}
object TextOutcome {
  private given CanEqual[JavaTextOutcome, JavaTextOutcome] = CanEqual.derived

  /** Converts a Java `TextOutcome` into the Scala enum. */
  def fromJava(java: JavaTextOutcome): TextOutcome = wrap(java)
  private[scaladsl] def wrap(java: JavaTextOutcome): TextOutcome = java match {
    case JavaTextOutcome.APPEARED         => Appeared
    case JavaTextOutcome.PRESENT_AT_ENTRY => PresentAtEntry
    case JavaTextOutcome.TIMED_OUT        => TimedOut
    case JavaTextOutcome.PANE_GONE        => PaneGone
    case JavaTextOutcome.SERVER_GONE      => ServerGone
  }
}

/** Why a channel or predicate wait ended. */
enum WakeReason derives CanEqual {
  case Signalled, TimedOut, ServerGone

  /** Converts this wake reason to Java's `WakeReason`. */
  def asJava: JavaWakeReason = this match {
    case Signalled  => JavaWakeReason.SIGNALLED
    case TimedOut   => JavaWakeReason.TIMED_OUT
    case ServerGone => JavaWakeReason.SERVER_GONE
  }
}
object WakeReason {
  private given CanEqual[JavaWakeReason, JavaWakeReason] = CanEqual.derived

  /** Converts a Java `WakeReason` into the Scala enum. */
  def fromJava(java: JavaWakeReason): WakeReason = wrap(java)
  private[scaladsl] def wrap(java: JavaWakeReason): WakeReason = java match {
    case JavaWakeReason.SIGNALLED   => Signalled
    case JavaWakeReason.TIMED_OUT   => TimedOut
    case JavaWakeReason.SERVER_GONE => ServerGone
  }
}

/** Side on which a new window is placed relative to the current window. */
enum WindowPlacement derives CanEqual {
  case After, Before

  /** Converts this placement to Java's `WindowPlacement`. */
  def asJava: JavaWindowPlacement = this match {
    case After  => JavaWindowPlacement.AFTER
    case Before => JavaWindowPlacement.BEFORE
  }
}
object WindowPlacement {
  private given CanEqual[JavaWindowPlacement, JavaWindowPlacement] =
    CanEqual.derived

  /** Converts a Java `WindowPlacement` into the Scala enum. */
  def fromJava(java: JavaWindowPlacement): WindowPlacement = wrap(java)
  private[scaladsl] def wrap(java: JavaWindowPlacement): WindowPlacement =
    java match {
      case JavaWindowPlacement.AFTER  => After
      case JavaWindowPlacement.BEFORE => Before
    }
}

/** Outcome of one operation inside a batch or control reply. */
enum OperationOutcome derives CanEqual {
  case Complete, Failed, Skipped, Unknown

  /** Converts this outcome to Java's `OperationOutcome`. */
  def asJava: JavaOperationOutcome = this match {
    case Complete => JavaOperationOutcome.COMPLETE
    case Failed   => JavaOperationOutcome.FAILED
    case Skipped  => JavaOperationOutcome.SKIPPED
    case Unknown  => JavaOperationOutcome.UNKNOWN
  }
}
object OperationOutcome {
  private given CanEqual[JavaOperationOutcome, JavaOperationOutcome] =
    CanEqual.derived

  /** Converts a Java `OperationOutcome` into the Scala enum. */
  def fromJava(java: JavaOperationOutcome): OperationOutcome = wrap(java)
  private[scaladsl] def wrap(java: JavaOperationOutcome): OperationOutcome =
    java match {
      case JavaOperationOutcome.COMPLETE => Complete
      case JavaOperationOutcome.FAILED   => Failed
      case JavaOperationOutcome.SKIPPED  => Skipped
      case JavaOperationOutcome.UNKNOWN  => Unknown
    }
}

/** Certainty that tmux applied a transport request. */
enum DispatchOutcome derives CanEqual {
  case NotDispatched, Complete, Unknown

  /** Whether a request with this outcome and `idempotence` is safe to retry
    * verbatim.
    */
  def canRetryVerbatim(idempotence: Idempotence): Boolean =
    asJava.canRetryVerbatim(idempotence.asJava)

  /** Converts this outcome to Java's `DispatchOutcome`. */
  def asJava: JavaDispatchOutcome = this match {
    case NotDispatched => JavaDispatchOutcome.NOT_DISPATCHED
    case Complete      => JavaDispatchOutcome.COMPLETE
    case Unknown       => JavaDispatchOutcome.UNKNOWN
  }
}
object DispatchOutcome {
  private given CanEqual[JavaDispatchOutcome, JavaDispatchOutcome] =
    CanEqual.derived

  /** Converts a Java `DispatchOutcome` into the Scala enum. */
  def fromJava(java: JavaDispatchOutcome): DispatchOutcome = wrap(java)
  private[scaladsl] def wrap(java: JavaDispatchOutcome): DispatchOutcome =
    java match {
      case JavaDispatchOutcome.NOT_DISPATCHED => NotDispatched
      case JavaDispatchOutcome.COMPLETE       => Complete
      case JavaDispatchOutcome.UNKNOWN        => Unknown
    }
}

/** Whether repeating a request leaves tmux unchanged. */
enum Idempotence derives CanEqual {
  case Idempotent, NotIdempotent

  /** Converts this classification to Java's `Idempotence`. */
  def asJava: JavaIdempotence = this match {
    case Idempotent    => JavaIdempotence.IDEMPOTENT
    case NotIdempotent => JavaIdempotence.NOT_IDEMPOTENT
  }
}
object Idempotence {
  private given CanEqual[JavaIdempotence, JavaIdempotence] = CanEqual.derived

  /** Converts a Java `Idempotence` into the Scala enum. */
  def fromJava(java: JavaIdempotence): Idempotence = wrap(java)
  private[scaladsl] def wrap(java: JavaIdempotence): Idempotence = java match {
    case JavaIdempotence.IDEMPOTENT     => Idempotent
    case JavaIdempotence.NOT_IDEMPOTENT => NotIdempotent
  }
}

/** Reason an event subscription ended. */
enum EndReason derives CanEqual {
  case Closed, Completed, ControlExit, TransportFailure, ProtocolFailure,
    Unknown

  /** Converts this reason to Java's `EventSubscription.EndReason`. */
  def asJava: JavaEventSubscription.EndReason = this match {
    case Closed           => JavaEventSubscription.EndReason.CLOSED
    case Completed        => JavaEventSubscription.EndReason.COMPLETED
    case ControlExit      => JavaEventSubscription.EndReason.CONTROL_EXIT
    case TransportFailure => JavaEventSubscription.EndReason.TRANSPORT_FAILURE
    case ProtocolFailure  => JavaEventSubscription.EndReason.PROTOCOL_FAILURE
    case Unknown          => JavaEventSubscription.EndReason.UNKNOWN
  }
}
object EndReason {
  private given CanEqual[
    JavaEventSubscription.EndReason,
    JavaEventSubscription.EndReason
  ] = CanEqual.derived

  /** Converts a Java `EventSubscription.EndReason` into the Scala enum. */
  def fromJava(java: JavaEventSubscription.EndReason): EndReason = wrap(java)
  private[scaladsl] def wrap(
      java: JavaEventSubscription.EndReason
  ): EndReason = java match {
    case JavaEventSubscription.EndReason.CLOSED            => Closed
    case JavaEventSubscription.EndReason.COMPLETED         => Completed
    case JavaEventSubscription.EndReason.CONTROL_EXIT      => ControlExit
    case JavaEventSubscription.EndReason.TRANSPORT_FAILURE => TransportFailure
    case JavaEventSubscription.EndReason.PROTOCOL_FAILURE  => ProtocolFailure
    case JavaEventSubscription.EndReason.UNKNOWN           => Unknown
  }
}

/** Typed control-mode notification for exhaustive Scala pattern matching,
  * mirroring Java's sealed `io.github.libtmux.control.Notification`.
  */
enum Notification derives CanEqual {
  case WindowAdded(window: WindowId, attached: Boolean)
  case WindowClosed(window: WindowId, attached: Boolean)
  case WindowRenamed(window: WindowId, name: String, attached: Boolean)
  case WindowPaneChanged(window: WindowId, pane: PaneId)
  case LayoutChanged(window: WindowId, layout: WindowLayout)
  case SessionChanged(session: SessionId, name: String)
  case SessionRenamed(session: SessionId, name: String)
  case SessionsChanged
  case SessionWindowChanged(session: SessionId, window: WindowId)
  case ClientSessionChanged(client: String, session: SessionId, name: String)
  case ClientDetached(client: String)
  case PaneModeChanged(pane: PaneId)
  case PasteBufferChanged(buffer: String)
  case PasteBufferDeleted(buffer: String)
  case SubscriptionChanged(
      name: String,
      value: String,
      session: Option[SessionId],
      window: Option[WindowId],
      pane: Option[PaneId]
  )
  case Pause(pane: PaneId)
  case Continue(pane: PaneId)
  case Message(text: String)
  case ConfigError(cause: String)
  case Exit(reason: Option[String])
  case Unknown(kind: String)

  /** Converts this notification back to Java's `Notification`. */
  def asJava: JavaNotification = this match {
    case WindowAdded(window, attached) =>
      new JavaNotification.WindowAdded(window.asJava, attached)
    case WindowClosed(window, attached) =>
      new JavaNotification.WindowClosed(window.asJava, attached)
    case WindowRenamed(window, name, attached) =>
      new JavaNotification.WindowRenamed(window.asJava, name, attached)
    case WindowPaneChanged(window, pane) =>
      new JavaNotification.WindowPaneChanged(window.asJava, pane.asJava)
    case LayoutChanged(window, layout) =>
      new JavaNotification.LayoutChanged(window.asJava, layout.asJava)
    case SessionChanged(session, name) =>
      new JavaNotification.SessionChanged(session.asJava, name)
    case SessionRenamed(session, name) =>
      new JavaNotification.SessionRenamed(session.asJava, name)
    case SessionsChanged =>
      new JavaNotification.SessionsChanged()
    case SessionWindowChanged(session, window) =>
      new JavaNotification.SessionWindowChanged(session.asJava, window.asJava)
    case ClientSessionChanged(client, session, name) =>
      new JavaNotification.ClientSessionChanged(client, session.asJava, name)
    case ClientDetached(client) =>
      new JavaNotification.ClientDetached(client)
    case PaneModeChanged(pane) =>
      new JavaNotification.PaneModeChanged(pane.asJava)
    case PasteBufferChanged(buffer) =>
      new JavaNotification.PasteBufferChanged(buffer)
    case PasteBufferDeleted(buffer) =>
      new JavaNotification.PasteBufferDeleted(buffer)
    case SubscriptionChanged(name, value, session, window, pane) =>
      new JavaNotification.SubscriptionChanged(
        name,
        value,
        session.map(_.asJava).toJava,
        window.map(_.asJava).toJava,
        pane.map(_.asJava).toJava
      )
    case Pause(pane) =>
      new JavaNotification.Pause(pane.asJava)
    case Continue(pane) =>
      new JavaNotification.Continue(pane.asJava)
    case Message(text) =>
      new JavaNotification.Message(text)
    case ConfigError(cause) =>
      new JavaNotification.ConfigError(cause)
    case Exit(reason) =>
      new JavaNotification.Exit(reason.toJava)
    case Unknown(kind) =>
      new JavaNotification.Unknown(kind)
  }
}

object Notification {

  /** Converts a Java `Notification` into the Scala enum. */
  def fromJava(java: JavaNotification): Notification = java match {
    case n: JavaNotification.WindowAdded =>
      WindowAdded(WindowId.wrap(n.window()), n.attached())
    case n: JavaNotification.WindowClosed =>
      WindowClosed(WindowId.wrap(n.window()), n.attached())
    case n: JavaNotification.WindowRenamed =>
      WindowRenamed(WindowId.wrap(n.window()), n.name(), n.attached())
    case n: JavaNotification.WindowPaneChanged =>
      WindowPaneChanged(WindowId.wrap(n.window()), PaneId.wrap(n.pane()))
    case n: JavaNotification.LayoutChanged =>
      LayoutChanged(WindowId.wrap(n.window()), WindowLayout.wrap(n.layout()))
    case n: JavaNotification.SessionChanged =>
      SessionChanged(SessionId.wrap(n.session()), n.name())
    case n: JavaNotification.SessionRenamed =>
      SessionRenamed(SessionId.wrap(n.session()), n.name())
    case _: JavaNotification.SessionsChanged =>
      SessionsChanged
    case n: JavaNotification.SessionWindowChanged =>
      SessionWindowChanged(
        SessionId.wrap(n.session()),
        WindowId.wrap(n.window())
      )
    case n: JavaNotification.ClientSessionChanged =>
      ClientSessionChanged(n.client(), SessionId.wrap(n.session()), n.name())
    case n: JavaNotification.ClientDetached =>
      ClientDetached(n.client())
    case n: JavaNotification.PaneModeChanged =>
      PaneModeChanged(PaneId.wrap(n.pane()))
    case n: JavaNotification.PasteBufferChanged =>
      PasteBufferChanged(n.buffer())
    case n: JavaNotification.PasteBufferDeleted =>
      PasteBufferDeleted(n.buffer())
    case n: JavaNotification.SubscriptionChanged =>
      SubscriptionChanged(
        n.name(),
        n.value(),
        n.session().toScala.map(SessionId.wrap),
        n.window().toScala.map(WindowId.wrap),
        n.pane().toScala.map(PaneId.wrap)
      )
    case n: JavaNotification.Pause =>
      Pause(PaneId.wrap(n.pane()))
    case n: JavaNotification.Continue =>
      Continue(PaneId.wrap(n.pane()))
    case n: JavaNotification.Message =>
      Message(n.text())
    case n: JavaNotification.ConfigError =>
      ConfigError(n.cause())
    case n: JavaNotification.Exit =>
      Exit(n.reason().toScala)
    case n: JavaNotification.Unknown =>
      Unknown(n.kind())
  }

  private[scaladsl] def wrap(java: JavaNotification): Notification =
    fromJava(java)
}
