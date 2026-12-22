package io.github.libtmux.scaladsl

import io.github.libtmux.Server as JavaServer
import scala.annotation.targetName
import scala.concurrent.duration.FiniteDuration
import scala.jdk.CollectionConverters.*
import scala.jdk.DurationConverters.*

/** Manages sessions, windows, and panes on a tmux server.
  *
  * Use [[Server.open]] with a [[ServerConfig]] to select a server by socket
  * name or path. From this object, create sessions or query the server's
  * existing sessions, windows, and panes. Each [[Session]] contains windows,
  * and each [[Window]] contains panes.
  *
  * The Java server, opaque: every member beyond
  * [[java.lang.AutoCloseable#close]] is an extension method in this package.
  * Closing an owned server releases its transport, not tmux; `close()` comes
  * from the `AutoCloseable` bound with no forwarding of its own, so
  * `Using.resource(server) { ... }` works.
  *
  * # What is on here
  *
  * A tmux server does a great many things, so this type has a great many
  * members. They fall into a few groups:
  *
  * **Connecting.** [[Server.open]] makes a server over a transport it owns,
  * [[Server.borrow]] borrows a Java server for one block without closing it,
  * and [[Server.adopt]] wraps a Java server and transfers ownership so closing
  * the result closes it. [[Server.config]] says how it was configured,
  * [[Server.identity]] which server it is, and [[Server.version]] which tmux.
  * [[Server.isAlive]] and [[Server.requireAlive]] answer whether anything is
  * listening. [[Server.within]] bounds every command by a deadline,
  * [[Server.admissionBound]] says how many commands run at once,
  * [[Server.control]] attaches a control client, and [[Server.asJava]] reaches
  * the underlying Java server.
  *
  * **Finding one thing.** [[Server.session]] takes a name, an id, or an
  * expression; [[Server.pane]] takes an id or an expression; [[Server.window]]
  * takes an expression or a [[WindowContext]]. Each returns an `Option` that is
  * empty when tmux does not have it, and an expression that matches several
  * throws [[io.github.libtmux.exception.CardinalityException.MultipleMatches]].
  * [[Server.hasSession]] answers by name without returning the session.
  *
  * **Listing everything.** [[Server.sessions]], [[Server.windows]],
  * [[Server.panes]], [[Server.clients]], and [[Server.attachedSessions]] each
  * return a `Vector` captured now. A failed read throws, so an outage does not
  * read as an empty server. [[Server.windows]] also takes a `WindowId` and
  * answers every link to that window. [[Server.snapshot]] captures the whole
  * tree with one listing per kind of object rather than one command per object,
  * and [[io.github.libtmux.scaladsl.live.LiveView]] keeps that tree current as
  * tmux announces changes.
  *
  * **Querying things and getting around.** Build an
  * [[io.github.libtmux.scaladsl.query.Expr Expr]] from the fields on the
  * `Session`, `Window`, and `Pane` companions, such as
  * `Pane.command.startsWith("nvim")`, and hand it to [[Server.sessions]],
  * [[Server.windows]], [[Server.panes]], [[Server.session]], [[Server.window]],
  * or [[Server.pane]]; tmux does the filtering when it can. `Client` fields
  * filter captured [[Server.clients]] locally with `.matching` (since
  * [[Server.clients]] takes no `Expr`). To move between levels, go down with
  * [[Session.windows]] and [[Window.panes]], up with [[Pane.window]] and
  * [[Window.session]], and across to the focused child with
  * [[Session.activeWindow]] and [[Window.activePane]]. Each is a pure read of
  * the capture, so none asks tmux again.
  *
  * **Changing things.** [[Server.newSession]] creates a detached session from a
  * name or a [[SessionSpec]], and returns the session tmux made.
  * [[Server.killSession]] ends a session by name, [[Server.killServer]] ends
  * the tmux server and every session on it, which `close()` deliberately does
  * not, and [[Server.lock]] locks every attached client.
  *
  * **Options and hooks.** [[Server.options]] holds the server-wide options,
  * [[Server.globalOptions]] the session options every session inherits unless
  * it sets its own, [[Server.hooks]] the global hooks, and
  * [[Server.environment]] the variables every new process is given.
  *
  * **Everything else tmux keeps.** Paste buffers ([[Server.buffers]]), key
  * bindings ([[Server.keys]]), a file of tmux commands to run
  * ([[Server.sourceFile]]), shell commands ([[Server.shell]]), the command list
  * ([[Server.commands]]), the message log ([[Server.messageLog]]), prompt
  * history ([[Server.prompt]]), and wait-for channels ([[Server.channel]]).
  * [[Server.expand]] expands a format against the server, [[Server.variables]]
  * reads named variables in one expansion, and [[Server.paneFields]] reads
  * chosen fields of every pane from one listing.
  *
  * **Running a command.** Anything tmux can do that is not here is reachable
  * through [[Server.cmd]], which runs one command and hands back its result,
  * [[Server.run]], which throws when tmux reports a nonzero exit, or
  * [[Server.batch]] and [[Server.chain]], which run several in one invocation.
  */
opaque type Server <: AutoCloseable = JavaServer

object Server extends generated.ServerOps {

  /** Opens an owned client for `config`.
    *
    * @throws java.lang.IllegalArgumentException
    *   if `config` is invalid
    */
  def open(config: ServerConfig): Server = JavaServer.open(config.asJava)

  /** Starts a private tmux server that the result owns. Unlike any other
    * server, closing it ends tmux, removes its directory and throws if the
    * server still answers, so `Using.resource(Server.start()) { ... }` leaves
    * nothing behind.
    *
    * @throws io.github.libtmux.exception.LibTmuxException
    *   if tmux fails to start or respond before the launch timeout
    */
  def start(launch: ServerLaunch = ServerLaunch()): Server =
    JavaServer.start(launch.asJava)

  /** Borrows a Java client for the duration of `use` without closing it. Do not
    * call `server.close()` inside `use`.
    */
  def borrow[A](java: JavaServer)(use: Server => A): A = use(java)

  /** Adopts a Java client this facade did not open; closing the result closes
    * that client too.
    */
  def adopt(java: JavaServer): Server = java

  private[scaladsl] def wrap(java: JavaServer): Server = java

  given CanEqual[Server, Server] = CanEqual.derived

  // Nested, not top-level: a top-level `extension (self: Server) def asJava` in this file would
  // share a name with Session/Window/Pane/Client's own top-level `asJava`, and Scala 3 requires
  // same-named top-level definitions to share one compilation unit ("the same group of toplevel
  // definitions"). Nested here, it is found through Server's own extension-method implicit scope
  // instead, with no cross-file collision.
  extension (self: Server) {

    /** The underlying Java client. Opaque wrapping is free, so this never
      * copies scope or state.
      */
    def asJava: JavaServer = self

    /** This server with every command given `timeout` rather than the default,
      * sharing this one's transport and scope.
      */
    def within(timeout: FiniteDuration): Server =
      Server.wrap(self.asJava.within(timeout.toJava))

    /** An immutable batch plan; each run builds a fresh Java `Batch`. */
    def batch: Batch = new Batch(() => self.asJava.batch())

    /** An immutable batch plan that reserves shared-wait capacity while
      * running.
      */
    def batchReservingCapacity: Batch =
      new Batch(() => self.asJava.batchReservingCapacity())

    /** An immutable command chain plan using tmux's evolving current target. */
    def chain: CommandChain = new CommandChain(() => self.asJava.chain())

    /** An immutable command chain plan that reserves shared-wait capacity while
      * running.
      */
    def chainReservingCapacity: CommandChain =
      new CommandChain(() => self.asJava.chainReservingCapacity())

    /** Runs a raw tmux command given as an argument sequence, returning its
      * exit status, stdout, and stderr without raising on a nonzero exit code.
      *
      * @throws java.lang.IllegalArgumentException
      *   if `argv` is empty
      * @throws io.github.libtmux.exception.LibTmuxException
      *   if tmux cannot be reached or the transport fails
      */
    @targetName("cmdSeq")
    def cmd(argv: Seq[String]): CommandResult = {
      require(argv.nonEmpty, "argv must not be empty")
      CommandResult.wrap(self.asJava.cmd(argv.asJava))
    }

    /** Runs a raw tmux command given as an argument sequence, bounded by
      * `timeout`, returning its exit status, stdout, and stderr without raising
      * on a nonzero exit code.
      *
      * @throws java.lang.IllegalArgumentException
      *   if `argv` is empty
      * @throws io.github.libtmux.exception.LibTmuxException
      *   if tmux cannot be reached, times out, or the transport fails
      */
    @targetName("cmdSeqWithTimeout")
    def cmd(argv: Seq[String], timeout: FiniteDuration): CommandResult = {
      require(argv.nonEmpty, "argv must not be empty")
      CommandResult.wrap(self.asJava.cmd(argv.asJava, timeout.toJava))
    }

    /** Runs a raw tmux command given as a command name and arguments, returning
      * its exit status, stdout, and stderr without raising on a nonzero exit
      * code.
      *
      * @throws io.github.libtmux.exception.LibTmuxException
      *   if tmux cannot be reached or the transport fails
      */
    def cmd(command: String, arguments: String*): CommandResult =
      CommandResult.wrap(self.asJava.cmd((command +: arguments).asJava))

    /** Runs a raw tmux command given as a command name and arguments, bounded
      * by `timeout`, returning its exit status, stdout, and stderr without
      * raising on a nonzero exit code. `timeout` precedes `command` because
      * Scala requires varargs in final position.
      *
      * @throws io.github.libtmux.exception.LibTmuxException
      *   if tmux cannot be reached, times out, or the transport fails
      */
    def cmd(
        timeout: FiniteDuration,
        command: String,
        arguments: String*
    ): CommandResult =
      CommandResult.wrap(
        self.asJava.cmd((command +: arguments).asJava, timeout.toJava)
      )

    /** Runs a raw tmux command given as an argument sequence.
      *
      * @throws java.lang.IllegalArgumentException
      *   if `argv` is empty
      * @throws io.github.libtmux.exception.LibTmuxException
      *   if tmux reported a nonzero exit, cannot be reached, or the transport
      *   fails
      */
    @targetName("runSeq")
    def run(argv: Seq[String]): CommandResult = {
      require(argv.nonEmpty, "argv must not be empty")
      CommandResult.wrap(self.asJava.run(argv.asJava))
    }

    /** Runs a raw tmux command given as an argument sequence, bounded by
      * `timeout`.
      *
      * @throws java.lang.IllegalArgumentException
      *   if `argv` is empty
      * @throws io.github.libtmux.exception.LibTmuxException
      *   if tmux reported a nonzero exit, cannot be reached, times out, or the
      *   transport fails
      */
    @targetName("runSeqWithTimeout")
    def run(argv: Seq[String], timeout: FiniteDuration): CommandResult = {
      require(argv.nonEmpty, "argv must not be empty")
      CommandResult.wrap(self.asJava.within(timeout.toJava).run(argv.asJava))
    }

    /** Runs a raw tmux command given as a command name and arguments.
      *
      * @throws io.github.libtmux.exception.LibTmuxException
      *   if tmux reported a nonzero exit, cannot be reached, or the transport
      *   fails
      */
    def run(command: String, arguments: String*): CommandResult =
      CommandResult.wrap(self.asJava.run((command +: arguments).asJava))

    /** Runs a raw tmux command given as a command name and arguments, bounded
      * by `timeout`. `timeout` precedes `command` because Scala requires
      * varargs in final position.
      *
      * @throws io.github.libtmux.exception.LibTmuxException
      *   if tmux reported a nonzero exit, cannot be reached, times out, or the
      *   transport fails
      */
    def run(
        timeout: FiniteDuration,
        command: String,
        arguments: String*
    ): CommandResult =
      CommandResult.wrap(
        self.asJava.within(timeout.toJava).run((command +: arguments).asJava)
      )

    /** One of tmux's wait-for channels, named once. */
    def channel(name: String): Channel =
      Channel.wrap(self.asJava.channel(name))

    /** A control-mode client on `session`, refused by a tmux other than the one
      * that captured it.
      *
      * @throws io.github.libtmux.exception.UnsupportedFeatureException
      *   if the server does not support managed control mode (tmux 3.7+)
      * @throws io.github.libtmux.exception.TargetGoneException
      *   if `session` or the captured daemon is gone
      * @throws io.github.libtmux.exception.LibTmuxException
      *   if control attach fails or times out
      */
    def control(session: Session): ControlClient =
      ControlClient.wrap(self.asJava.control(session.asJava))

    /** As [[control(session:io\.github\.libtmux\.scaladsl\.Session)* control]],
      * with an explicit attach timeout.
      *
      * @throws io.github.libtmux.exception.UnsupportedFeatureException
      *   if the server does not support managed control mode (tmux 3.7+)
      * @throws io.github.libtmux.exception.TargetGoneException
      *   if `session` or the captured daemon is gone
      * @throws io.github.libtmux.exception.LibTmuxException
      *   if control attach fails or times out
      */
    def control(session: Session, timeout: FiniteDuration): ControlClient =
      ControlClient.wrap(self.asJava.control(session.asJava, timeout.toJava))
  }
}
