package io.github.libtmux.scaladsl.cats

import _root_.cats.effect.{Async, Resource}
import io.github.libtmux.{Server => JavaServer, ServerConfig, ServerLaunch}
import io.github.libtmux.scaladsl as direct

/** A tmux server whose operations run in the effect type `F`.
  *
  * Acquire it with [[Server.resource]], or borrow a Java client with
  * [[Server.fromJava]]. Releasing the `Resource` cancels this scope's
  * operations and closes an owned client. Cancellation does not roll back
  * commands already sent to tmux, and closing the client does not stop the tmux
  * server.
  */
final class Server[F[_]] private[cats] (
    private[cats] val underlying: direct.Server,
    private[cats] val execution: Execution[F]
)(implicit F: Async[F]) {

  /** The Java client this wraps: the one escape hatch, as on every handle. */
  val asJava: JavaServer = underlying.asJava

  /** Starts an application in a session this resource owns. Release removes the
    * application and leaves this server and its other sessions available.
    */
  def program(spec: direct.Program.Spec): Resource[F, Program[F]] =
    Program.owned(execution)(direct.Program.start(underlying, spec)).map {
      owner =>
        new Program(owner, this)
    }

  private[cats] def session(value: direct.Session): Session[F] =
    new Session(value, this)
  private[cats] def window(value: direct.Window): Window[F] =
    new Window(value, this)
  private[cats] def pane(value: direct.Pane): Pane[F] = new Pane(value, this)
  private[cats] def client(value: direct.Client): Client[F] =
    new Client(value, this)
}

object Server {

  /** Owns a Java client, with one to four simultaneous facade calls. Release
    * cancels queued and running operations before closing the client.
    */
  def resource[F[_]: Async](
      config: ServerConfig,
      maxConcurrentCalls: Int = 4
  ): Resource[F, Server[F]] = {
    val F = Async[F]
    for {
      _ <- Resource.eval(
        F.delay(
          require(
            maxConcurrentCalls >= 1 && maxConcurrentCalls <= 4,
            "owned client capacity must be between one and four calls"
          )
        )
      )
      server <- Resource.make(F.interruptible(direct.Server.open(config)))(
        server => F.interruptible(server.close())
      )
      execution <- Execution.resource[F](maxConcurrentCalls)
    } yield new Server(server, execution)
  }

  /** Starts a private tmux server and owns it: release ends tmux, removes its
    * directory and fails if the server still answers. As [[resource]] for the
    * facade's operation bound and cancellation.
    */
  def start[F[_]: Async](
      launch: ServerLaunch = ServerLaunch.builder().build(),
      maxConcurrentCalls: Int = 4
  ): Resource[F, Server[F]] = {
    val F = Async[F]
    for {
      _ <- Resource.eval(
        F.delay(
          require(
            maxConcurrentCalls >= 1 && maxConcurrentCalls <= 4,
            "owned client capacity must be between one and four calls"
          )
        )
      )
      server <- Resource.make(F.interruptible(direct.Server.start(launch)))(
        server => F.interruptible(server.close())
      )
      execution <- Execution.resource[F](maxConcurrentCalls)
    } yield new Server(server, execution)
  }

  /** Borrows Java without closing it. The bound covers this facade only;
    * transport capacity and interruption remain the owner's responsibility.
    *
    * `direct.Server` is opaque, so a borrowed handle and an owned one are the
    * same runtime object. Release here tears down only this scope's own
    * `Execution` (its semaphores and supervised fibers); it never calls
    * `close()` on the borrowed handle, which is `resource`'s job alone.
    */
  def fromJava[F[_]: Async](
      java: JavaServer,
      maxConcurrentCalls: Int = 4
  ): Resource[F, Server[F]] =
    for {
      server <- Resource.eval(
        Async[F].interruptible(direct.Server.fromJava(java))
      )
      execution <- Execution.resource[F](maxConcurrentCalls)
    } yield new Server(server, execution)

  // Handwritten, not generated: ScalaCodegen.catsForwards skips batch()/chain() so a Cats caller
  // gets Execution's admission bound and cancellation safety instead of a raw Java Batch/
  // CommandChain's eager, uninterruptible run().
  extension [F[_]](self: Server[F])(using F: Async[F]) {

    /** An immutable batch plan; each run dispatches a fresh Java `Batch`
      * through this server's `Execution`.
      */
    def batch: Batch[F] =
      new Batch(() => self.underlying.asJava.batch(), self.execution)

    /** An immutable chain plan using tmux's evolving current target; each run
      * dispatches a fresh Java `CommandChain` through this server's
      * `Execution`.
      */
    def chain: CommandChain[F] =
      new CommandChain(() => self.underlying.asJava.chain(), self.execution)

    /** One of tmux's wait-for channels, named once. */
    def channel(name: String): Channel[F] =
      new Channel(self.underlying.asJava.channel(name), self.execution)
  }
}
