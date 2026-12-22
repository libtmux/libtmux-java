package io.github.libtmux.scaladsl.catseffect

import cats.{Hash, Show}
import io.github.libtmux.scaladsl as direct
import io.github.libtmux.scaladsl.query.Expr
import scala.annotation.targetName
import scala.concurrent.duration.FiniteDuration
import scala.jdk.CollectionConverters.*
import scala.jdk.DurationConverters.ScalaDurationOps

/** A tmux session whose operations run in the effect type `F`.
  *
  * Use [[server]] for the connection that owns this handle and [[asJava]] for
  * Java interoperability. Captured properties stay unchanged until an explicit
  * refresh returns a new handle.
  */
final class Session[F[_]] private[catseffect] (
    private[catseffect] val underlying: direct.Session,
    val server: Server[F]
) {
  override def equals(other: Any): Boolean = other match {
    case that: Session[?] => underlying == that.underlying
    case _                => false
  }
  override def hashCode(): Int = underlying.hashCode()
  override def toString: String = underlying.toString

  /** The Java handle this wraps: the one escape hatch, as on every handle. */
  def asJava: io.github.libtmux.Session = underlying.asJava
}

object Session extends generated.SessionOps {
  given [F[_]]: CanEqual[Session[F], Session[F]] = CanEqual.derived

  export io.github.libtmux.scaladsl.generated.SessionFields.*

  extension [F[_]](session: Session[F]) {

    /** Evaluates `expr` against this session's captured fields. */
    def matches(expr: Expr[direct.Session]): Boolean =
      expr.matches(session.underlying)
  }

  extension [F[_]](sessions: IterableOnce[Session[F]]) {

    /** Keeps sessions matching `expr` using their captured fields. */
    def matching(expr: Expr[direct.Session]): Vector[Session[F]] =
      sessions.iterator
        .filter(session => expr.matches(session.underlying))
        .toVector
  }

  given [F[_]]: (Hash[Session[F]] & Show[Session[F]]) = Instances.derived
}

/** A tmux window at a specific session position, with operations in the effect
  * type `F`.
  */
final class Window[F[_]] private[catseffect] (
    private[catseffect] val underlying: direct.Window,
    val server: Server[F]
) {
  override def equals(other: Any): Boolean = other match {
    case that: Window[?] => underlying == that.underlying
    case _               => false
  }
  override def hashCode(): Int = underlying.hashCode()
  override def toString: String = underlying.toString

  /** The Java handle this wraps: the one escape hatch, as on every handle. */
  def asJava: io.github.libtmux.Window = underlying.asJava
}

object Window extends generated.WindowOps {
  given [F[_]]: CanEqual[Window[F], Window[F]] = CanEqual.derived

  export io.github.libtmux.scaladsl.generated.WindowFields.*

  extension [F[_]](window: Window[F]) {

    /** Evaluates `expr` against this window's captured fields. */
    def matches(expr: Expr[direct.Window]): Boolean =
      expr.matches(window.underlying)

    /** Moves this window link into `session`.
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails to move the window
      */
    def moveTo(session: Session[F]): F[Unit] =
      window.server.execution(
        window.underlying.asJava.moveTo(session.underlying.asJava)
      )

    /** Moves this window link into `session` at `index`.
      *
      * @throws java.lang.IllegalArgumentException
      *   raised in `F` — if `index` is negative
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails to move the window
      */
    def moveTo(session: Session[F], index: WindowIndex | Int): F[Unit] =
      window.server.execution(
        window.underlying.asJava.moveTo(
          session.underlying.asJava,
          direct.WindowIndex.toIntOrSelf(index)
        )
      )
  }

  extension [F[_]](windows: IterableOnce[Window[F]]) {

    /** Keeps windows matching `expr` using their captured fields. */
    def matching(expr: Expr[direct.Window]): Vector[Window[F]] =
      windows.iterator
        .filter(window => expr.matches(window.underlying))
        .toVector
  }

  given [F[_]]: (Hash[Window[F]] & Show[Window[F]]) = Instances.derived
}

/** A tmux pane whose operations run in the effect type `F`.
  *
  * **Captured state.** Captured properties (`info`, `id`, `title`,
  * `currentCommand`, `size`, and so on) stay unchanged until `refresh` returns
  * a new `Pane[F]` handle. `currentPath` returns `F[java.nio.file.Path]`
  * (evaluating locally via `F.delay` and raising `UnencodableTextException` in
  * `F` if this JVM cannot represent the name); `currentPathText` is pure and
  * never throws. Use [[server]] for the owning connection and [[asJava]] for
  * Java interoperability.
  *
  * **Input and commands.** `sendKeys`, `sendLiteral`, `sendLine`, `respawn`,
  * `run`, and `runHere` dispatch through `Execution.apply` (`run` and `runHere`
  * work with `maxConcurrentCalls = 1` because tmux's shell signals completion
  * externally).
  *
  * **Waiting.** `awaitText`, `watchText`, and `await` reserve shared-wait
  * capacity via `Execution.waiting` so a wait cannot occupy the last slot an
  * ordinary call needs, and therefore require `maxConcurrentCalls >= 2`.
  */
final class Pane[F[_]] private[catseffect] (
    private[catseffect] val underlying: direct.Pane,
    val server: Server[F]
) {
  override def equals(other: Any): Boolean = other match {
    case that: Pane[?] => underlying == that.underlying
    case _             => false
  }
  override def hashCode(): Int = underlying.hashCode()
  override def toString: String = underlying.toString

  /** The Java handle this wraps: the one escape hatch, as on every handle. */
  def asJava: io.github.libtmux.Pane = underlying.asJava
}

object Pane extends generated.PaneOps {
  given [F[_]]: CanEqual[Pane[F], Pane[F]] = CanEqual.derived

  export io.github.libtmux.scaladsl.generated.PaneFields.*

  extension [F[_]](panes: IterableOnce[Pane[F]]) {

    /** Keeps panes matching `expr` using their captured fields. */
    def matching(expr: Expr[direct.Pane]): Vector[Pane[F]] =
      panes.iterator.filter(pane => expr.matches(pane.underlying)).toVector
  }

  given [F[_]]: (Hash[Pane[F]] & Show[Pane[F]]) = Instances.derived

  extension [F[_]](self: Pane[F]) {

    /** Evaluates `expr` against this pane's captured fields. */
    def matches(expr: Expr[direct.Pane]): Boolean =
      expr.matches(self.underlying)

    // Handwritten, not generated: see Server.scala's own batch/chain extension for why.

    /** Sends key names or text entries through tmux's key table.
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails to send keys
      */
    @targetName("sendKeysSeq")
    def sendKeys(keys: Seq[String]): F[Unit] =
      self.server.execution(self.underlying.asJava.sendKeys(keys.asJava))

    /** Sends `first` followed by `rest` as tmux key names.
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails to send keys
      */
    def sendKeys(first: String, rest: String*): F[Unit] =
      sendKeys(first +: rest)

    /** Sends literal character chunks without key-table lookup.
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails to send literal keys
      */
    @targetName("sendLiteralSeq")
    def sendLiteral(keys: Seq[String]): F[Unit] =
      self.server.execution(self.underlying.asJava.sendLiteral(keys.asJava))

    /** Sends `first` followed by `rest` literally (`send-keys -l`).
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails to send literal keys
      */
    def sendLiteral(first: String, rest: String*): F[Unit] =
      sendLiteral(first +: rest)

    /** Restarts the pane process with its original command (`respawn-pane -k`).
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails to respawn the pane
      */
    def respawn: F[Unit] =
      self.server.execution(self.underlying.asJava.respawn())

    /** Restarts the pane process with `command` (`respawn-pane -k`).
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails to respawn the pane
      */
    @targetName("respawnSeq")
    def respawn(command: Seq[String]): F[Unit] =
      self.server.execution(self.underlying.asJava.respawn(command*))

    /** Restarts the pane process with `first` followed by `rest` (`respawn-pane
      * -k`).
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails to respawn the pane
      */
    def respawn(first: String, rest: String*): F[Unit] =
      respawn(first +: rest)

    /** An immutable batch plan; each run dispatches a fresh Java `Batch`
      * through this pane's server's `Execution`.
      */
    def batch: Batch[F] =
      new Batch(
        () => self.underlying.asJava.batch(),
        self.server.execution
      )

    /** Waits until `text` appears, or `timeout` passes first. A pane killed
      * mid-wait answers `TextOutcome.PaneGone` rather than raising.
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails before reporting text
      */
    def awaitText(
        text: String,
        timeout: FiniteDuration
    ): F[direct.TextOutcome] =
      self.server.execution.waiting(
        direct.TextOutcome.wrap(
          self.underlying.asJava.awaitText(text, timeout.toJava)
        )
      )

    /** As `awaitText(text, timeout)`, looking every `every`: each look is a
      * tmux process.
      *
      * @throws java.lang.IllegalArgumentException
      *   raised in `F` — if `every` is shorter than 10 ms
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails before reporting text
      */
    def awaitText(
        text: String,
        timeout: FiniteDuration,
        every: FiniteDuration
    ): F[direct.TextOutcome] =
      self.server.execution.waiting(
        direct.TextOutcome.wrap(
          self.underlying.asJava.awaitText(text, timeout.toJava, every.toJava)
        )
      )

    /** As `awaitText(text, timeout)`, also returning the captured output seen
      * when the wait ended. `TextOutcome.PaneGone` and `TextOutcome.ServerGone`
      * are returned in the [[io.github.libtmux.scaladsl.TextWait]] rather than
      * raised.
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if a read fails while the server is still answering
      *   and still lists this pane
      */
    def watchText(
        text: String,
        timeout: FiniteDuration
    ): F[direct.TextWait] =
      self.server.execution.waiting(
        direct.TextWait.wrap(
          self.underlying.asJava.watchText(text, timeout.toJava)
        )
      )

    /** As `watchText(text, timeout)`, looking every `every`: each look is a
      * tmux process.
      *
      * @throws java.lang.IllegalArgumentException
      *   raised in `F` — if `every` is shorter than 10 ms
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if a read fails while the server is still answering
      *   and still lists this pane
      */
    def watchText(
        text: String,
        timeout: FiniteDuration,
        every: FiniteDuration
    ): F[direct.TextWait] =
      self.server.execution.waiting(
        direct.TextWait.wrap(
          self.underlying.asJava.watchText(text, timeout.toJava, every.toJava)
        )
      )

    /** Runs a shell command in this pane to its end, and answers with its exit
      * status and output.
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails to dispatch or observe completion
      */
    def run(
        command: String,
        timeout: FiniteDuration
    ): F[direct.PaneRun] =
      self.server.execution(
        direct.PaneRun.wrap(
          self.underlying.asJava.run(command, timeout.toJava)
        )
      )

    /** Runs `command` in this pane's shell only while the pane remains at its
      * captured window link and `synchronize-panes` is off. Routed through
      * `Execution.apply` so it works with `maxConcurrentCalls = 1`.
      *
      * @throws java.lang.IllegalArgumentException
      *   raised in `F` — if `timeout` is zero or negative
      * @throws java.lang.IllegalStateException
      *   raised in `F` — if the pane is not running an idle POSIX shell,
      *   `synchronize-panes` is enabled, or synchronization state is
      *   unavailable
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.TargetGoneException
      *   raised in `F` — if the pane moved, unlinked, or disappeared before
      *   dispatch
      * @throws io.github.libtmux.exception.DispatchException
      *   raised in `F` — if dispatch or post-send readback fails
      */
    def runHere(
        command: String,
        timeout: FiniteDuration
    ): F[direct.PaneRun] =
      self.server.execution(
        direct.PaneRun.wrap(
          self.underlying.asJava.runHere(command, timeout.toJava)
        )
      )

    /** Waits until `settled` holds for this pane as it is now. `settled` runs
      * synchronously on the blocking worker over a fresh pure
      * [[io.github.libtmux.scaladsl.PaneState]] snapshot, so neither `F[_]`
      * effects nor blocking I/O methods can be called inside the predicate.
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails during polling
      */
    def await(
        settled: direct.PaneState => Boolean,
        timeout: FiniteDuration
    ): F[direct.WakeReason] =
      self.server.execution.waiting(
        direct.WakeReason.wrap(
          self.underlying.asJava.await(
            fresh => settled(direct.PaneState.wrap(fresh.info())),
            timeout.toJava
          )
        )
      )

    /** As `await(settled, timeout)`, looking every `every`.
      *
      * @throws java.lang.IllegalArgumentException
      *   raised in `F` — if `every` is shorter than 10 ms
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails during polling
      */
    def await(
        settled: direct.PaneState => Boolean,
        timeout: FiniteDuration,
        every: FiniteDuration
    ): F[direct.WakeReason] =
      self.server.execution.waiting(
        direct.WakeReason.wrap(
          self.underlying.asJava.await(
            fresh => settled(direct.PaneState.wrap(fresh.info())),
            timeout.toJava,
            every.toJava
          )
        )
      )
  }
}

/** An attached tmux client with operations in the effect type `F`.
  *
  * **Captured state.** Whereas `Session[F]`, `Window[F]`, and `Pane[F]` also
  * bundle their fields in `.info`, `Client[F]` exposes captured fields directly
  * as `name`, `session`, and `attachment`, plus its owning `server`.
  *
  * **Switching and detaching.** `switchTo` moves this client to another
  * session, `redraw` asks tmux to redraw it, `detach` disconnects this client
  * while leaving sessions running, and `detachOthers` disconnects every other
  * client.
  *
  * **Refreshing.** `fetchAttachment` takes a new capture and returns what this
  * client is currently viewing, and `refresh` returns a replacement `Client[F]`
  * capture.
  */
final class Client[F[_]] private[catseffect] (
    private[catseffect] val underlying: direct.Client,
    val server: Server[F]
) {
  override def equals(other: Any): Boolean = other match {
    case that: Client[?] => underlying == that.underlying
    case _               => false
  }
  override def hashCode(): Int = underlying.hashCode()
  override def toString: String = underlying.toString

  /** The Java handle this wraps: the one escape hatch, as on every handle. */
  def asJava: io.github.libtmux.Client = underlying.asJava
}

object Client extends generated.ClientOps {
  given [F[_]]: CanEqual[Client[F], Client[F]] = CanEqual.derived

  export io.github.libtmux.scaladsl.generated.ClientFields.*

  extension [F[_]](client: Client[F]) {

    /** Evaluates `expr` against this client's captured fields. */
    def matches(expr: Expr[direct.Client]): Boolean =
      expr.matches(client.underlying)
  }

  extension [F[_]](clients: IterableOnce[Client[F]]) {

    /** Keeps clients matching `expr` using their captured fields. */
    def matching(expr: Expr[direct.Client]): Vector[Client[F]] =
      clients.iterator
        .filter(client => expr.matches(client.underlying))
        .toVector
  }

  given [F[_]]: (Hash[Client[F]] & Show[Client[F]]) = Instances.derived
}

/** Captured metadata and effect-scoped handles from one authenticated server
  * capture. Every handle returned here routes its tmux operations through
  * [[server]]'s `Execution`.
  */
final class CapturedServer[F[_]] private[catseffect] (
    private[catseffect] val underlying: io.github.libtmux.CapturedServer,
    val server: Server[F]
) {
  override def equals(other: Any): Boolean = other match {
    case that: CapturedServer[?] => underlying.equals(that.underlying)
    case _                       => false
  }
  override def hashCode(): Int = underlying.hashCode()
  override def toString: String = underlying.toString

  /** The underlying Java captured server: the one escape hatch. */
  def asJava: io.github.libtmux.CapturedServer = underlying

  /** Identity bound to the captured daemon PID without probing tmux. */
  def identity: direct.ServerIdentity =
    direct.ServerIdentity.wrap(underlying.identity())

  /** Immutable snapshot supplying every handle in this view. */
  def snapshot: direct.ServerSnapshot =
    direct.ServerSnapshot.wrap(underlying.snapshot())

  /** Captured sessions in tmux order, scoped to [[server]]. */
  def sessions: Vector[Session[F]] =
    scala.jdk.CollectionConverters
      .ListHasAsScala(underlying.sessions())
      .asScala
      .iterator
      .map(value => server.session(direct.Session.wrap(value)))
      .toVector

  /** Captured window links in tmux order, scoped to [[server]]. */
  def windows: Vector[Window[F]] =
    scala.jdk.CollectionConverters
      .ListHasAsScala(underlying.windows())
      .asScala
      .iterator
      .map(value => server.window(direct.Window.wrap(value)))
      .toVector

  /** Captured pane occurrences in tmux order, scoped to [[server]]. */
  def panes: Vector[Pane[F]] =
    scala.jdk.CollectionConverters
      .ListHasAsScala(underlying.panes())
      .asScala
      .iterator
      .map(value => server.pane(direct.Pane.wrap(value)))
      .toVector

  /** Captured attached clients in tmux order, scoped to [[server]]. */
  def clients: Vector[Client[F]] =
    scala.jdk.CollectionConverters
      .ListHasAsScala(underlying.clients())
      .asScala
      .iterator
      .map(value => server.client(direct.Client.wrap(value)))
      .toVector
}

object CapturedServer {

  /** Strict equality for captured servers sharing the same effect type. */
  given [F[_]]: CanEqual[CapturedServer[F], CapturedServer[F]] =
    CanEqual.derived

  /** Cats `Hash` and `Show` delegating to the underlying Java capture. */
  given [F[_]]: (Hash[CapturedServer[F]] & Show[CapturedServer[F]]) =
    Instances.derived
}

/** What a client was viewing at capture time, with handles scoped to
  * [[server]]'s `Execution`.
  */
final class ClientAttachment[F[_]] private[catseffect] (
    private[catseffect] val underlying: io.github.libtmux.ClientAttachment,
    val server: Server[F]
) {
  override def equals(other: Any): Boolean = other match {
    case that: ClientAttachment[?] => underlying.equals(that.underlying)
    case _                         => false
  }
  override def hashCode(): Int = underlying.hashCode()
  override def toString: String = underlying.toString

  /** The underlying Java client attachment: the one escape hatch. */
  def asJava: io.github.libtmux.ClientAttachment = underlying

  /** The session this client was attached to, scoped to [[server]]. */
  def session: Session[F] =
    server.session(direct.Session.wrap(underlying.session()))

  /** The window active for this client at capture time, scoped to [[server]].
    */
  def activeWindow: Window[F] =
    server.window(direct.Window.wrap(underlying.activeWindow()))

  /** The pane active for this client at capture time, scoped to [[server]]. */
  def activePane: Pane[F] =
    server.pane(direct.Pane.wrap(underlying.activePane()))
}

object ClientAttachment {

  /** Strict equality for client attachments sharing the same effect type. */
  given [F[_]]: CanEqual[ClientAttachment[F], ClientAttachment[F]] =
    CanEqual.derived

  /** Cats `Hash` and `Show` delegating to the underlying Java attachment. */
  given [F[_]]: (Hash[ClientAttachment[F]] & Show[ClientAttachment[F]]) =
    Instances.derived
}
