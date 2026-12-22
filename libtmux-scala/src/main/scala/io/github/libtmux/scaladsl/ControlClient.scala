package io.github.libtmux.scaladsl

import io.github.libtmux.control.{
  ControlClient as JavaControlClient,
  ControlEvent as JavaControlEvent,
  PaneOutput as JavaPaneOutput
}
import io.github.libtmux.scaladsl.streaming.Observation
import scala.annotation.targetName
import scala.concurrent.duration.*
import scala.jdk.CollectionConverters.*
import scala.jdk.DurationConverters.*

/** A blocking control-mode attachment over Java's `ControlClient`. */
opaque type ControlClient <: AutoCloseable = JavaControlClient

object ControlClient {

  private[scaladsl] def wrap(java: JavaControlClient): ControlClient = java

  given CanEqual[ControlClient, ControlClient] = CanEqual.derived

  /** Attaches to the process the captured session named, refused by a tmux
    * other than the one that captured it. Delegates to
    * `session.server.control(session, timeout)`.
    *
    * @throws io.github.libtmux.exception.UnsupportedFeatureException
    *   if the server does not support managed control mode (tmux 3.7+)
    * @throws io.github.libtmux.exception.TargetGoneException
    *   if `session` or the captured daemon is gone
    * @throws io.github.libtmux.exception.LibTmuxException
    *   if control attach fails or times out
    */
  def attach(
      session: Session,
      timeout: FiniteDuration = 30.seconds
  ): ControlClient =
    session.server.control(session, timeout)

  /** Attaches lazily to whatever server now answers this endpoint, without an
    * incarnation guard; prefer `server.control(session)`.
    *
    * @throws io.github.libtmux.exception.UnsupportedFeatureException
    *   if the server does not support managed control mode (tmux 3.7+)
    * @throws io.github.libtmux.exception.LibTmuxException
    *   if control attach fails or times out
    */
  def attachUnfenced(
      config: ServerConfig,
      session: SessionId,
      timeout: FiniteDuration = 30.seconds
  ): ControlClient =
    JavaControlClient.attachUnfenced(
      config.asJava,
      session.asJava,
      timeout.toJava
    )

  extension (self: ControlClient) {

    /** The underlying Java control client. */
    def asJava: JavaControlClient = self

    /** Reads one raw reply without claiming deferred command completion.
      *
      * @throws java.lang.IllegalArgumentException
      *   if `argv` is empty
      * @throws io.github.libtmux.exception.LibTmuxException
      *   if control dispatch fails or times out
      */
    @targetName("sendSeq")
    def send(
        argv: Seq[String],
        timeout: FiniteDuration = 30.seconds
    ): ControlReply = {
      require(argv.nonEmpty, "argv must not be empty")
      ControlReply.wrap(self.asJava.send(argv.asJava, timeout.toJava))
    }

    /** Reads one raw reply for a command name and arguments.
      *
      * @throws io.github.libtmux.exception.LibTmuxException
      *   if control dispatch fails or times out
      */
    def send(command: String, arguments: String*): ControlReply =
      send(command +: arguments)

    /** Reads one raw reply for a command name and arguments, bounded by
      * `timeout`. `timeout` precedes `command` because Scala requires varargs
      * in final position.
      *
      * @throws io.github.libtmux.exception.LibTmuxException
      *   if control dispatch fails or times out
      */
    def send(
        timeout: FiniteDuration,
        command: String,
        arguments: String*
    ): ControlReply =
      send(command +: arguments, timeout)

    /** Whether this attachment's process is still running. */
    def isAlive: Boolean = self.asJava.isAlive()

    /** Error text from this control process, at most 4096 bytes. */
    def standardError: String = self.asJava.standardError()

    /** Whether `standardError` stopped before the process finished writing. */
    def standardErrorTruncated: Boolean = self.asJava.standardErrorTruncated()

    /** Asks tmux to report `format` when it changes. */
    def watch(name: String, target: String, format: String): ControlReply =
      ControlReply.wrap(self.asJava.watch(name, target, format))

    /** Asks tmux to report `format` when it changes on the given typed pane,
      * window, or session target.
      */
    @targetName("watchTarget")
    def watch(
        name: String,
        target: PaneId | WindowId | SessionId,
        format: String
    ): ControlReply =
      ControlReply.wrap(
        self.asJava.watch(name, PaneId.formatWatchTarget(target), format)
      )

    /** Removes a watch registered under `name`. */
    def unwatch(name: String): ControlReply =
      ControlReply.wrap(self.asJava.unwatch(name))

    /** Subscribes to pane output pushed by tmux. */
    def subscribeOutput(capacity: Int): Observation[PaneOutput] =
      Observation.mapped[JavaPaneOutput, PaneOutput](
        self.asJava.subscribeOutput(capacity),
        PaneOutput.wrap
      )

    /** As `subscribeOutput`, also bounding queued payload at `maxBytes` bytes.
      */
    def subscribeOutput(
        capacity: Int,
        maxBytes: Long
    ): Observation[PaneOutput] =
      Observation.mapped[JavaPaneOutput, PaneOutput](
        self.asJava.subscribeOutput(capacity, maxBytes),
        PaneOutput.wrap
      )

    /** Subscribes to typed notifications, including unknown event kinds. */
    def subscribeEvents(capacity: Int): Observation[ControlEvent] =
      Observation.mapped[JavaControlEvent, ControlEvent](
        self.asJava.subscribeEvents(capacity),
        ControlEvent.wrap
      )
  }
}
