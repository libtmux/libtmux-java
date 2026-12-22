package io.github.libtmux.scaladsl.catseffect

import io.github.libtmux.CommandChain as JavaCommandChain
import io.github.libtmux.scaladsl.{BatchResult, Layout, WindowLayout}
import scala.jdk.CollectionConverters.*

/** An immutable plan using tmux's evolving current target. Construction does no
  * tmux I/O; each `run` builds a fresh Java chain from `create` and dispatches
  * it through `Execution`. Plans compare by reference identity because each is
  * bound to a server factory.
  */
final class CommandChain[F[_]] private[catseffect] (
    create: () => JavaCommandChain,
    execution: Execution[F],
    steps: Vector[JavaCommandChain => JavaCommandChain] = Vector.empty,
    reserveWaitCapacity: Boolean = false
) {
  private def append(
      fn: JavaCommandChain => JavaCommandChain
  ): CommandChain[F] =
    new CommandChain(create, execution, steps :+ fn, reserveWaitCapacity)

  /** Appends a `new-window` step named `name`. */
  def newWindow(name: String): CommandChain[F] = append(_.newWindow(name))

  /** Appends a `rename-window` step to `name`. */
  def renameWindow(name: String): CommandChain[F] = append(_.renameWindow(name))

  /** Appends a horizontal split step. */
  def splitLeftRight: CommandChain[F] = append(_.splitLeftRight())

  /** Appends a vertical split step. */
  def splitTopBottom: CommandChain[F] = append(_.splitTopBottom())

  /** Appends a `send-keys` line step. */
  def sendLine(command: String): CommandChain[F] = append(_.sendLine(command))

  /** Appends a layout selection step using a built-in [[Layout]]. Validation
    * runs inside `F` during `run` so plan construction stays pure.
    */
  def arrange(layout: Layout): CommandChain[F] =
    append(_.arrange(layout.asJava))

  /** Appends a layout selection step using a [[WindowLayout]]. Validation runs
    * inside `F` during `run` so plan construction stays pure.
    */
  def arrange(layout: WindowLayout): CommandChain[F] =
    append(_.arrange(layout.asJava))

  /** Appends a layout selection step. Validation runs inside `F` during `run`
    * so plan construction stays pure.
    */
  def arrange(layout: String): CommandChain[F] =
    append(_.arrange(layout))

  /** Appends a raw tmux command vector.
    *
    * @throws java.lang.IllegalArgumentException
    *   if `argv` is empty
    */
  def step(argv: Seq[String]): CommandChain[F] = {
    require(argv.nonEmpty, "a step has no command")
    val copied = argv.toVector.asJava
    append(_.`then`(copied))
  }

  /** Appends a raw tmux command given as a command name and arguments. */
  def step(command: String, arguments: String*): CommandChain[F] =
    step(command +: arguments)

  /** Number of steps queued in this plan. */
  def size: Int = steps.size

  /** Runs every queued step in order through `Execution`.
    *
    * @throws io.github.libtmux.exception.ServerClosedException
    *   raised in `F` — if this server scope is closed
    * @throws java.lang.IllegalArgumentException
    *   raised in `F` — if a queued layout specification is invalid
    * @throws io.github.libtmux.exception.UnsupportedFeatureException
    *   raised in `F` — if a queued layout is unsupported by the running tmux
    *   version
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if tmux fails before returning a batch result
    */
  def run: F[BatchResult] = {
    def exec =
      BatchResult.wrap(
        steps.foldLeft(create())((chain, fn) => fn(chain)).run()
      )
    if (reserveWaitCapacity) execution.waiting(exec) else execution(exec)
  }

  override def toString: String = s"CommandChain(steps=$size)"
}

object CommandChain {
  given [F[_]]: CanEqual[CommandChain[F], CommandChain[F]] = CanEqual.derived
}
