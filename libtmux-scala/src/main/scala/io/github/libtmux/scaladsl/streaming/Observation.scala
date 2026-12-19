package io.github.libtmux.scaladsl.streaming

import io.github.libtmux.control.{Delivery, EventSubscription}
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean
import scala.jdk.OptionConverters._

/** A single-consumer guard over one Java subscription, for direct-style
  * reading.
  *
  * `EventSubscription` is already single-consumer by construction at the Java
  * layer — a second concurrent read is refused — but that guard is scoped to
  * one call; nothing stopped two direct `Iterator`s built from the same
  * subscription from interleaving reads across calls. This adds the same
  * scoped-CAS discipline the Cats module's own `Observation` already had, so a
  * `read` call is the unit of exclusive ownership here too, released when it
  * returns so a later sequential `read` stays legal.
  */
final class Observation[T] private (private val sub: EventSubscription[T])
    extends AutoCloseable {

  private val reading = new AtomicBoolean(false)
  private val closed = new AtomicBoolean(false)
  @volatile private var prefetched: Option[Delivery[T]] = None

  /** Runs `use` over every step waiting or arriving within `pollTimeout` per
    * poll, until the subscription closes or a poll times out without a new
    * delivery. Rejects a second, overlapping `read` on this observation, and
    * invalidates the supplied iterator once `use` returns.
    *
    * @throws java.lang.IllegalStateException
    *   if another `read` on this observation is already in progress, or if the
    *   iterator is used after `use` returns
    */
  def read[A](pollTimeout: Duration)(use: Iterator[Delivery[T]] => A): A = {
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
        if (closed.get()) {
          ended = true
          false
        } else if (prefetched.isDefined) true
        else if (ended) false
        else {
          val nextStep = sub.next(pollTimeout).toScala
          nextStep match {
            case some @ Some(_) =>
              if (closed.get()) {
                ended = true
                false
              } else {
                prefetched = some
                true
              }
            case None =>
              ended = true
              false
          }
        }
      }

      override def next(): Delivery[T] = {
        requireActive()
        if (!hasNext) throw new NoSuchElementException("observation ended")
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
    try use(iterator)
    finally {
      active.set(false)
      reading.set(false)
    }
  }

  /** The cumulative overflow count. A `Delivery.Gap` read by [[read]] says
    * where it sits.
    */
  def droppedCount: Long = sub.droppedCount()

  /** Reports whether the underlying subscription has closed. */
  def isClosed: Boolean = sub.isClosed()

  /** The first recorded terminal classification, or `None` while still open. */
  def termination: Option[EventSubscription.Termination] =
    sub.termination().toScala

  def close(): Unit = {
    closed.set(true)
    prefetched = None
    sub.close()
  }
}

object Observation {
  def apply[T](sub: EventSubscription[T]): Observation[T] = new Observation(sub)
}
