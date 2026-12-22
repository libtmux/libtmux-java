package io.github.libtmux.scaladsl

import io.github.libtmux.control.{
  ControlEvent as JavaControlEvent,
  ControlReply as JavaControlReply,
  PaneOutput as JavaPaneOutput,
  PaneOutputDecoder as JavaPaneOutputDecoder
}
import io.github.libtmux.control.EventSubscription.Termination as JavaTermination
import java.nio.ByteBuffer
import scala.collection.immutable.VectorMap
import scala.jdk.CollectionConverters.*
import scala.jdk.OptionConverters.*

// Zero-cost opaque mirrors over Java control-mode replies, output, events,
// and termination metadata.

/** Reply to one control-mode command. */
opaque type ControlReply = JavaControlReply
object ControlReply {

  /** Zero-cost wrapper over a Java `ControlReply`. */
  def fromJava(java: JavaControlReply): ControlReply = java

  /** Extracts `(outcome, lines)` for pattern matching. */
  def unapply(
      reply: ControlReply
  ): Some[(outcome: OperationOutcome, lines: Vector[String])] =
    Some(
      (
        outcome = OperationOutcome.wrap(reply.outcome()),
        lines = reply.lines().asScala.toVector
      )
    )
  private[scaladsl] def wrap(java: JavaControlReply): ControlReply = java
  given CanEqual[ControlReply, ControlReply] = CanEqual.derived
  given CanEqual[ControlReply, JavaControlReply] = CanEqual.derived
  given CanEqual[JavaControlReply, ControlReply] = CanEqual.derived
  extension (self: ControlReply) {

    /** The underlying Java `ControlReply`. */
    def asJava: JavaControlReply = self

    /** Outcome reported for this control command. */
    def outcome: OperationOutcome = OperationOutcome.wrap(self.outcome())

    /** Response lines emitted between `%begin` and `%end`/`%error`. */
    def lines: Vector[String] = self.lines().asScala.toVector

    /** Whether tmux completed the command without error. */
    def succeeded: Boolean = self.succeeded()
  }
}

/** Output pushed from a pane in control mode. */
opaque type PaneOutput = JavaPaneOutput
object PaneOutput {

  /** Zero-cost wrapper over a Java `PaneOutput`. */
  def fromJava(java: JavaPaneOutput): PaneOutput = java

  /** Zero-allocation Scala 3 name-based extractor for [[PaneOutput]]. `_3`
    * copies raw wire bytes into an `IArray[Byte]` only when bound; matching
    * `case PaneOutput(pane, data, _) =>` performs no byte copy.
    */
  final class Unapply private[scaladsl] (private val raw: JavaPaneOutput)
      extends AnyVal {

    /** Always `false`: every [[PaneOutput]] matches. */
    def isEmpty: Boolean = false

    /** Returns this extractor for name-based pattern matching. */
    def get: Unapply = this

    /** The pane identifier that produced this output. */
    def _1: PaneId = PaneId.wrap(raw.pane())

    /** The client's pre-decoded text view of this output chunk. */
    def _2: String = raw.data()

    /** Immutable copy of the raw wire bytes, computed only when bound. */
    def _3: IArray[Byte] = PaneOutput.bytes(raw)
  }

  /** Extracts `(pane, data, bytes)` for pattern matching without copying wire
    * bytes unless the third position is bound. Uses a positional name-based
    * `AnyVal` extractor (rather than a named tuple) to avoid allocating or
    * copying raw bytes on `case PaneOutput(pane, data, _) =>`.
    */
  def unapply(output: PaneOutput): Unapply = new Unapply(output)
  private[scaladsl] def wrap(java: JavaPaneOutput): PaneOutput = java
  given CanEqual[PaneOutput, PaneOutput] = CanEqual.derived
  given CanEqual[PaneOutput, JavaPaneOutput] = CanEqual.derived
  given CanEqual[JavaPaneOutput, PaneOutput] = CanEqual.derived
  extension (self: PaneOutput) {

    /** The underlying Java pane output event. */
    def asJava: JavaPaneOutput = self

    /** The pane that produced this output. */
    def pane: PaneId = PaneId.wrap(self.pane())

    /** The client's pre-decoded text view of this output chunk. */
    def data: String = self.data()

    /** Immutable copy of the raw wire bytes for this output chunk. */
    def bytes: IArray[Byte] = {
      val buf = self.bytes().duplicate()
      val copy = new Array[Byte](buf.remaining())
      buf.get(copy)
      IArray.unsafeFromArray(copy)
    }

    /** A fresh read-only view of the underlying `ByteBuffer` without copying.
      */
    def byteBuffer: ByteBuffer = self.bytes().asReadOnlyBuffer()
  }
}

/** Decodes a subscriber's raw UTF-8 pane output incrementally across chunks.
  * Incomplete characters wait for the same pane's next chunk; malformed bytes
  * become `\xHH` escapes. Call `reset()` after each subscription gap and
  * `finish()` at termination. Confine an instance to one reader.
  */
opaque type PaneOutputDecoder = JavaPaneOutputDecoder
object PaneOutputDecoder {

  /** Creates a decoder buffering incomplete characters for up to `capacity`
    * panes. A new partial pane evicts the oldest partial pane and increments
    * `resetCount`.
    *
    * @throws java.lang.IllegalArgumentException
    *   if `capacity` is not positive
    */
  def apply(capacity: Int): PaneOutputDecoder =
    new JavaPaneOutputDecoder(capacity)

  /** Zero-cost wrapper over a Java `PaneOutputDecoder`. */
  def fromJava(java: JavaPaneOutputDecoder): PaneOutputDecoder = java

  private[scaladsl] def wrap(java: JavaPaneOutputDecoder): PaneOutputDecoder =
    java

  /** Strict equality for decoders (reference identity). */
  given CanEqual[PaneOutputDecoder, PaneOutputDecoder] = CanEqual.derived
  given CanEqual[PaneOutputDecoder, JavaPaneOutputDecoder] = CanEqual.derived
  given CanEqual[JavaPaneOutputDecoder, PaneOutputDecoder] = CanEqual.derived

  extension (self: PaneOutputDecoder) {

    /** The underlying Java pane output decoder. */
    def asJava: JavaPaneOutputDecoder = self

    /** Decodes the preserved raw bytes from `output`, ignoring pre-decoded
      * text.
      */
    def decode(output: PaneOutput): String =
      self.decode(PaneOutput.asJava(output))

    /** Discards all partial characters after a gap and counts that reset. */
    def reset(): Unit = self.reset()

    /** Monotonic count of gap resets and partial-pane evictions. */
    def resetCount: Long = self.resetCount()

    /** Escapes remaining partial bytes by pane, releases them, and returns an
      * insertion-ordered immutable map keyed by [[PaneId]].
      */
    def finish(): VectorMap[PaneId, String] =
      VectorMap.from(
        self
          .finish()
          .asScala
          .iterator
          .map { case (k, v) =>
            PaneId.wrap(k) -> v
          }
      )
  }
}

/** Notification volunteered by tmux in control mode. */
opaque type ControlEvent = JavaControlEvent
object ControlEvent {

  /** Zero-cost wrapper over a Java `ControlEvent`. */
  def fromJava(java: JavaControlEvent): ControlEvent = java

  /** Extracts this control event's fields as a named tuple, supporting both
    * positional matching and partial named matching such as
    * `case ControlEvent(kind = k, paneId = Some(id)) => ...`.
    */
  def unapply(
      event: ControlEvent
  ): Some[
    (
        kind: String,
        fields: Vector[String],
        value: Option[String],
        notification: Notification,
        subscription: Option[String],
        paneId: Option[PaneId],
        windowId: Option[WindowId]
    )
  ] =
    Some(
      (
        kind = event.kind(),
        fields = event.fields().asScala.toVector,
        value = event.value().toScala,
        notification = Notification.wrap(event.notification()),
        subscription = event.subscription().toScala,
        paneId = event.paneId().toScala.map(PaneId.wrap),
        windowId = event.windowId().toScala.map(WindowId.wrap)
      )
    )
  private[scaladsl] def wrap(java: JavaControlEvent): ControlEvent = java
  given CanEqual[ControlEvent, ControlEvent] = CanEqual.derived
  given CanEqual[ControlEvent, JavaControlEvent] = CanEqual.derived
  given CanEqual[JavaControlEvent, ControlEvent] = CanEqual.derived
  extension (self: ControlEvent) {

    /** The underlying Java control event. */
    def asJava: JavaControlEvent = self

    /** The raw event name reported by tmux. */
    def kind: String = self.kind()

    /** Positional fields accompanying the event. */
    def fields: Vector[String] = self.fields().asScala.toVector

    /** Optional payload text (for example a watch value). */
    def value: Option[String] = self.value().toScala

    /** Typed control notification for exhaustive Scala pattern matching. */
    def notification: Notification = Notification.wrap(self.notification())

    /** Subscription name if this event came from a watch. */
    def subscription: Option[String] = self.subscription().toScala

    /** Target pane identifier, if reported by this event. */
    def paneId: Option[PaneId] = self.paneId().toScala.map(PaneId.wrap)

    /** Target window identifier, if reported by this event. */
    def windowId: Option[WindowId] = self.windowId().toScala.map(WindowId.wrap)
  }
}

/** First observed termination classification for a control subscription. */
opaque type Termination = JavaTermination
object Termination {

  /** Zero-cost wrapper over a Java `EventSubscription.Termination`. */
  def fromJava(java: JavaTermination): Termination = java

  /** Extracts `(reason, cause)` for pattern matching. */
  def unapply(
      termination: Termination
  ): Some[(reason: EndReason, cause: Option[Throwable])] =
    Some(
      (
        reason = EndReason.wrap(termination.reason()),
        cause = termination.cause().toScala
      )
    )
  private[scaladsl] def wrap(java: JavaTermination): Termination = java
  given CanEqual[Termination, Termination] = CanEqual.derived
  given CanEqual[Termination, JavaTermination] = CanEqual.derived
  given CanEqual[JavaTermination, Termination] = CanEqual.derived
  extension (self: Termination) {

    /** The underlying Java termination record. */
    def asJava: JavaTermination = self

    /** Why the subscription ended. */
    def reason: EndReason = EndReason.wrap(self.reason())

    /** Underlying failure cause, if the subscription ended with an error. */
    def cause: Option[Throwable] = self.cause().toScala
  }
}
