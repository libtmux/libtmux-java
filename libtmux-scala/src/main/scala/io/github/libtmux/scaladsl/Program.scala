package io.github.libtmux.scaladsl

import io.github.libtmux.{
  Dimensions,
  Program as JavaProgram,
  ProgramExit,
  ProgramSpec as JavaSpec,
  ServerLaunch
}
import java.nio.file.Path
import scala.concurrent.duration.FiniteDuration
import scala.jdk.CollectionConverters.*
import scala.jdk.DurationConverters.*

/** An application owner suitable for `Using.resource`. Closing it ends its
  * session and any private server it owns.
  */
opaque type Program <: AutoCloseable = JavaProgram

object Program {

  /** A literal executable and its arguments, with optional launch overrides. */
  final case class Spec(
      executable: String,
      arguments: Seq[String] = Seq.empty,
      directory: Option[Path] = None,
      environment: Map[String, String] = Map.empty,
      size: Option[Dimensions] = None
  ) {
    private[Program] def asJava: JavaSpec = {
      val builder = JavaSpec
        .builder(executable)
        .args(arguments.asJava)
        .environment(environment.asJava)
      directory.foreach(builder.in)
      size.foreach(builder.sized)
      builder.build()
    }
  }

  /** The exit observation and visible screen left by an owning run. */
  final case class Result(exit: ProgramExit, screen: Vector[String])

  /** Starts a program and owns its private tmux server. */
  def start(
      spec: Spec,
      launch: ServerLaunch = ServerLaunch.builder().build()
  ): Program =
    JavaProgram.start(launch, spec.asJava)

  /** Starts a program in its own session on the borrowed server. */
  def start(server: Server, spec: Spec): Program =
    JavaProgram.start(server.asJava, spec.asJava)

  /** Runs a program, reads its visible screen and closes the owner before
    * returning. Timeout bounds exit observation.
    */
  def run(
      spec: Spec,
      timeout: FiniteDuration,
      launch: ServerLaunch = ServerLaunch.builder().build()
  ): Result = {
    val result = JavaProgram.run(launch, spec.asJava, timeout.toJava)
    Result(result.exit(), result.screen().asScala.toVector)
  }

  extension (self: Program) {

    /** The existing pane handle for literal input and rendered screen reads. */
    def pane: Pane = Pane.wrap(self.pane())

    /** Blocks the caller while observing exit. Interruption and timeout leave
      * the application under its owner.
      */
    def awaitExit(timeout: FiniteDuration): ProgramExit =
      self.awaitExit(timeout.toJava)

    /** The underlying Java owner. */
    def asJava: JavaProgram = self
  }
}
