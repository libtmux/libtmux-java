package io.github.libtmux.scaladsl.catseffect

import cats.{Applicative, Eq, Eval, Hash, Monad, Order, Show, Traverse}
import io.github.libtmux.scaladsl as direct

/** Instances for direct-style opaque handles, IDs, geometry/version mirrors,
  * all 12 mirrored enums, ADT/result/spec mirrors, `Delivery` (`Monad` and
  * `Traverse`), `ExitBehavior`, `CardinalityError`, `OptionKey`,
  * `PaneOutputDecoder`, `LiveView.View`, `LiveView.Capture`, and direct
  * `ControlClient`/`Channel`/`LiveView`, derived from Java's
  * `equals`/`hashCode`/`toString`, `WindowIndex`'s index, and `TmuxVersion`'s
  * `Comparable`. Cats handles (`Server[F]`, `Session[F]`, `Window[F]`,
  * `Pane[F]`, `Client[F]`, `CapturedServer[F]`, `ClientAttachment[F]`,
  * `LiveView[F]`, `LiveView.Capture[F]`, `ControlClient[F]`, `Channel[F]`, and
  * the nine subsystem wrappers) carry their own `Hash`, `Show`, and `CanEqual`
  * givens on their companions so they resolve without importing this object.
  */
private[catseffect] sealed trait LowPriorityDeliveryInstances {
  given deliveryEq[A](using E: Eq[A]): Eq[direct.Delivery[A]] =
    new Eq[direct.Delivery[A]] {
      def eqv(x: direct.Delivery[A], y: direct.Delivery[A]): Boolean =
        (x, y) match {
          case (direct.Delivery.Event(a), direct.Delivery.Event(b)) =>
            E.eqv(a, b)
          case (direct.Delivery.Gap(m), direct.Delivery.Gap(n)) => m == n
          case _                                                => false
        }
    }
}

object Instances extends LowPriorityDeliveryInstances {

  private[catseffect] def derived[A]: Hash[A] & Show[A] = new Hash[A]
    with Show[A] {
    def eqv(x: A, y: A): Boolean = x.equals(y)
    def hash(x: A): Int = x.hashCode()
    def show(x: A): String = x.toString
  }

  given serverInstances: (Hash[direct.Server] & Show[direct.Server]) = derived
  given directSessionInstances: (Hash[direct.Session] & Show[direct.Session]) =
    derived
  given directWindowInstances: (Hash[direct.Window] & Show[direct.Window]) =
    derived
  given directPaneInstances: (Hash[direct.Pane] & Show[direct.Pane]) = derived
  given directClientInstances: (Hash[direct.Client] & Show[direct.Client]) =
    derived

  given paneIdInstances: (Hash[direct.PaneId] & Show[direct.PaneId]) = derived
  given sessionIdInstances: (Hash[direct.SessionId] & Show[direct.SessionId]) =
    derived
  given windowIdInstances: (Hash[direct.WindowId] & Show[direct.WindowId]) =
    derived

  /** `WindowIndex` orders by its non-negative numeric position. */
  given windowIndexInstances: (Order[direct.WindowIndex] &
    Hash[direct.WindowIndex] & Show[direct.WindowIndex]) =
    new Order[direct.WindowIndex]
      with Hash[direct.WindowIndex]
      with Show[direct.WindowIndex] {
      def compare(x: direct.WindowIndex, y: direct.WindowIndex): Int =
        java.lang.Integer.compare(x.value, y.value)
      def hash(x: direct.WindowIndex): Int = x.hashCode()
      def show(x: direct.WindowIndex): String = x.toString
    }
  given windowContextInstances
      : (Hash[direct.WindowContext] & Show[direct.WindowContext]) = derived
  given dimensionsInstances
      : (Hash[direct.Dimensions] & Show[direct.Dimensions]) = derived
  given panePositionInstances
      : (Hash[direct.PanePosition] & Show[direct.PanePosition]) = derived
  given paneEdgesInstances: (Hash[direct.PaneEdges] & Show[direct.PaneEdges]) =
    derived
  given bufferInfoInstances
      : (Hash[direct.BufferInfo] & Show[direct.BufferInfo]) = derived
  given windowLayoutInstances
      : (Hash[direct.WindowLayout] & Show[direct.WindowLayout]) = derived

  given directionInstances: (Hash[direct.Direction] & Show[direct.Direction]) =
    derived
  given layoutInstances: (Hash[direct.Layout] & Show[direct.Layout]) = derived
  given paneModeInstances: (Hash[direct.PaneMode] & Show[direct.PaneMode]) =
    derived
  given splitDirectionInstances
      : (Hash[direct.SplitDirection] & Show[direct.SplitDirection]) = derived
  given textOutcomeInstances
      : (Hash[direct.TextOutcome] & Show[direct.TextOutcome]) = derived
  given wakeReasonInstances
      : (Hash[direct.WakeReason] & Show[direct.WakeReason]) = derived
  given windowPlacementInstances
      : (Hash[direct.WindowPlacement] & Show[direct.WindowPlacement]) = derived
  given operationOutcomeInstances
      : (Hash[direct.OperationOutcome] & Show[direct.OperationOutcome]) =
    derived
  given dispatchOutcomeInstances
      : (Hash[direct.DispatchOutcome] & Show[direct.DispatchOutcome]) = derived
  given idempotenceInstances
      : (Hash[direct.Idempotence] & Show[direct.Idempotence]) = derived
  given endReasonInstances: (Hash[direct.EndReason] & Show[direct.EndReason]) =
    derived
  given paneRunOutcomeInstances
      : (Hash[direct.PaneRun.Outcome] & Show[direct.PaneRun.Outcome]) = derived
  given serverEndpointInstances
      : (Hash[direct.ServerEndpoint] & Show[direct.ServerEndpoint]) = derived
  given notificationInstances
      : (Hash[direct.Notification] & Show[direct.Notification]) = derived
  given paneSizeInstances: (Hash[direct.PaneSize] & Show[direct.PaneSize]) =
    derived
  given paneStartInstances: (Hash[direct.PaneStart] & Show[direct.PaneStart]) =
    derived
  given sessionSizingInstances
      : (Hash[direct.SessionSizing] & Show[direct.SessionSizing]) = derived
  given windowCollisionInstances
      : (Hash[direct.WindowCollision] & Show[direct.WindowCollision]) = derived
  given captureStartInstances
      : (Hash[direct.CaptureStart] & Show[direct.CaptureStart]) = derived
  given captureEndInstances
      : (Hash[direct.CaptureEnd] & Show[direct.CaptureEnd]) = derived
  given trailingSpaceInstances
      : (Hash[direct.TrailingSpace] & Show[direct.TrailingSpace]) = derived

  given serverIdentityInstances
      : (Hash[direct.ServerIdentity] & Show[direct.ServerIdentity]) = derived
  given paneStateInstances: (Hash[direct.PaneState] & Show[direct.PaneState]) =
    derived
  given windowStateInstances
      : (Hash[direct.WindowState] & Show[direct.WindowState]) = derived
  given sessionStateInstances
      : (Hash[direct.SessionState] & Show[direct.SessionState]) = derived
  given clientStateInstances
      : (Hash[direct.ClientState] & Show[direct.ClientState]) = derived
  given serverSnapshotInstances
      : (Hash[direct.ServerSnapshot] & Show[direct.ServerSnapshot]) = derived
  given clientAttachmentInstances
      : (Hash[direct.ClientAttachment] & Show[direct.ClientAttachment]) =
    derived
  given commandResultInstances
      : (Hash[direct.CommandResult] & Show[direct.CommandResult]) = derived
  given operationResultInstances
      : (Hash[direct.OperationResult] & Show[direct.OperationResult]) = derived
  given batchResultInstances
      : (Hash[direct.BatchResult] & Show[direct.BatchResult]) = derived
  given paneRunInstances: (Hash[direct.PaneRun] & Show[direct.PaneRun]) =
    derived
  given textWaitInstances: (Hash[direct.TextWait] & Show[direct.TextWait]) =
    derived
  given controlReplyInstances
      : (Hash[direct.ControlReply] & Show[direct.ControlReply]) = derived
  given paneOutputInstances
      : (Hash[direct.PaneOutput] & Show[direct.PaneOutput]) = derived
  given capturedServerInstances
      : (Hash[direct.CapturedServer] & Show[direct.CapturedServer]) = derived
  given controlEventInstances
      : (Hash[direct.ControlEvent] & Show[direct.ControlEvent]) = derived
  given terminationInstances
      : (Hash[direct.Termination] & Show[direct.Termination]) = derived
  given sessionSpecInstances
      : (Hash[direct.SessionSpec] & Show[direct.SessionSpec]) = derived
  given windowSpecInstances
      : (Hash[direct.WindowSpec] & Show[direct.WindowSpec]) = derived
  given splitSpecInstances: (Hash[direct.SplitSpec] & Show[direct.SplitSpec]) =
    derived
  given captureSpecInstances
      : (Hash[direct.CaptureSpec] & Show[direct.CaptureSpec]) = derived
  given serverConfigInstances
      : (Hash[direct.ServerConfig] & Show[direct.ServerConfig]) = derived
  given serverLaunchInstances
      : (Hash[direct.ServerLaunch] & Show[direct.ServerLaunch]) = derived
  given operationReportInstances
      : (Hash[direct.OperationReport] & Show[direct.OperationReport]) = derived

  given exitBehaviorInstances
      : (Hash[direct.ExitBehavior] & Show[direct.ExitBehavior]) = derived
  given deliveryMonad: (Monad[direct.Delivery] & Traverse[direct.Delivery]) =
    new Monad[direct.Delivery] with Traverse[direct.Delivery] {
      def pure[A](x: A): direct.Delivery[A] = direct.Delivery.Event(x)
      def flatMap[A, B](fa: direct.Delivery[A])(
          f: A => direct.Delivery[B]
      ): direct.Delivery[B] = fa.flatMap(f)
      @annotation.tailrec
      def tailRecM[A, B](a: A)(
          f: A => direct.Delivery[Either[A, B]]
      ): direct.Delivery[B] = f(a) match {
        case direct.Delivery.Gap(missed)        => direct.Delivery.Gap(missed)
        case direct.Delivery.Event(Left(next))  => tailRecM(next)(f)
        case direct.Delivery.Event(Right(done)) => direct.Delivery.Event(done)
      }
      override def map[A, B](fa: direct.Delivery[A])(
          f: A => B
      ): direct.Delivery[B] = fa.map(f)
      def foldLeft[A, B](fa: direct.Delivery[A], b: B)(f: (B, A) => B): B =
        fa match {
          case direct.Delivery.Event(a) => f(b, a)
          case direct.Delivery.Gap(_)   => b
        }
      def foldRight[A, B](fa: direct.Delivery[A], lb: Eval[B])(
          f: (A, Eval[B]) => Eval[B]
      ): Eval[B] = fa match {
        case direct.Delivery.Event(a) => f(a, lb)
        case direct.Delivery.Gap(_)   => lb
      }
      def traverse[G[_]: Applicative, A, B](
          fa: direct.Delivery[A]
      )(f: A => G[B]): G[direct.Delivery[B]] = fa match {
        case direct.Delivery.Event(a) =>
          Applicative[G].map(f(a))(direct.Delivery.Event(_))
        case direct.Delivery.Gap(missed) =>
          Applicative[G].pure(direct.Delivery.Gap(missed))
      }
    }
  given deliveryHash[A](using H: Hash[A]): Hash[direct.Delivery[A]] =
    new Hash[direct.Delivery[A]] {
      def eqv(x: direct.Delivery[A], y: direct.Delivery[A]): Boolean =
        (x, y) match {
          case (direct.Delivery.Event(a), direct.Delivery.Event(b)) =>
            H.eqv(a, b)
          case (direct.Delivery.Gap(m), direct.Delivery.Gap(n)) => m == n
          case _                                                => false
        }
      def hash(x: direct.Delivery[A]): Int = x match {
        case direct.Delivery.Event(a) => 31 * 17 + H.hash(a)
        case direct.Delivery.Gap(n)   => 31 * 29 + java.lang.Long.hashCode(n)
      }
    }

  given deliveryShow[A](using S: Show[A]): Show[direct.Delivery[A]] =
    Show.show {
      case direct.Delivery.Event(a) => s"Event(${S.show(a)})"
      case direct.Delivery.Gap(n)   => s"Gap($n)"
    }

  given cardinalityErrorInstances
      : (Hash[direct.CardinalityError] & Show[direct.CardinalityError]) =
    derived
  given optionKeyInstances[T]
      : (Hash[direct.OptionKey[T]] & Show[direct.OptionKey[T]]) = derived
  given paneOutputDecoderInstances
      : (Hash[direct.PaneOutputDecoder] & Show[direct.PaneOutputDecoder]) =
    derived
  given liveViewViewInstances
      : (Hash[direct.live.LiveView.View] & Show[direct.live.LiveView.View]) =
    derived
  given liveViewCaptureInstances: (Hash[direct.live.LiveView.Capture] &
    Show[direct.live.LiveView.Capture]) =
    derived
  given directControlClientInstances
      : (Hash[direct.ControlClient] & Show[direct.ControlClient]) = derived
  given directChannelInstances: (Hash[direct.Channel] & Show[direct.Channel]) =
    derived
  given directLiveViewInstances
      : (Hash[direct.live.LiveView] & Show[direct.live.LiveView]) = derived

  /** `TmuxVersion` defines a natural order in Java (`implements Comparable`).
    */
  given tmuxVersionInstances: (Order[direct.TmuxVersion] &
    Hash[direct.TmuxVersion] & Show[direct.TmuxVersion]) =
    new Order[direct.TmuxVersion]
      with Hash[direct.TmuxVersion]
      with Show[direct.TmuxVersion] {
      def compare(x: direct.TmuxVersion, y: direct.TmuxVersion): Int =
        x.asJava.compareTo(y.asJava)
      def hash(x: direct.TmuxVersion): Int = x.hashCode()
      def show(x: direct.TmuxVersion): String = x.toString
    }
}
