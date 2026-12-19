package io.github.libtmux.scaladsl.cats

import _root_.cats.effect.{Async, Resource}
import io.github.libtmux.{Program as JavaProgram, ProgramExit, ServerLaunch}
import io.github.libtmux.scaladsl as direct
import io.github.libtmux.scaladsl.server
import scala.concurrent.duration.FiniteDuration

/** Owns an application for the lifetime of its `Resource`. */
final class Program[F[_]] private[cats] (
    underlying: direct.Program,
    server: Server[F]
) {

  /** The existing pane handle, with operations running in `F`. */
  val pane: Pane[F] = server.pane(underlying.pane)

  /** Observes exit through the server's bounded wait policy. Cancelling this
    * effect leaves the application and its scope alive.
    */
  def awaitExit(timeout: FiniteDuration): F[ProgramExit] =
    server.execution.waiting(underlying.awaitExit(timeout))

  /** The underlying Java owner. Its lifetime belongs to the resource. */
  def asJava: JavaProgram = underlying.asJava
}

object Program {

  /** Runs a program on a private tmux server. Cancellation of `use` awaits
    * release of the program and server.
    */
  def start[F[_]: Async](
      spec: direct.Program.Spec,
      launch: ServerLaunch = ServerLaunch.builder().build()
  ): Resource[F, Program[F]] =
    for {
      execution <- Execution.resource[F](4)
      owner <- owned(execution)(direct.Program.start(spec, launch))
    } yield new Program(owner, new Server(owner.pane.server, execution))

  private[cats] def owned[F[_]: Async](execution: Execution[F])(
      acquire: => direct.Program
  ): Resource[F, direct.Program] =
    Resource.make(execution(acquire))(owner => execution.release(owner.close()))
}
