package io.github.libtmux.scaladsl.catseffect

import cats.{Hash, Show}
import cats.effect.{Async, Resource}
import io.github.libtmux.control.{
  ControlClient as JavaControlClient,
  ControlEvent as JavaControlEvent,
  PaneOutput as JavaPaneOutput
}
import io.github.libtmux.exception.ServerClosedException
import io.github.libtmux.scaladsl as direct
import io.github.libtmux.scaladsl.{
  ControlEvent,
  ControlReply,
  PaneId,
  PaneOutput,
  SessionId,
  WindowId
}
import io.github.libtmux.transport.DispatchOutcome as JavaDispatchOutcome
import java.util.concurrent.atomic.AtomicBoolean
import scala.annotation.targetName
import scala.concurrent.duration.*
import scala.jdk.CollectionConverters.*
import scala.jdk.DurationConverters.*

/** Owns an attached Java control client. Canceling one call interrupts only its
  * caller. A deadline after dispatch or releasing this resource can end the
  * attachment and its queued requests and observations. Use separate
  * attachments when those lifetimes must be independent.
  */
final class ControlClient[F[_]] private[catseffect] (
    private[catseffect] val underlying: JavaControlClient,
    private val closed: AtomicBoolean,
    private val execution: Execution[F]
)(using F: Async[F]) {

  /** The Java control client this wraps: the one escape hatch. */
  def asJava: JavaControlClient = underlying

  override def equals(other: Any): Boolean = other match {
    case that: ControlClient[?] => underlying.equals(that.underlying)
    case _                      => false
  }
  override def hashCode(): Int = underlying.hashCode()
  override def toString: String = underlying.toString

  /** Reads one raw reply without claiming deferred command completion.
    * Cancellation does not prove that tmux rolled back a dispatched command.
    * The timeout starts after Scala admission; an effect timeout can bound the
    * whole call.
    *
    * @throws java.lang.IllegalArgumentException
    *   raised in `F` — if `argv` is empty
    * @throws io.github.libtmux.exception.ServerClosedException
    *   raised in `F` — if this control client scope is closed
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if control dispatch fails or times out
    */
  @targetName("sendSeq")
  def send(
      argv: Seq[String],
      timeout: FiniteDuration = 30.seconds
  ): F[ControlReply] = {
    val command = argv.toVector
    F.flatMap(F.delay {
      requireOpen()
      require(command.nonEmpty, "argv must not be empty")
    }) { _ =>
      execution {
        requireOpen()
        ControlReply.wrap(underlying.send(command.asJava, timeout.toJava))
      }
    }
  }

  /** Reads one raw reply for a command name and arguments.
    *
    * @throws io.github.libtmux.exception.ServerClosedException
    *   raised in `F` — if this control client scope is closed
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if control dispatch fails or times out
    */
  def send(command: String, arguments: String*): F[ControlReply] =
    send(command +: arguments)

  /** Reads one raw reply for a command name and arguments, bounded by
    * `timeout`. `timeout` precedes `command` because Scala requires varargs in
    * final position.
    *
    * @throws io.github.libtmux.exception.ServerClosedException
    *   raised in `F` — if this control client scope is closed
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if control dispatch fails or times out
    */
  def send(
      timeout: FiniteDuration,
      command: String,
      arguments: String*
  ): F[ControlReply] =
    send(command +: arguments, timeout)

  /** Whether this attachment's process is still running. Reads local client
    * state without consuming an `Execution` permit, and remains readable after
    * resource finalization.
    */
  def isAlive: F[Boolean] = F.delay(underlying.isAlive())

  /** Error text from this control process, at most 4096 bytes. Reads local
    * client state without consuming an `Execution` permit, and remains readable
    * after resource finalization.
    */
  def standardError: F[String] = F.delay(underlying.standardError())

  /** Whether `standardError` stopped before the process finished writing. Reads
    * local client state without consuming an `Execution` permit, and remains
    * readable after resource finalization.
    */
  def standardErrorTruncated: F[Boolean] =
    F.delay(underlying.standardErrorTruncated())

  /** Asks tmux to report `format` when it changes. A target that does not name
    * a pane or window watches the attached session.
    *
    * @throws io.github.libtmux.exception.ServerClosedException
    *   raised in `F` — if this control client scope is closed
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if control dispatch fails or times out
    */
  def watch(name: String, target: String, format: String): F[ControlReply] =
    F.flatMap(F.delay(requireOpen())) { _ =>
      execution {
        requireOpen()
        ControlReply.wrap(underlying.watch(name, target, format))
      }
    }

  /** Asks tmux to report `format` when it changes on the given typed pane,
    * window, or session target.
    *
    * @throws io.github.libtmux.exception.ServerClosedException
    *   raised in `F` — if this control client scope is closed
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if control dispatch fails or times out
    */
  @targetName("watchTarget")
  def watch(
      name: String,
      target: PaneId | WindowId | SessionId,
      format: String
  ): F[ControlReply] =
    watch(name, PaneId.formatWatchTarget(target), format)

  /** Removes a watch registered under `name`.
    *
    * @throws io.github.libtmux.exception.ServerClosedException
    *   raised in `F` — if this control client scope is closed
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if control dispatch fails or times out
    */
  def unwatch(name: String): F[ControlReply] =
    F.flatMap(F.delay(requireOpen())) { _ =>
      execution {
        requireOpen()
        ControlReply.wrap(underlying.unwatch(name))
      }
    }

  /** Registers output before the returned resource body runs.
    *
    * `PaneOutput.data` is decoded per pane, while `PaneOutput.bytes` keeps the
    * raw wire bytes (and [[PaneOutputDecoder]] decodes [[PaneOutput]]
    * incrementally across chunks). The default queued payload limit is 16 MiB.
    *
    * @throws java.lang.IllegalArgumentException
    *   raised in `F` — if `capacity < 1`
    * @throws io.github.libtmux.exception.ServerClosedException
    *   raised in `F` — if this control client scope is closed
    */
  def subscribeOutput(capacity: Int): Resource[F, Observation[F, PaneOutput]] =
    Observation.mapped[F, JavaPaneOutput, PaneOutput](
      {
        requireOpen()
        underlying.subscribeOutput(capacity)
      },
      closed,
      PaneOutput.wrap
    )

  /** As `subscribeOutput`, also bounding queued unescaped payload at `maxBytes`
    * bytes.
    *
    * @throws java.lang.IllegalArgumentException
    *   raised in `F` — if `capacity < 1` or `maxBytes < 1`
    * @throws io.github.libtmux.exception.ServerClosedException
    *   raised in `F` — if this control client scope is closed
    */
  def subscribeOutput(
      capacity: Int,
      maxBytes: Long
  ): Resource[F, Observation[F, PaneOutput]] =
    Observation.mapped[F, JavaPaneOutput, PaneOutput](
      {
        requireOpen()
        underlying.subscribeOutput(capacity, maxBytes)
      },
      closed,
      PaneOutput.wrap
    )

  /** Registers typed notifications, including unknown event kinds.
    *
    * @throws java.lang.IllegalArgumentException
    *   raised in `F` — if `capacity < 1`
    * @throws io.github.libtmux.exception.ServerClosedException
    *   raised in `F` — if this control client scope is closed
    */
  def subscribeEvents(
      capacity: Int
  ): Resource[F, Observation[F, ControlEvent]] =
    Observation.mapped[F, JavaControlEvent, ControlEvent](
      {
        requireOpen()
        underlying.subscribeEvents(capacity)
      },
      closed,
      ControlEvent.wrap
    )

  private def requireOpen(): Unit =
    if (closed.get())
      throw new ServerClosedException(
        "Scala control scope is closed",
        JavaDispatchOutcome.NOT_DISPATCHED
      )

  private[catseffect] def markClosed: F[Unit] = F.delay(closed.set(true))
}

object ControlClient {

  given [F[_]]: CanEqual[ControlClient[F], ControlClient[F]] = CanEqual.derived

  given [F[_]]: (Hash[ControlClient[F]] & Show[ControlClient[F]]) =
    Instances.derived

  /** Attaches lazily to whatever server now answers this endpoint, without an
    * incarnation guard; prefer attaching a captured session. Bounds
    * simultaneous calls. Release stops their owned work before detaching the
    * client and preserves the tmux daemon.
    *
    * @throws java.lang.IllegalArgumentException
    *   raised in `F` — if `maxConcurrentCalls < 1`
    * @throws io.github.libtmux.exception.UnsupportedFeatureException
    *   raised in `F` — if tmux does not support managed control mode (3.7+)
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if control attach fails or times out
    */
  def attachUnfenced[F[_]: Async](
      config: direct.ServerConfig,
      session: SessionId,
      timeout: FiniteDuration = 30.seconds,
      maxConcurrentCalls: Int = 4
  ): Resource[F, ControlClient[F]] =
    owned(
      maxConcurrentCalls,
      Async[F].interruptible(
        JavaControlClient.attachUnfenced(
          config.asJava,
          session.asJava,
          timeout.toJava
        )
      )
    )

  /** Attaches to the process the captured session named. Acquiring the client
    * runs under `session.server`'s `Execution` (respecting its permit bound and
    * closed state); once acquired, the returned client owns an independent
    * `Execution` bounded by `maxConcurrentCalls` and its own lifecycle.
    *
    * @throws java.lang.IllegalArgumentException
    *   raised in `F` — if `maxConcurrentCalls < 1`
    * @throws io.github.libtmux.exception.ServerClosedException
    *   raised in `F` — if `session.server` is closed
    * @throws io.github.libtmux.exception.UnsupportedFeatureException
    *   raised in `F` — if tmux does not support managed control mode (3.7+)
    * @throws io.github.libtmux.exception.TargetGoneException
    *   raised in `F` — if `session` or its server is gone
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if control attach fails or times out
    */
  def attach[F[_]](
      session: Session[F],
      timeout: FiniteDuration = 30.seconds,
      maxConcurrentCalls: Int = 4
  ): Resource[F, ControlClient[F]] =
    session.server.control(session, timeout, maxConcurrentCalls)

  /** Attaches to the process the captured session named.
    *
    * @throws io.github.libtmux.exception.UnsupportedFeatureException
    *   raised in `F` — if tmux does not support managed control mode (3.7+)
    * @throws io.github.libtmux.exception.TargetGoneException
    *   raised in `F` — if `session` or its server is gone
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if control attach fails or times out
    */
  def attach[F[_]: Async](
      session: direct.Session
  ): Resource[F, ControlClient[F]] =
    attach(session, 30.seconds, 4)

  /** Attaches to the process the captured session named, bounded by `timeout`.
    *
    * @throws io.github.libtmux.exception.UnsupportedFeatureException
    *   raised in `F` — if tmux does not support managed control mode (3.7+)
    * @throws io.github.libtmux.exception.TargetGoneException
    *   raised in `F` — if `session` or its server is gone
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if control attach fails or times out
    */
  def attach[F[_]: Async](
      session: direct.Session,
      timeout: FiniteDuration
  ): Resource[F, ControlClient[F]] =
    attach(session, timeout, 4)

  /** Attaches to the process the captured session named, bounded by `timeout`
    * and `maxConcurrentCalls`.
    *
    * @throws java.lang.IllegalArgumentException
    *   raised in `F` — if `maxConcurrentCalls < 1`
    * @throws io.github.libtmux.exception.UnsupportedFeatureException
    *   raised in `F` — if tmux does not support managed control mode (3.7+)
    * @throws io.github.libtmux.exception.TargetGoneException
    *   raised in `F` — if `session` or its server is gone
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if control attach fails or times out
    */
  def attach[F[_]: Async](
      session: direct.Session,
      timeout: FiniteDuration,
      maxConcurrentCalls: Int
  ): Resource[F, ControlClient[F]] =
    owned(
      maxConcurrentCalls,
      Async[F].interruptible(
        session.asJava.server().control(session.asJava, timeout.toJava)
      )
    )

  private[catseffect] def owned[F[_]: Async](
      maxConcurrentCalls: Int,
      open: F[JavaControlClient]
  ): Resource[F, ControlClient[F]] = {
    val F = Async[F]
    for {
      // Checked before `open` so an invalid capacity never attaches a client.
      _ <- Execution.validateCapacity(maxConcurrentCalls)
      closed <- Resource.eval(F.delay(new AtomicBoolean(false)))
      underlying <- Resource.make(open)(client => F.blocking(client.close()))
      execution <- Execution.resource[F](maxConcurrentCalls)
      control <- Resource.make(
        F.pure(new ControlClient[F](underlying, closed, execution))
      )(_.markClosed)
    } yield control
  }
}
