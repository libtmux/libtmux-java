package io.github.libtmux.scaladsl.cats

import _root_.cats.effect.{Async, Resource}
import _root_.cats.syntax.all._
import fs2.Stream
import io.github.libtmux.control.{Delivery, EventSubscription}
import java.util.concurrent.atomic.AtomicBoolean
import scala.jdk.OptionConverters._

/** Pulls a bounded Java subscription with one active stream consumer. A full
  * buffer yields a `Delivery.Gap` in this stream before the events that remain.
  * FS2 demand does not provide tmux backpressure. A subscription does not
  * reconnect: attach again and read a snapshot.
  *
  * The stream itself suspends the *fiber*, not a platform thread, while idle:
  * [[io.github.libtmux.control.EventSubscription EventSubscription]] is already
  * single-consumer by construction at the Java layer, with a non-blocking
  * [[io.github.libtmux.control.EventSubscription#poll poll]] plus a one-shot
  * [[io.github.libtmux.control.EventSubscription#onReady onReady]] wakeup. Each
  * wait polls first — if something is already buffered, nothing suspends at all
  * — and only then arms `onReady`, disarming it with
  * [[io.github.libtmux.control.EventSubscription#clearReady clearReady]] if the
  * fiber is cancelled first. No `ExecutionContext` sized for blocking stream
  * reads is needed, because no read here ever blocks a thread.
  */
final class Observation[F[_], A] private[cats] (
    private[scaladsl] val underlying: EventSubscription[A],
    private val ownerClosed: AtomicBoolean
)(implicit F: Async[F]) {
  private val closed = new AtomicBoolean(false)
  private val reading = new AtomicBoolean(false)

  /** Waits for the fiber that owns [[stream]] to be woken, without blocking any
    * thread while idle. A cancelled wait disarms its own registration, so it
    * never fires after the fiber that was waiting on it is gone.
    */
  private val ready: F[Unit] = F.async[Unit] { wake =>
    F.delay {
      underlying.onReady(() => wake(Right(())))
      Some(F.delay(underlying.clearReady()))
    }
  }

  private def pull: F[Option[Delivery[A]]] =
    F.delay(underlying.poll()).flatMap { next =>
      if (next.isPresent) F.pure(Some(next.get))
      else if (!underlying.isClosed) ready >> pull
      else
        underlying.termination().toScala match {
          case Some(term) if term.cause().isPresent =>
            F.raiseError(term.cause().get())
          case Some(_) if closed.get() || ownerClosed.get() =>
            F.pure(None)
          case Some(term) =>
            val reason = term.reason()
            if (
              (reason eq EventSubscription.EndReason.CLOSED) ||
              (reason eq EventSubscription.EndReason.COMPLETED)
            ) F.pure(None)
            else F.raiseError(new Observation.UnknownCause(reason))
          case None if closed.get() || ownerClosed.get() =>
            F.pure(None)
          case None =>
            underlying.cause().toScala match {
              case Some(cause) => F.raiseError(cause)
              case None        => F.raiseError(new Observation.UnknownCause())
            }
        }
    }

  /** Reads on `F`'s own fiber scheduler. Cancelling the stream releases its
    * consumer slot and disarms any pending wakeup; releasing the observation
    * discards its buffered events. Deliberate closure ends the stream. A client
    * that ended the subscription fails it with that cause.
    */
  def stream: Stream[F, Delivery[A]] =
    Stream
      .bracket(F.delay {
        if (!reading.compareAndSet(false, true))
          throw new IllegalStateException(
            "an observation already has an active consumer"
          )
      })(_ => F.delay(reading.set(false)))
      .flatMap(_ => Stream.repeatEval(pull).unNoneTerminate)

  /** The cumulative overflow count. A `Delivery.Gap` in [[stream]] says where
    * it sits.
    */
  def droppedCount: F[Long] = F.delay(underlying.droppedCount())

  /** Reports subscription closure, including after resource finalization. */
  def isClosed: F[Boolean] = F.delay(underlying.isClosed())

  /** The first recorded terminal classification, or `None` while still open. */
  def termination: F[Option[EventSubscription.Termination]] =
    F.delay(underlying.termination().toScala)

  private[cats] def close: F[Unit] =
    F.delay(closed.set(true)) *> F.interruptible(underlying.close())
}

object Observation {

  /** The value inside an event delivery, and none for a gap. */
  def value[A](delivery: Delivery[A]): Option[A] = delivery match {
    case item: Delivery.Event[?] => Some(item.value().asInstanceOf[A])
    case _: Delivery.Gap[?]      => None
  }

  /** The event a strict reader kept. A gap fails the read. */
  def kept[A](delivery: Delivery[A]): A = delivery match {
    case item: Delivery.Event[?] => item.value().asInstanceOf[A]
    case gap: Delivery.Gap[?]    =>
      throw new IllegalStateException("lost " + gap.missed())
  }

  /** Java ended the subscription without a deliberate Scala close or cause. */
  final class UnknownCause private[cats] (
      val reason: EventSubscription.EndReason =
        EventSubscription.EndReason.UNKNOWN
  ) extends IllegalStateException(
        "control observation ended without a deliberate Scala close (reason: " +
          reason + ")"
      )

  private[cats] def resource[F[_]: Async, A](
      acquire: => EventSubscription[A],
      ownerClosed: AtomicBoolean
  ): Resource[F, Observation[F, A]] =
    Resource.make(Async[F].delay(new Observation[F, A](acquire, ownerClosed)))(
      _.close
    )
}
