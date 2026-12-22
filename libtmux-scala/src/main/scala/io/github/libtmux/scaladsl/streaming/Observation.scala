package io.github.libtmux.scaladsl.streaming

import io.github.libtmux.control.EventSubscription
import io.github.libtmux.scaladsl.{
  Delivery,
  PaneId,
  PaneOutput,
  PaneOutputDecoder,
  Termination
}
import java.util.concurrent.atomic.AtomicBoolean
import scala.concurrent.duration.FiniteDuration
import scala.jdk.DurationConverters.*
import scala.jdk.OptionConverters.*

/** A single-consumer guard over one Java subscription, for direct-style
  * reading.
  */
final class Observation[T] private (
    private val sub: EventSubscription[?],
    private val pollNext: FiniteDuration => Option[Delivery[T]],
    private val openRaw: () => Observation.RawStream[T],
    private val closeSub: () => Unit
) extends AutoCloseable {

  private val reading = new AtomicBoolean(false)
  private val stateLock = new AnyRef
  private var closed = false
  private var prefetched: Option[Delivery[T]] = None

  /** The underlying Java event subscription: the one escape hatch. */
  def asJava: EventSubscription[?] = sub

  /** Runs `use` over every step waiting or arriving within `pollTimeout` per
    * poll, until the subscription closes or a poll times out without a new
    * delivery. Rejects a second, overlapping `read` on this observation, and
    * invalidates the supplied iterator once `use` returns. If `close()` runs
    * concurrently during a poll, any unread arrival is discarded and iteration
    * ends without raising; inspect [[isClosed]] and [[termination]] for why the
    * stream stopped.
    *
    * @throws java.lang.InterruptedException
    *   if the calling thread is interrupted while waiting for the next delivery
    */
  def read[A](pollTimeout: FiniteDuration)(
      use: Iterator[Delivery[T]] => A
  ): A = {
    if (!reading.compareAndSet(false, true))
      throw new IllegalStateException(
        "an observation already has an active consumer"
      )
    val active = new AtomicBoolean(true)
    val iterator = new Iterator[Delivery[T]] {
      private var ended = false

      private def requireActive(): Unit =
        if (!active.get())
          throw new IllegalStateException(
            "observation iterator used outside its read scope"
          )

      override def hasNext: Boolean = {
        requireActive()
        val ready = stateLock.synchronized {
          if (prefetched.isDefined) Some(true)
          else if (closed || ended) {
            ended = true
            Some(false)
          } else None
        }
        ready match {
          case Some(value) => value
          case None        =>
            val next = pollNext(pollTimeout)
            stateLock.synchronized {
              if (closed) {
                ended = true
                false
              } else {
                next match {
                  case some @ Some(_) =>
                    prefetched = some
                    true
                  case None =>
                    ended = true
                    false
                }
              }
            }
        }
      }

      override def next(): Delivery[T] = {
        requireActive()
        if (!hasNext) throw new NoSuchElementException("observation ended")
        stateLock.synchronized {
          prefetched match {
            case Some(value) =>
              prefetched = None
              value
            case None =>
              ended = true
              throw new NoSuchElementException("observation ended")
          }
        }
      }
    }
    try use(iterator)
    finally {
      stateLock.synchronized {
        active.set(false)
        reading.set(false)
        if (closed) prefetched = None
      }
    }
  }

  /** Streams every step from the underlying subscription to `emit`, enforcing
    * the single-consumer guard and closing the subscription stream on exit. If
    * opening the underlying stream fails (for example, because a caller already
    * claimed `EventSubscription.stream()`), this observation is left open.
    */
  private[scaladsl] def forEachStep(emit: Delivery[T] => Unit): Unit = {
    if (!reading.compareAndSet(false, true))
      throw new IllegalStateException(
        "an observation already has an active consumer"
      )
    var closeStream: Option[() => Unit] = None
    var primary: Option[Throwable] = None
    try {
      val alreadyClosed = stateLock.synchronized(closed)
      if (!alreadyClosed) {
        val raw = openRaw()
        closeStream = Some(raw.close)
        val (closedNow, buffered) = stateLock.synchronized {
          val item = prefetched
          prefetched = None
          (closed, item)
        }
        if (!closedNow) {
          buffered.foreach(emit)
          raw.forEach(emit)
        }
      }
    } catch {
      case t: Throwable =>
        primary = Some(t)
        throw t
    } finally {
      try {
        closeStream.foreach { closeRaw =>
          val afterRaw = closeStep(primary, closeRaw)
          val afterClose = closeStep(afterRaw, () => close())
          (primary, afterClose) match {
            case (None, Some(err)) => throw err
            case _                 => ()
          }
        }
      } finally {
        stateLock.synchronized {
          reading.set(false)
          if (closed) prefetched = None
        }
      }
    }
  }

  private def closeStep(
      primary: Option[Throwable],
      action: () => Unit
  ): Option[Throwable] =
    try {
      action()
      primary
    } catch {
      case c: Throwable =>
        primary match {
          case Some(err) =>
            err.addSuppressed(c)
            primary
          case None =>
            Some(c)
        }
    }

  /** The cumulative overflow count. A `Delivery.Gap` read by [[read]] says
    * where it sits.
    */
  def droppedCount: Long = sub.droppedCount()

  /** The cumulative unescaped payload bytes discarded due to overflow. */
  def droppedBytes: Long = sub.droppedBytes()

  /** The unescaped payload bytes currently retained in the queue. */
  def retainedBytes: Long = sub.retainedBytes()

  /** Reports whether the underlying subscription has closed. */
  def isClosed: Boolean = sub.isClosed()

  /** The first recorded terminal classification, or `None` while still open. */
  def termination: Option[Termination] =
    sub.termination().toScala.map(Termination.wrap)

  /** Closes the underlying subscription and refuses further polls. Clears any
    * buffered delivery when no `read` is active; an element already returned by
    * `hasNext` inside an active `read` remains readable by its matching
    * `next()`.
    */
  def close(): Unit = {
    stateLock.synchronized {
      closed = true
      if (!reading.get()) prefetched = None
    }
    closeSub()
  }
}

object Observation {

  private final class RawStream[T](
      val close: () => Unit,
      val forEach: (Delivery[T] => Unit) => Unit
  )

  /** Strict equality for observations (reference identity). */
  given [T]: CanEqual[Observation[T], Observation[T]] = CanEqual.derived

  /** Low-level escape hatch wrapping a raw Java
    * [[io.github.libtmux.control.EventSubscription EventSubscription]]. Prefer
    * `ControlClient.subscribeOutput` or `ControlClient.subscribeEvents` for
    * Scala-wrapped deliveries.
    */
  def apply[T](sub: EventSubscription[T]): Observation[T] =
    new Observation(
      sub,
      timeout => sub.next(timeout.toJava).toScala.map(Delivery.wrap),
      () => {
        val steps = sub.stream()
        new RawStream(
          () => steps.close(),
          emit => steps.forEach(step => emit(Delivery.wrap(step)))
        )
      },
      () => sub.close()
    )

  private[streaming] def withRawStream[T](
      sub: EventSubscription[T],
      onCloseRaw: () => Unit
  ): Observation[T] =
    withRawStream(sub, onCloseRaw, () => sub.close())

  private[streaming] def withRawStream[T](
      sub: EventSubscription[T],
      onCloseRaw: () => Unit,
      onCloseSub: () => Unit
  ): Observation[T] =
    withRawStream(sub, onCloseRaw, onCloseSub, _ => ())

  private[streaming] def withRawStream[T](
      sub: EventSubscription[T],
      onCloseRaw: () => Unit,
      onCloseSub: () => Unit,
      onForEach: (Delivery[T] => Unit) => Unit
  ): Observation[T] =
    new Observation(
      sub,
      timeout => sub.next(timeout.toJava).toScala.map(Delivery.wrap),
      () => new RawStream(onCloseRaw, onForEach),
      onCloseSub
    )

  private[scaladsl] def mapped[J, T](
      sub: EventSubscription[J],
      wrap: J => T
  ): Observation[T] = {
    val poll: FiniteDuration => Option[Delivery[T]] = timeout =>
      sub.next(timeout.toJava).toScala.map(Delivery.wrapMapped(_, wrap))
    new Observation(
      sub,
      poll,
      () => {
        val steps = sub.stream()
        new RawStream(
          () => steps.close(),
          emit => steps.forEach(step => emit(Delivery.wrapMapped(step, wrap)))
        )
      },
      () => sub.close()
    )
  }

  extension [A](steps: Iterator[Delivery[A]]) {

    /** Drops gap markers and yields only retained events. */
    def values: Iterator[A] =
      steps.collect { case Delivery.Event(value) => value }

    /** Yields retained events and throws
      * [[io.github.libtmux.scaladsl.ObservationGapException ObservationGapException]]
      * on the first gap.
      */
    def failOnGap: Iterator[A] =
      steps.map(_.kept)
  }

  extension (steps: Iterator[Delivery[PaneOutput]]) {

    /** Incrementally decodes UTF-8 bytes per pane across chunk boundaries using
      * a fresh [[PaneOutputDecoder]], emitting `(PaneId, String)` pairs for
      * non-empty decoded chunks, calling `reset()` on each [[Delivery.Gap]]
      * (and forwarding the gap), and flushing any remaining partial bytes via
      * `finish()` when `steps` terminates normally.
      *
      * Because `Observation.read(pollTimeout)` ends its iterator on an idle
      * poll timeout without closing the subscription, calling `decodeUtf8`
      * inside `read` flushes trailing partial UTF-8 bytes on that timeout. To
      * preserve incomplete sequences across timed `read` polls, reuse a single
      * [[PaneOutputDecoder]] directly (or use Ox `Flows` or FS2 `Observation`).
      *
      * @param maxTrackedPanes
      *   maximum number of panes with buffered partial UTF-8 bytes
      * @throws java.lang.IllegalArgumentException
      *   if `maxTrackedPanes <= 0`
      */
    def decodeUtf8(
        maxTrackedPanes: Int = 64
    ): Iterator[Delivery[(PaneId, String)]] = {
      require(maxTrackedPanes > 0, "maxTrackedPanes must be positive")
      val decoder = PaneOutputDecoder(maxTrackedPanes)
      new Iterator[Delivery[(PaneId, String)]] {
        private var finished = false
        private var pending: Iterator[Delivery[(PaneId, String)]] =
          Iterator.empty
        private var nextItem: Option[Delivery[(PaneId, String)]] = None

        private def advance(): Boolean = {
          var exhausted = false
          while (nextItem.isEmpty && !exhausted) {
            if (pending.hasNext) {
              nextItem = Some(pending.next())
            } else if (steps.hasNext) {
              steps.next() match {
                case Delivery.Gap(missed) =>
                  decoder.reset()
                  nextItem = Some(Delivery.Gap(missed))
                case Delivery.Event(chunk) =>
                  val text = decoder.decode(chunk)
                  if (text.nonEmpty)
                    nextItem = Some(Delivery.Event((chunk.pane, text)))
              }
            } else if (!finished) {
              finished = true
              val remaining = decoder.finish()
              if (remaining.nonEmpty) {
                pending = remaining.iterator.map(pair => Delivery.Event(pair))
              } else {
                exhausted = true
              }
            } else {
              exhausted = true
            }
          }
          nextItem.isDefined
        }

        override def hasNext: Boolean = advance()

        override def next(): Delivery[(PaneId, String)] = {
          if (!advance())
            throw new NoSuchElementException("next on empty iterator")
          nextItem match {
            case Some(out) =>
              nextItem = None
              out
            case None =>
              throw new NoSuchElementException("next on empty iterator")
          }
        }
      }
    }
  }
}

export Observation.{decodeUtf8, failOnGap, values}
