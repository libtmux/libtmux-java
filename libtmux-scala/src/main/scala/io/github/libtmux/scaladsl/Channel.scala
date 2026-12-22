package io.github.libtmux.scaladsl

import io.github.libtmux.Channel as JavaChannel
import scala.concurrent.duration.FiniteDuration
import scala.jdk.DurationConverters.*

/** One of tmux's wait-for channels, opaque over the Java channel. */
opaque type Channel = JavaChannel

object Channel {

  private[scaladsl] def wrap(java: JavaChannel): Channel = java

  given CanEqual[Channel, Channel] = CanEqual.derived

  extension (self: Channel) {

    /** The underlying Java wait-for channel. */
    def asJava: JavaChannel = self

    /** The name this channel is known by on its server. */
    def name: String = self.asJava.name()

    /** Signals this channel, waking any waiter on it. */
    def signal(): Unit = self.asJava.signal()

    /** Waits until this channel is signalled or `timeout` elapses.
      *
      * @throws java.lang.InterruptedException
      *   if the calling thread is interrupted while waiting
      * @throws io.github.libtmux.exception.LibTmuxException
      *   if tmux fails while waiting
      */
    def await(timeout: FiniteDuration): WakeReason =
      WakeReason.wrap(self.asJava.await(timeout.toJava))

    /** Waits while preserving process capacity for a call through this server
      * that signals it.
      *
      * @throws io.github.libtmux.exception.DispatchException
      *   if the wait could not be dispatched
      * @throws java.lang.InterruptedException
      *   if the calling thread is interrupted while waiting
      * @throws io.github.libtmux.exception.LibTmuxException
      *   if tmux fails while waiting
      */
    def awaitReservingCapacity(timeout: FiniteDuration): WakeReason =
      WakeReason.wrap(self.asJava.awaitReservingCapacity(timeout.toJava))

    /** Consumes a signal already waiting, so a stale one cannot satisfy a later
      * wait.
      *
      * On tmux 3.3a, a timed-out `wait-for` client can leave a dead waiter
      * queued that absorbs the next signal; avoid calling `drain()` before
      * reusing the same channel for a subsequent `signal()`/`await()` on 3.3a.
      *
      * @return
      *   whether a signal was there to consume
      * @throws java.lang.InterruptedException
      *   if the calling thread is interrupted while waiting
      * @throws io.github.libtmux.exception.LibTmuxException
      *   if tmux fails while draining
      */
    def drain(): Boolean = self.asJava.drain()
  }
}
