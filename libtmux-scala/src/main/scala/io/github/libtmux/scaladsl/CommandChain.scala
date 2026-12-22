package io.github.libtmux.scaladsl

import io.github.libtmux.CommandChain as JavaCommandChain
import scala.jdk.CollectionConverters.*

/** An immutable command chain plan using tmux's evolving current target. Each
  * `run` builds a fresh Java chain from `create`. Plans compare by reference
  * identity because each is bound to a server factory.
  */
final class CommandChain private[scaladsl] (
    create: () => JavaCommandChain,
    steps: Vector[JavaCommandChain => JavaCommandChain] = Vector.empty
) {
  private def append(
      fn: JavaCommandChain => JavaCommandChain
  ): CommandChain = new CommandChain(create, steps :+ fn)

  /** Appends a `new-window` step named `name`. */
  def newWindow(name: String): CommandChain = append(_.newWindow(name))

  /** Appends a `rename-window` step to `name`. */
  def renameWindow(name: String): CommandChain = append(_.renameWindow(name))

  /** Appends a horizontal split step. */
  def splitLeftRight: CommandChain = append(_.splitLeftRight())

  /** Appends a vertical split step. */
  def splitTopBottom: CommandChain = append(_.splitTopBottom())

  /** Appends a `send-keys` line step. */
  def sendLine(command: String): CommandChain = append(_.sendLine(command))

  /** Appends a layout selection step using a built-in [[Layout]]. */
  def arrange(layout: Layout): CommandChain =
    append(_.arrange(layout.asJava))

  /** Appends a layout selection step using a [[WindowLayout]]. */
  def arrange(layout: WindowLayout): CommandChain =
    append(_.arrange(layout.asJava))

  /** Appends a layout selection step. The layout specification is validated
    * when [[run]] executes.
    */
  def arrange(layout: String): CommandChain =
    append(_.arrange(layout))

  /** Appends a raw tmux command vector.
    *
    * @throws java.lang.IllegalArgumentException
    *   if `argv` is empty
    */
  def step(argv: Seq[String]): CommandChain = {
    require(argv.nonEmpty, "a step has no command")
    val copied = argv.toVector.asJava
    append(_.`then`(copied))
  }

  /** Appends a raw tmux command given as a command name and arguments. */
  def step(command: String, arguments: String*): CommandChain =
    step(command +: arguments)

  /** Number of steps queued in this plan. */
  def size: Int = steps.size

  /** Runs every queued step in order on a fresh Java command chain.
    *
    * @throws java.lang.IllegalArgumentException
    *   if a queued layout specification is invalid
    * @throws io.github.libtmux.exception.UnsupportedFeatureException
    *   if a queued layout is unsupported by the running tmux version
    * @throws io.github.libtmux.exception.LibTmuxException
    *   if tmux fails before returning a batch result
    */
  def run(): BatchResult =
    BatchResult.wrap(
      steps.foldLeft(create())((chain, fn) => fn(chain)).run()
    )

  override def toString: String = s"CommandChain(steps=$size)"
}

object CommandChain {
  given CanEqual[CommandChain, CommandChain] = CanEqual.derived
}
