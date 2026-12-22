package io.github.libtmux.scaladsl.catseffect

import cats.{Hash, Show}
import cats.effect.{Async, Deferred, Outcome, Resource}
import cats.effect.syntax.all.*
import cats.syntax.all.*
import fs2.Stream
import fs2.concurrent.{Signal, SignallingRef}
import io.github.libtmux.scaladsl as direct
import io.github.libtmux.scaladsl.live.{LiveView as DirectLiveView}
import io.github.libtmux.snapshot.ServerMirror as JavaServerMirror
import scala.concurrent.duration.FiniteDuration
import scala.jdk.DurationConverters.*
import scala.jdk.OptionConverters.*

/** Observe a tmux server through a continuously updated [[signal]].
  *
  * [[LiveView.attach]] returns a `Resource` that closes the Java
  * [[io.github.libtmux.snapshot.ServerMirror ServerMirror]] when released.
  * Waiting for changes uses [[io.github.libtmux.snapshot.ServerMirror#onNewer]]
  * and suspends the fiber without parking a platform thread while idle. Read
  * [[cause]] to distinguish a quiet server from a stopped listener.
  */
final class LiveView[F[_]] private (
    private val underlying: JavaServerMirror,
    private val owner: Server[F],
    val signal: Signal[F, DirectLiveView.View],
    private val outcomeD: Deferred[F, Either[Throwable, Unit]]
)(using F: Async[F]) {

  /** The underlying Java server mirror: the one escape hatch. */
  def asJava: JavaServerMirror = underlying

  override def equals(other: Any): Boolean = other match {
    case that: LiveView[?] => underlying.equals(that.underlying)
    case _                 => false
  }
  override def hashCode(): Int = underlying.hashCode()
  override def toString: String = underlying.toString

  /** Reports whether the listener has ended. Never blocks. */
  def isEnded: F[Boolean] =
    outcomeD.tryGet.map(_.isDefined)

  /** The latest published view. Never blocks. */
  def current: F[DirectLiveView.View] = signal.get

  /** `None` while still live; `Some(cause)` once the listener has died. Never
    * blocks.
    */
  def cause: F[Option[Throwable]] =
    outcomeD.tryGet.map(_.flatMap(_.left.toOption))

  /** The latest published epoch paired with its authenticated capture, with
    * handles scoped to the owning [[Server]]. Never blocks; handles inside the
    * returned capture stay valid while the owning [[Server]] scope stays open
    * (for `attach(direct.Session, ...)`, until this `LiveView` resource
    * releases) and fail with
    * [[io.github.libtmux.exception.ServerClosedException]] afterward.
    */
  def currentCapture: F[LiveView.Capture[F]] =
    F.delay {
      val c = underlying.currentCapture()
      LiveView.Capture(c.epoch(), new CapturedServer(c.capture(), owner))
    }

  /** Streams published views from [[signal]], terminating cleanly if the
    * listener closes or failing with its cause if the listener dies. Because
    * `SignallingRef.discrete.interruptWhen` observes updates and termination
    * asynchronously, a clean shutdown can coalesce or stop just before a final
    * published view. Streams emit lightweight `View` snapshots; call
    * [[currentCapture]] when authenticated handles are needed.
    */
  def updates: Stream[F, DirectLiveView.View] =
    signal.discrete.interruptWhen(outcomeD.get)

  /** Streams published views with `epoch` strictly greater than `epoch`,
    * matching `direct.live.LiveView.snapshotsAfter` and
    * `oxdirect.Flows.liveViewAfter`. Terminates cleanly if the listener closes
    * or fails with its cause if the listener dies. Streams emit lightweight
    * `View` snapshots; call [[currentCapture]] when authenticated handles are
    * needed.
    */
  def updatesAfter(epoch: Long): Stream[F, DirectLiveView.View] =
    signal.discrete.filter(_.epoch > epoch).interruptWhen(outcomeD.get)
}

object LiveView {

  export DirectLiveView.View

  /** One published epoch paired with its authenticated capture scoped to the
    * owning [[Server]].
    */
  final case class Capture[F[_]](epoch: Long, capture: CapturedServer[F])

  object Capture {
    given [F[_]]: CanEqual[Capture[F], Capture[F]] = CanEqual.derived

    given [F[_]]: (Hash[Capture[F]] & Show[Capture[F]]) = Instances.derived
  }

  given [F[_]]: CanEqual[LiveView[F], LiveView[F]] = CanEqual.derived

  /** Cats `Hash` and `Show` delegating to the underlying Java mirror. */
  given [F[_]]: (Hash[LiveView[F]] & Show[LiveView[F]]) = Instances.derived

  /** Listens through a control client attached to `anchor`, routing attach
    * through its server's `Execution` and rebuilding on every announcement. A
    * session that later disappears is `ServerMirror`'s own
    * reconnect-or-`TargetGoneException` policy, surfaced through
    * [[LiveView#cause]] like any other cause.
    *
    * @throws io.github.libtmux.exception.ServerClosedException
    *   raised in `F` — if the server scope is closed
    * @throws io.github.libtmux.exception.UnsupportedFeatureException
    *   raised in `F` — if tmux does not support managed control mode (3.7+)
    * @throws io.github.libtmux.exception.TargetGoneException
    *   raised in `F` — if `anchor` or its server is gone
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if control attach fails or times out
    */
  def attach[F[_]: Async](
      anchor: Session[F]
  ): Resource[F, LiveView[F]] =
    open(
      anchor.server,
      anchor.server.execution(JavaServerMirror.open(anchor.underlying.asJava))
    )

  /** As `attach(anchor)` for `Session[F]`, also rebuilding when nothing has
    * been announced for `refreshEvery`.
    *
    * @throws io.github.libtmux.exception.ServerClosedException
    *   raised in `F` — if the server scope is closed
    * @throws io.github.libtmux.exception.UnsupportedFeatureException
    *   raised in `F` — if tmux does not support managed control mode (3.7+)
    * @throws io.github.libtmux.exception.TargetGoneException
    *   raised in `F` — if `anchor` or its server is gone
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if control attach fails or times out
    */
  def attach[F[_]: Async](
      anchor: Session[F],
      refreshEvery: FiniteDuration
  ): Resource[F, LiveView[F]] =
    open(
      anchor.server,
      anchor.server.execution(
        JavaServerMirror.open(anchor.underlying.asJava, refreshEvery.toJava)
      )
    )

  /** As `attach(anchor, refreshEvery)` for `Session[F]`, bounding each
    * control-client attach attempt by `attachTimeout`.
    *
    * @throws io.github.libtmux.exception.ServerClosedException
    *   raised in `F` — if the server scope is closed
    * @throws io.github.libtmux.exception.UnsupportedFeatureException
    *   raised in `F` — if tmux does not support managed control mode (3.7+)
    * @throws io.github.libtmux.exception.TargetGoneException
    *   raised in `F` — if `anchor` or its server is gone
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if control attach fails or times out
    */
  def attach[F[_]: Async](
      anchor: Session[F],
      attachTimeout: FiniteDuration,
      refreshEvery: FiniteDuration
  ): Resource[F, LiveView[F]] =
    open(
      anchor.server,
      anchor.server.execution(
        JavaServerMirror.open(
          anchor.underlying.asJava,
          attachTimeout.toJava,
          refreshEvery.toJava
        )
      )
    )

  /** Attaches to a direct-style captured session. Creates an internal
    * `Server.borrow[F]` scope with `maxConcurrentCalls = 4` tied to this
    * `LiveView` resource; handles returned by [[LiveView#currentCapture]] run
    * under that borrowed scope and raise
    * [[io.github.libtmux.exception.ServerClosedException]] after this resource
    * releases (the caller's Java `Server` stays open).
    *
    * @throws io.github.libtmux.exception.UnsupportedFeatureException
    *   raised in `F` — if tmux does not support managed control mode (3.7+)
    * @throws io.github.libtmux.exception.TargetGoneException
    *   raised in `F` — if `anchor` or its server is gone
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if control attach fails or times out
    */
  def attach[F[_]: Async](
      anchor: direct.Session
  ): Resource[F, LiveView[F]] =
    attach(anchor, maxConcurrentCalls = 4)

  /** As `attach(anchor)` for a direct-style `Session`, configuring the internal
    * `Server.borrow[F]` scope's concurrency bound to `maxConcurrentCalls`.
    * Handles returned by [[LiveView#currentCapture]] run under that borrowed
    * scope and raise [[io.github.libtmux.exception.ServerClosedException]]
    * after this resource releases (the caller's Java `Server` stays open).
    *
    * @throws java.lang.IllegalArgumentException
    *   raised in `F` — if `maxConcurrentCalls < 1`
    * @throws io.github.libtmux.exception.UnsupportedFeatureException
    *   raised in `F` — if tmux does not support managed control mode (3.7+)
    * @throws io.github.libtmux.exception.TargetGoneException
    *   raised in `F` — if `anchor` or its server is gone
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if control attach fails or times out
    */
  def attach[F[_]: Async](
      anchor: direct.Session,
      maxConcurrentCalls: Int
  ): Resource[F, LiveView[F]] =
    Server
      .borrow[F](anchor.asJava.server(), maxConcurrentCalls)
      .flatMap { owner =>
        open(
          owner,
          owner.execution(JavaServerMirror.open(anchor.asJava))
        )
      }

  /** As `attach(anchor)` for a direct-style `Session`, also rebuilding when
    * nothing has been announced for `refreshEvery`. Creates an internal
    * `Server.borrow[F]` scope (`maxConcurrentCalls = 4`) tied to this
    * `LiveView` resource; handles from [[LiveView#currentCapture]] fail with
    * [[io.github.libtmux.exception.ServerClosedException]] after release.
    *
    * @throws io.github.libtmux.exception.UnsupportedFeatureException
    *   raised in `F` — if tmux does not support managed control mode (3.7+)
    * @throws io.github.libtmux.exception.TargetGoneException
    *   raised in `F` — if `anchor` or its server is gone
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if control attach fails or times out
    */
  def attach[F[_]: Async](
      anchor: direct.Session,
      refreshEvery: FiniteDuration
  ): Resource[F, LiveView[F]] =
    Server.borrow[F](anchor.asJava.server()).flatMap { owner =>
      open(
        owner,
        owner.execution(
          JavaServerMirror.open(anchor.asJava, refreshEvery.toJava)
        )
      )
    }

  /** As `attach(anchor, refreshEvery)` for a direct-style `Session`, sizing the
    * internal `Server.borrow[F]` scope to `maxConcurrentCalls`.
    *
    * @throws java.lang.IllegalArgumentException
    *   raised in `F` — if `maxConcurrentCalls < 1`
    * @throws io.github.libtmux.exception.UnsupportedFeatureException
    *   raised in `F` — if tmux does not support managed control mode (3.7+)
    * @throws io.github.libtmux.exception.TargetGoneException
    *   raised in `F` — if `anchor` or its server is gone
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if control attach fails or times out
    */
  def attach[F[_]: Async](
      anchor: direct.Session,
      refreshEvery: FiniteDuration,
      maxConcurrentCalls: Int
  ): Resource[F, LiveView[F]] =
    Server
      .borrow[F](anchor.asJava.server(), maxConcurrentCalls)
      .flatMap { owner =>
        open(
          owner,
          owner.execution(
            JavaServerMirror.open(anchor.asJava, refreshEvery.toJava)
          )
        )
      }

  /** As `attach(anchor, refreshEvery)` for a direct-style `Session`, bounding
    * each control-client attach attempt by `attachTimeout`. Creates an internal
    * `Server.borrow[F]` scope (`maxConcurrentCalls = 4`) tied to this
    * `LiveView` resource; handles from [[LiveView#currentCapture]] fail with
    * [[io.github.libtmux.exception.ServerClosedException]] after release.
    *
    * @throws io.github.libtmux.exception.UnsupportedFeatureException
    *   raised in `F` — if tmux does not support managed control mode (3.7+)
    * @throws io.github.libtmux.exception.TargetGoneException
    *   raised in `F` — if `anchor` or its server is gone
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if control attach fails or times out
    */
  def attach[F[_]: Async](
      anchor: direct.Session,
      attachTimeout: FiniteDuration,
      refreshEvery: FiniteDuration
  ): Resource[F, LiveView[F]] =
    attach(anchor, attachTimeout, refreshEvery, maxConcurrentCalls = 4)

  /** As `attach(anchor, attachTimeout, refreshEvery)` for a direct-style
    * `Session`, configuring the internal `Server.borrow[F]` scope's concurrency
    * bound to `maxConcurrentCalls`. Handles returned by
    * [[LiveView#currentCapture]] run under that borrowed scope and raise
    * [[io.github.libtmux.exception.ServerClosedException]] after this resource
    * releases (the caller's Java `Server` stays open).
    *
    * @throws java.lang.IllegalArgumentException
    *   raised in `F` — if `maxConcurrentCalls < 1`
    * @throws io.github.libtmux.exception.UnsupportedFeatureException
    *   raised in `F` — if tmux does not support managed control mode (3.7+)
    * @throws io.github.libtmux.exception.TargetGoneException
    *   raised in `F` — if `anchor` or its server is gone
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if control attach fails or times out
    */
  def attach[F[_]: Async](
      anchor: direct.Session,
      attachTimeout: FiniteDuration,
      refreshEvery: FiniteDuration,
      maxConcurrentCalls: Int
  ): Resource[F, LiveView[F]] =
    Server
      .borrow[F](anchor.asJava.server(), maxConcurrentCalls)
      .flatMap { owner =>
        open(
          owner,
          owner.execution(
            JavaServerMirror.open(
              anchor.asJava,
              attachTimeout.toJava,
              refreshEvery.toJava
            )
          )
        )
      }

  private def open[F[_]](
      owner: Server[F],
      acquire: F[JavaServerMirror]
  )(using F: Async[F]): Resource[F, LiveView[F]] =
    for {
      mirror <- Resource.make(acquire)(m => F.blocking(m.close()))
      initial <- Resource.eval(
        F.delay(DirectLiveView.wrapView(mirror.current()))
      )
      ref <- Resource.eval(SignallingRef.of[F, DirectLiveView.View](initial))
      outcomeD <- Resource.eval(Deferred[F, Either[Throwable, Unit]])
      _ <- pollLoop(mirror, ref, initial.epoch).guaranteeCase {
        case Outcome.Succeeded(_) => outcomeD.complete(Right(())).void
        case Outcome.Errored(e)   => outcomeD.complete(Left(e)).void
        case Outcome.Canceled()   => outcomeD.complete(Right(())).void
      }.background
    } yield new LiveView(mirror, owner, ref, outcomeD)

  private def awaitNewer[F[_]](mirror: JavaServerMirror, epoch: Long)(using
      F: Async[F]
  ): F[Unit] =
    F.async[Unit] { wake =>
      F.delay {
        mirror.onNewer(epoch, () => wake(Right(())))
        Some(F.delay(mirror.clearNewer()))
      }
    }

  private def pollLoop[F[_]](
      mirror: JavaServerMirror,
      ref: SignallingRef[F, DirectLiveView.View],
      seeded: Long
  )(using F: Async[F]): F[Unit] = {
    def step(epoch: Long): F[Unit] =
      F.delay(mirror.current()).flatMap { current =>
        if (current.epoch() > epoch) {
          val view = DirectLiveView.wrapView(current)
          ref.set(view) *> step(view.epoch)
        } else if (mirror.isEnded()) {
          mirror.cause().toScala.fold(F.unit)(F.raiseError)
        } else {
          awaitNewer(mirror, epoch) *> step(epoch)
        }
      }
    step(seeded)
  }
}
