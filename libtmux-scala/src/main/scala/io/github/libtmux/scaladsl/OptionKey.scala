package io.github.libtmux.scaladsl

import io.github.libtmux.OptionKey as JavaOptionKey

/** A tmux option key typed with unboxed Scala types (`Int`, `Boolean`,
  * `String`), delegating parsing and formatting to Java's
  * [[io.github.libtmux.OptionKey]].
  *
  * @param name
  *   the tmux option name, such as `"history-limit"`
  */
final class OptionKey[T] private (
    val name: String,
    private val raw: JavaOptionKey[?],
    private[scaladsl] val read: io.github.libtmux.Options => Option[T],
    private[scaladsl] val write: (io.github.libtmux.Options, T) => Unit,
    private[scaladsl] val format: T => String,
    private val valueKind: OptionKey.ValueKind
) {

  /** The underlying Java `io.github.libtmux.OptionKey`. */
  def asJava: JavaOptionKey[?] = raw

  override def equals(other: Any): Boolean = other match {
    case that: OptionKey[?] =>
      name == that.name && valueKind == that.valueKind
    case _ => false
  }
  override def hashCode(): Int = (name, valueKind).hashCode()
  override def toString: String = s"OptionKey[$name]"
}

object OptionKey {

  private sealed trait ValueKind
  private object ValueKind {
    case object StringKind extends ValueKind
    case object IntKind extends ValueKind
    case object BooleanKind extends ValueKind
    final case class JavaKind(key: JavaOptionKey[?]) extends ValueKind

    given CanEqual[ValueKind, ValueKind] = CanEqual.derived
  }

  given [T]: CanEqual[OptionKey[T], OptionKey[T]] = CanEqual.derived
  given booleanBoxedCanEqual
      : CanEqual[OptionKey[Boolean], OptionKey[java.lang.Boolean]] =
    CanEqual.derived
  given boxedBooleanCanEqual
      : CanEqual[OptionKey[java.lang.Boolean], OptionKey[Boolean]] =
    CanEqual.derived
  given intBoxedCanEqual
      : CanEqual[OptionKey[Int], OptionKey[java.lang.Integer]] =
    CanEqual.derived
  given boxedIntCanEqual
      : CanEqual[OptionKey[java.lang.Integer], OptionKey[Int]] =
    CanEqual.derived

  /** Wraps a Java `io.github.libtmux.OptionKey` as a Scala `OptionKey`.
    *
    * Wrapping any of the six Java preset constants (`HISTORY_LIMIT`,
    * `BASE_INDEX`, `ESCAPE_TIME`, `MOUSE`, `AUTOMATIC_RENAME`,
    * `SYNCHRONIZE_PANES`) produces a key equal (with matching `hashCode`) to
    * the corresponding Scala preset constant. Custom Java keys compare by their
    * Java key instance.
    */
  def fromJava[T](java: JavaOptionKey[T]): OptionKey[T] = {
    val kind: ValueKind =
      if (
        (java eq JavaOptionKey.HISTORY_LIMIT) ||
        (java eq JavaOptionKey.BASE_INDEX) ||
        (java eq JavaOptionKey.ESCAPE_TIME)
      ) ValueKind.IntKind
      else if (
        (java eq JavaOptionKey.MOUSE) ||
        (java eq JavaOptionKey.AUTOMATIC_RENAME) ||
        (java eq JavaOptionKey.SYNCHRONIZE_PANES)
      ) ValueKind.BooleanKind
      else ValueKind.JavaKind(java)
    new OptionKey[T](
      java.name(),
      java,
      opts => scala.jdk.OptionConverters.RichOptional(opts.get(java)).toScala,
      (opts, value) => opts.set(java, value),
      formatJavaValue,
      kind
    )
  }

  /** Lines of scrollback a pane keeps. A session option. */
  val HistoryLimit: OptionKey[Int] =
    int("history-limit", JavaOptionKey.HISTORY_LIMIT)

  /** The index a session's first window gets. A session option. */
  val BaseIndex: OptionKey[Int] = int("base-index", JavaOptionKey.BASE_INDEX)

  /** How long tmux waits after an escape to check for a key sequence. */
  val EscapeTime: OptionKey[Int] =
    int("escape-time", JavaOptionKey.ESCAPE_TIME)

  /** Whether the mouse is captured. A session option. */
  val Mouse: OptionKey[Boolean] = boolean("mouse", JavaOptionKey.MOUSE)

  /** Whether a window renames itself after what its pane runs. */
  val AutomaticRename: OptionKey[Boolean] =
    boolean("automatic-rename", JavaOptionKey.AUTOMATIC_RENAME)

  /** Whether keys typed into one pane go to every pane in the window. */
  val SynchronizePanes: OptionKey[Boolean] =
    boolean("synchronize-panes", JavaOptionKey.SYNCHRONIZE_PANES)

  private[scaladsl] def formatJavaValue(value: Any): String =
    java.util.Objects.requireNonNull(value, "value") match {
      case b: Boolean => if (b) "on" else "off"
      case i: Int     => i.toString
      case s: String  => s
      case other      =>
        throw new IllegalArgumentException(
          s"unsupported Java OptionKey value type: ${other.getClass.getName}"
        )
    }

  /** Defines a string-valued option key named `name`. */
  def string(name: String): OptionKey[String] = {
    val raw = JavaOptionKey.text(name)
    new OptionKey[String](
      name,
      raw,
      opts => scala.jdk.OptionConverters.RichOptional(opts.get(raw)).toScala,
      (opts, value) => opts.set(raw, value),
      identity,
      ValueKind.StringKind
    )
  }

  /** Defines an unboxed `Int`-valued option key named `name`. */
  def int(name: String): OptionKey[Int] =
    int(name, JavaOptionKey.number(name))

  private def int(
      name: String,
      raw: JavaOptionKey[java.lang.Integer]
  ): OptionKey[Int] = {
    val read: io.github.libtmux.Options => Option[Int] = opts =>
      scala.jdk.OptionConverters
        .RichOptional(opts.get(raw))
        .toScala
        .map(_.intValue())
    new OptionKey[Int](
      name,
      raw,
      read,
      (opts, value) => opts.set(raw, Integer.valueOf(value)),
      _.toString,
      ValueKind.IntKind
    )
  }

  /** Defines an unboxed `Boolean`-valued option key named `name`. */
  def boolean(name: String): OptionKey[Boolean] =
    boolean(name, JavaOptionKey.flag(name))

  private def boolean(
      name: String,
      raw: JavaOptionKey[java.lang.Boolean]
  ): OptionKey[Boolean] = {
    val read: io.github.libtmux.Options => Option[Boolean] = opts =>
      scala.jdk.OptionConverters
        .RichOptional(opts.get(raw))
        .toScala
        .map(_.booleanValue())
    new OptionKey[Boolean](
      name,
      raw,
      read,
      (opts, value) => opts.set(raw, java.lang.Boolean.valueOf(value)),
      value => if (value) "on" else "off",
      ValueKind.BooleanKind
    )
  }
}
