package io.github.libtmux.scaladsl.catseffect

import cats.{Hash, Show}
import cats.effect.{Async, Resource}
import io.github.libtmux.Server as JavaServer
import io.github.libtmux.scaladsl as direct
import scala.annotation.targetName
import scala.concurrent.duration.*
import scala.jdk.CollectionConverters.*
import scala.jdk.DurationConverters.*

/** A tmux server whose operations run in the effect type `F`.
  *
  * Acquire it with [[Server.resource]], [[Server.start]], [[Server.borrow]], or
  * [[Server.adopt]]. Releasing the `Resource` cancels this scope's operations
  * and closes an owned or adopted client. Cancellation does not roll back
  * commands already sent to tmux, and closing a client does not stop the tmux
  * server.
  *
  * This package (`io.github.libtmux.scaladsl.catseffect`) does not shadow root
  * `cats`, so `import cats.effect.IO` works directly even alongside
  * `import io.github.libtmux.scaladsl.*` or inside
  * `package io.github.libtmux.scaladsl`.
  *
  * # What is on here
  *
  * **Lifecycle and capacity.** [[Server.resource]], [[Server.start]],
  * [[Server.borrow]], [[Server.adopt]], [[Server.within]], [[Server.config]],
  * [[Server.identity]], [[Server.version]], [[Server.isAlive]],
  * [[Server.requireAlive]], and [[Server.admissionBound]].
  *
  * **Finding and listing.** `session`, `window`, `pane`, `hasSession`,
  * `sessions`, `windows`, `panes`, `clients`, `attachedSessions`, `snapshot`,
  * and `captureServer`. Failed reads raise in `F` rather than returning empty
  * vectors.
  *
  * **Queries and navigation.** Pass an `Expr` built from `Session`, `Window`,
  * or `Pane` fields to `sessions`, `windows`, `panes`, `session`, `window`, or
  * `pane`; `Client` fields filter captured `clients` locally with `.matching`
  * (since `clients` takes no `Expr`). Move across captured handles with
  * `Session.windows`, `Window.panes`, `Pane.window`, `Window.session`,
  * `Session.activeWindow`, `Session.activePane`, and `Window.activePane`.
  *
  * **Changing state.** `newSession`, `killSession`, `killServer`, `lock`, and
  * `batch` / `chain` for multi-step plans.
  *
  * **Subsystems.** `options`, `globalOptions`, `hooks`, `environment`,
  * `buffers`, `commands`, `messageLog`, `prompt`, `keys`, `channel`, and
  * `shell`.
  *
  * **Streaming and live views.** [[ControlClient.attach]],
  * [[ControlClient.attachUnfenced]], and [[LiveView.attach]].
  *
  * **Escape hatch.** [[Server.asJava]] returns the underlying Java client.
  */
final class Server[F[_]] private[catseffect] (
    private[catseffect] val underlying: direct.Server,
    private[catseffect] val execution: Execution[F]
) {

  override def equals(other: Any): Boolean = other match {
    case that: Server[?] => underlying.equals(that.underlying)
    case _               => false
  }
  override def hashCode(): Int = underlying.hashCode()
  override def toString: String = underlying.toString

  /** The Java client this wraps: the one escape hatch, as on every handle. */
  def asJava: JavaServer = underlying.asJava

  private[catseffect] def session(value: direct.Session): Session[F] =
    new Session(value, this)
  private[catseffect] def window(value: direct.Window): Window[F] =
    new Window(value, this)
  private[catseffect] def pane(value: direct.Pane): Pane[F] =
    new Pane(value, this)
  private[catseffect] def client(value: direct.Client): Client[F] =
    new Client(value, this)
}

object Server extends generated.ServerOps {

  given [F[_]]: CanEqual[Server[F], Server[F]] = CanEqual.derived

  given [F[_]]: (Hash[Server[F]] & Show[Server[F]]) = Instances.derived

  /** Owns a client with up to `maxConcurrentCalls` simultaneous facade calls.
    * Release cancels queued and running operations before closing the client.
    * Shared-wait operations (`Pane.awaitText`, `Pane.watchText`, `Pane.await`,
    * `Channel.await`, `Channel.drain`, `batchReservingCapacity`,
    * `chainReservingCapacity`) require `maxConcurrentCalls >= 2` and raise
    * `IllegalStateException` at capacity `1`.
    *
    * @throws java.lang.IllegalArgumentException
    *   raised in `F` — if `maxConcurrentCalls < 1`
    */
  def resource[F[_]: Async](
      config: direct.ServerConfig,
      maxConcurrentCalls: Int = 4
  ): Resource[F, Server[F]] = {
    val F = Async[F]
    for {
      _ <- Execution.validateCapacity(maxConcurrentCalls)
      server <- Resource.make(F.interruptible(direct.Server.open(config)))(
        server => F.blocking(server.close())
      )
      execution <- Execution.resource[F](maxConcurrentCalls)
    } yield new Server(server, execution)
  }

  /** Starts a private tmux server and owns it: release ends tmux, removes its
    * directory and fails if the server still answers. As [[resource]] for the
    * facade's operation bound, cancellation, and shared-wait minimum
    * (`maxConcurrentCalls >= 2`).
    *
    * @throws java.lang.IllegalArgumentException
    *   raised in `F` — if `maxConcurrentCalls < 1`
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if tmux fails to start or respond before the launch
    *   timeout
    */
  def start[F[_]: Async](
      launch: direct.ServerLaunch = direct.ServerLaunch(),
      maxConcurrentCalls: Int = 4
  ): Resource[F, Server[F]] = {
    val F = Async[F]
    for {
      _ <- Execution.validateCapacity(maxConcurrentCalls)
      server <- Resource.make(F.interruptible(direct.Server.start(launch)))(
        server => F.blocking(server.close())
      )
      execution <- Execution.resource[F](maxConcurrentCalls)
    } yield new Server(server, execution)
  }

  /** Borrows a Java client without closing it on release. The bound covers this
    * facade only; transport capacity and interruption remain the owner's
    * responsibility. Shared-wait operations require `maxConcurrentCalls >= 2`.
    *
    * @throws java.lang.IllegalArgumentException
    *   raised in `F` — if `maxConcurrentCalls < 1`
    */
  def borrow[F[_]: Async](
      java: JavaServer,
      maxConcurrentCalls: Int = 4
  ): Resource[F, Server[F]] =
    for {
      _ <- Execution.validateCapacity(maxConcurrentCalls)
      execution <- Execution.resource[F](maxConcurrentCalls)
    } yield new Server(direct.Server.wrap(java), execution)

  /** Adopts a Java client and closes it on release after canceling this scope's
    * queued and running operations. Shared-wait operations require
    * `maxConcurrentCalls >= 2`.
    *
    * @throws java.lang.IllegalArgumentException
    *   raised in `F` — if `maxConcurrentCalls < 1`
    */
  def adopt[F[_]: Async](
      java: JavaServer,
      maxConcurrentCalls: Int = 4
  ): Resource[F, Server[F]] = {
    val F = Async[F]
    for {
      _ <- Execution.validateCapacity(maxConcurrentCalls)
      server <- Resource.make(F.pure(direct.Server.adopt(java)))(s =>
        F.blocking(s.close())
      )
      execution <- Execution.resource[F](maxConcurrentCalls)
    } yield new Server(server, execution)
  }

  extension [F[_]](self: Server[F]) {

    /** This server with every command given `timeout` rather than the default,
      * sharing this server's transport and `Execution`.
      */
    def within(timeout: FiniteDuration): Server[F] =
      new Server(self.underlying.within(timeout), self.execution)

    /** An immutable batch plan; each run dispatches a fresh Java `Batch`
      * through this server's `Execution`.
      */
    def batch: Batch[F] =
      new Batch(() => self.underlying.asJava.batch(), self.execution)

    /** An immutable batch plan that reserves shared-wait capacity through
      * `Execution.waiting`.
      */
    def batchReservingCapacity: Batch[F] =
      new Batch(
        () => self.underlying.asJava.batchReservingCapacity(),
        self.execution,
        reserveWaitCapacity = true
      )

    /** An immutable chain plan using tmux's evolving current target; each run
      * dispatches a fresh Java `CommandChain` through this server's
      * `Execution`.
      */
    def chain: CommandChain[F] =
      new CommandChain(() => self.underlying.asJava.chain(), self.execution)

    /** An immutable chain plan that reserves shared-wait capacity through
      * `Execution.waiting`.
      */
    def chainReservingCapacity: CommandChain[F] =
      new CommandChain(
        () => self.underlying.asJava.chainReservingCapacity(),
        self.execution,
        reserveWaitCapacity = true
      )

    /** Runs a raw tmux command given as an argument sequence, returning its
      * exit status, stdout, and stderr without raising on a nonzero exit code.
      *
      * @throws java.lang.IllegalArgumentException
      *   raised in `F` — if `argv` is empty
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux cannot be reached or the transport fails
      */
    @targetName("cmdSeq")
    def cmd(argv: Seq[String]): F[direct.CommandResult] = {
      val command = argv.toVector
      if (command.isEmpty)
        self.execution.delayIfOpen(
          throw new IllegalArgumentException("argv must not be empty")
        )
      else
        self.execution(
          direct.CommandResult.wrap(self.underlying.asJava.cmd(command.asJava))
        )
    }

    /** Runs a raw tmux command given as an argument sequence, bounded by
      * `timeout`, returning its exit status, stdout, and stderr without raising
      * on a nonzero exit code.
      *
      * @throws java.lang.IllegalArgumentException
      *   raised in `F` — if `argv` is empty
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux cannot be reached, times out, or the transport
      *   fails
      */
    @targetName("cmdSeqWithTimeout")
    def cmd(
        argv: Seq[String],
        timeout: FiniteDuration
    ): F[direct.CommandResult] = {
      val command = argv.toVector
      if (command.isEmpty)
        self.execution.delayIfOpen(
          throw new IllegalArgumentException("argv must not be empty")
        )
      else
        self.execution(
          direct.CommandResult.wrap(
            self.underlying.asJava.cmd(command.asJava, timeout.toJava)
          )
        )
    }

    /** Runs a raw tmux command given as a command name and arguments, returning
      * its exit status, stdout, and stderr without raising on a nonzero exit
      * code.
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux cannot be reached or the transport fails
      */
    def cmd(command: String, arguments: String*): F[direct.CommandResult] =
      self.execution(
        direct.CommandResult.wrap(
          self.underlying.asJava.cmd((command +: arguments).asJava)
        )
      )

    /** Runs a raw tmux command given as a command name and arguments, bounded
      * by `timeout`, returning its exit status, stdout, and stderr without
      * raising on a nonzero exit code. `timeout` precedes `command` because
      * Scala requires varargs in final position.
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux cannot be reached, times out, or the transport
      *   fails
      */
    def cmd(
        timeout: FiniteDuration,
        command: String,
        arguments: String*
    ): F[direct.CommandResult] =
      self.execution(
        direct.CommandResult.wrap(
          self.underlying.asJava
            .cmd((command +: arguments).asJava, timeout.toJava)
        )
      )

    /** Runs a raw tmux command given as an argument sequence.
      *
      * @throws java.lang.IllegalArgumentException
      *   raised in `F` — if `argv` is empty
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux reported a nonzero exit, cannot be reached, or
      *   the transport fails
      */
    @targetName("runSeq")
    def run(argv: Seq[String]): F[direct.CommandResult] = {
      val command = argv.toVector
      if (command.isEmpty)
        self.execution.delayIfOpen(
          throw new IllegalArgumentException("argv must not be empty")
        )
      else
        self.execution(
          direct.CommandResult.wrap(self.underlying.asJava.run(command.asJava))
        )
    }

    /** Runs a raw tmux command given as an argument sequence, bounded by
      * `timeout`.
      *
      * @throws java.lang.IllegalArgumentException
      *   raised in `F` — if `argv` is empty
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux reported a nonzero exit, cannot be reached,
      *   times out, or the transport fails
      */
    @targetName("runSeqWithTimeout")
    def run(
        argv: Seq[String],
        timeout: FiniteDuration
    ): F[direct.CommandResult] = {
      val command = argv.toVector
      if (command.isEmpty)
        self.execution.delayIfOpen(
          throw new IllegalArgumentException("argv must not be empty")
        )
      else
        self.execution(
          direct.CommandResult.wrap(
            self.underlying.asJava.within(timeout.toJava).run(command.asJava)
          )
        )
    }

    /** Runs a raw tmux command given as a command name and arguments.
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux reported a nonzero exit, cannot be reached, or
      *   the transport fails
      */
    def run(command: String, arguments: String*): F[direct.CommandResult] =
      self.execution(
        direct.CommandResult.wrap(
          self.underlying.asJava.run((command +: arguments).asJava)
        )
      )

    /** Runs a raw tmux command given as a command name and arguments, bounded
      * by `timeout`. `timeout` precedes `command` because Scala requires
      * varargs in final position.
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux reported a nonzero exit, cannot be reached,
      *   times out, or the transport fails
      */
    def run(
        timeout: FiniteDuration,
        command: String,
        arguments: String*
    ): F[direct.CommandResult] =
      self.execution(
        direct.CommandResult.wrap(
          self.underlying.asJava
            .within(timeout.toJava)
            .run((command +: arguments).asJava)
        )
      )

    /** One of tmux's wait-for channels, named once. */
    def channel(name: String): Channel[F] =
      new Channel(self.underlying.asJava.channel(name), self.execution)

    /** Attaches a control-mode client to `session`, refused by a tmux other
      * than the one that captured it. Acquisition runs through this server's
      * `Execution`, so closing the server cancels an in-flight attach and
      * rejects new attaches with
      * [[io.github.libtmux.exception.ServerClosedException]].
      *
      * @throws java.lang.IllegalArgumentException
      *   raised in `F` — if `maxConcurrentCalls < 1`
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.UnsupportedFeatureException
      *   raised in `F` — if tmux does not support managed control mode (3.7+)
      * @throws io.github.libtmux.exception.TargetGoneException
      *   raised in `F` — if `session` or the captured daemon is gone
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if control attach fails or times out
      */
    def control(
        session: Session[F],
        timeout: FiniteDuration = 30.seconds,
        maxConcurrentCalls: Int = 4
    ): Resource[F, ControlClient[F]] = {
      given Async[F] = self.execution.async
      ControlClient.owned(
        maxConcurrentCalls,
        self.execution(
          self.underlying.asJava
            .control(session.underlying.asJava, timeout.toJava)
        )
      )
    }
  }
}
