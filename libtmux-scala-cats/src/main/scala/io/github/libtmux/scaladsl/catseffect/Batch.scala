package io.github.libtmux.scaladsl.catseffect

import io.github.libtmux.batch.Batch as JavaBatch
import io.github.libtmux.scaladsl.BatchResult
import scala.jdk.CollectionConverters.*

/** An immutable batch plan. Construction and [[length]] do no tmux I/O; each
  * `run` builds a fresh Java `Batch` from `create` and dispatches it through
  * `Execution`. Plans compare by reference identity because each is bound to a
  * server factory.
  */
final class Batch[F[_]] private[catseffect] (
    create: () => JavaBatch,
    execution: Execution[F],
    operations: Vector[Vector[String]] = Vector.empty,
    reserveWaitCapacity: Boolean = false
) {

  /** Returns a new plan with `argv` appended.
    *
    * @throws java.lang.IllegalArgumentException
    *   if `argv` is empty
    */
  def add(argv: Seq[String]): Batch[F] = {
    require(argv.nonEmpty, "an operation has no command")
    new Batch(
      create,
      execution,
      operations :+ argv.toVector,
      reserveWaitCapacity
    )
  }

  /** Returns a new plan with `command` and `arguments` appended. */
  def add(command: String, arguments: String*): Batch[F] =
    add(command +: arguments)

  /** Number of operations queued in this plan. */
  def size: Int = operations.size

  private lazy val cachedLength: Int = {
    val probe = new JavaBatch(_ =>
      throw new UnsupportedOperationException("length probe does not dispatch")
    )
    operations.foreach(argv => probe.add(argv.asJava))
    probe.length()
  }

  /** Encoded tmux command length for this plan, computed locally without
    * acquiring an `Execution` permit or performing tmux I/O, and cached for
    * this immutable plan.
    */
  def length: Int = cachedLength

  /** Runs every queued operation in order through `Execution`.
    *
    * @throws io.github.libtmux.exception.ServerClosedException
    *   raised in `F` — if this server scope is closed
    * @throws io.github.libtmux.exception.LibTmuxException
    *   raised in `F` — if tmux fails before returning a batch result
    */
  def run: F[BatchResult] = {
    def exec = BatchResult.wrap(build().run())
    if (reserveWaitCapacity) execution.waiting(exec) else execution(exec)
  }

  private def build(): JavaBatch = {
    val batch = create()
    operations.foreach(argv => batch.add(argv.asJava))
    batch
  }

  override def toString: String = s"Batch(operations=$size)"
}

object Batch {
  given [F[_]]: CanEqual[Batch[F], Batch[F]] = CanEqual.derived
}
