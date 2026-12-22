package io.github.libtmux.scaladsl

import io.github.libtmux.batch.Batch as JavaBatch
import scala.jdk.CollectionConverters.*

/** An immutable batch plan. Each `add` returns a new value holding one more
  * command vector; each `run` builds a fresh Java `Batch` from `create`, while
  * [[length]] computes the encoded byte length purely without calling `create`.
  * Plans compare by reference identity because each is bound to a server
  * factory.
  */
final class Batch private[scaladsl] (
    create: () => JavaBatch,
    operations: Vector[Vector[String]] = Vector.empty
) {

  /** Returns a new plan with `argv` appended.
    *
    * @throws java.lang.IllegalArgumentException
    *   if `argv` is empty
    */
  def add(argv: Seq[String]): Batch = {
    require(argv.nonEmpty, "an operation has no command")
    new Batch(create, operations :+ argv.toVector)
  }

  /** Returns a new plan with `command` and `arguments` appended. */
  def add(command: String, arguments: String*): Batch =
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

  /** Encoded tmux command length for this plan, computed locally without tmux
    * I/O and cached for this immutable plan.
    */
  def length: Int = cachedLength

  /** Runs every queued operation in order on a fresh Java batch.
    *
    * @throws io.github.libtmux.exception.LibTmuxException
    *   if tmux fails before returning a batch result
    */
  def run(): BatchResult = BatchResult.wrap(build().run())

  private def build(): JavaBatch = {
    val batch = create()
    operations.foreach(argv => batch.add(argv.asJava))
    batch
  }

  override def toString: String = s"Batch(operations=$size)"
}

object Batch {
  given CanEqual[Batch, Batch] = CanEqual.derived
}
