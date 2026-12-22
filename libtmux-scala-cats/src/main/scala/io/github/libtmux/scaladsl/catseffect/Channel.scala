package io.github.libtmux.scaladsl.catseffect

import cats.{Hash, Show}
import io.github.libtmux.Channel as JavaChannel
import io.github.libtmux.scaladsl.WakeReason
import scala.concurrent.duration.FiniteDuration
import scala.jdk.DurationConverters.*

/** One of tmux's wait-for channels. `signal` is a real dispatch (tmux's own
  * `wait-for -S`), routed through `Execution#apply` like any other mutation;
  * `await` reserves shared-wait capacity through `Execution.waiting` so the
  * caller waiting and the caller releasing it can share a bounded transport.
  */
final class Channel[F[_]] private[catseffect] (
    private[catseffect] val underlying: JavaChannel,
    private val execution: Execution[F]
) {

  /** The Java channel this wraps: the one escape hatch, as on every handle. */
  def asJava: JavaChannel = underlying

  /** The name this channel is known by on its server. */
  def name: String = underlying.name()

  /** Signals this wait-for channel (`wait-for -S`) via ordinary admission.
    *
    * @throws io.github.libtmux.exception.ServerClosedException
    *   raised in `F` — if this server scope is closed
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if tmux fails while signalling
    */
  def signal: F[Unit] = execution(underlying.signal())

  /** Waits up to `timeout` for a signal on this channel. Delegates to Java's
    * `awaitReservingCapacity` via `Execution.waiting` so the waiter and its
    * release can share a bounded transport.
    *
    * @throws io.github.libtmux.exception.DispatchException
    *   raised in `F` — if the wait could not be dispatched
    * @throws io.github.libtmux.exception.ServerClosedException
    *   raised in `F` — if this server scope is closed
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if tmux fails while waiting
    */
  def await(timeout: FiniteDuration): F[WakeReason] =
    execution.waiting(
      WakeReason.wrap(underlying.awaitReservingCapacity(timeout.toJava))
    )

  /** Consumes a signal already waiting, so a stale one cannot satisfy a later
    * wait, routed through `Execution.waiting`.
    *
    * On tmux 3.3a, a timed-out `wait-for` client can leave a dead waiter queued
    * that absorbs the next signal; avoid calling `drain` before reusing the
    * same channel for a subsequent `signal`/`await` on 3.3a.
    *
    * @return
    *   whether a signal was there to consume
    * @throws io.github.libtmux.exception.ServerClosedException
    *   raised in `F` — if this server scope is closed
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if tmux fails while draining
    */
  def drain: F[Boolean] = execution.waiting(underlying.drain())

  override def equals(other: Any): Boolean = other match {
    case that: Channel[?] => underlying.equals(that.underlying)
    case _                => false
  }
  override def hashCode(): Int = underlying.hashCode()
  override def toString: String = underlying.toString
}

object Channel {
  given [F[_]]: CanEqual[Channel[F], Channel[F]] = CanEqual.derived

  given [F[_]]: (Hash[Channel[F]] & Show[Channel[F]]) = Instances.derived
}
