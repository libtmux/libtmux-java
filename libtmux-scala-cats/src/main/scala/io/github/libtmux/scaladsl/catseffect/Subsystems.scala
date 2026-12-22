package io.github.libtmux.scaladsl.catseffect

import cats.{Hash, Show}

/** Read and update tmux hooks through the owning [[server]].
  *
  * Operations run in the effect type `F`. Use [[asJava]] to access the Java
  * hook API directly.
  */
final class Hooks[F[_]] private[catseffect] (
    private[catseffect] val underlying: io.github.libtmux.Hooks,
    val server: Server[F]
) {
  override def equals(other: Any): Boolean = other match {
    case that: Hooks[?] => underlying.equals(that.underlying)
    case _              => false
  }
  override def hashCode(): Int = underlying.hashCode()
  override def toString: String = underlying.toString

  /** The Java handle this wraps: the one escape hatch, as on every handle. */
  def asJava: io.github.libtmux.Hooks = underlying
}

object Hooks extends generated.HooksOps {
  given [F[_]]: CanEqual[Hooks[F], Hooks[F]] = CanEqual.derived
  given [F[_]]: (Hash[Hooks[F]] & Show[Hooks[F]]) = Instances.derived
}

/** Read and update options on the server, session, window, or pane that owns
  * this handle.
  */
final class Options[F[_]] private[catseffect] (
    private[catseffect] val underlying: io.github.libtmux.Options,
    val server: Server[F]
) {
  override def equals(other: Any): Boolean = other match {
    case that: Options[?] => underlying.equals(that.underlying)
    case _                => false
  }
  override def hashCode(): Int = underlying.hashCode()
  override def toString: String = underlying.toString

  /** The Java handle this wraps: the one escape hatch, as on every handle. */
  def asJava: io.github.libtmux.Options = underlying
}

object Options extends generated.OptionsOps {
  given [F[_]]: CanEqual[Options[F], Options[F]] = CanEqual.derived
  given [F[_]]: (Hash[Options[F]] & Show[Options[F]]) = Instances.derived

  /** String-keyed and typed [[OptionKey]] overloads share one extension block
    * so Scala 3 overload resolution sees both forms together.
    */
  extension [F[_]](self: Options[F]) {

    /** The value in effect at this scope, inherited from a parent scope when
      * this one does not set it.
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails to read the option
      */
    def get(name: String): F[Option[String]] =
      self.server.execution(
        _root_.scala.jdk.OptionConverters
          .RichOptional(self.underlying.get(name))
          .toScala
      )

    /** As `get(String)`, read as the Scala key's unboxed type.
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails to read or parse the option
      */
    def get[T](key: io.github.libtmux.scaladsl.OptionKey[T]): F[Option[T]] =
      self.server.execution(key.read(self.underlying))

    /** Java-interop overload of `get(OptionKey)` accepting a Java
      * `io.github.libtmux.OptionKey`. Prefer
      * [[io.github.libtmux.scaladsl.OptionKey]] in Scala code.
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails to read or parse the option
      */
    def get[T](key: io.github.libtmux.OptionKey[T]): F[Option[T]] =
      self.server.execution(
        _root_.scala.jdk.OptionConverters
          .RichOptional(self.underlying.get(key))
          .toScala
      )

    /** Sets one option at this scope.
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails to set the option
      */
    def set(name: String, value: String): F[Unit] =
      self.server.execution(self.underlying.set(name, value))

    /** As `set(String, String)`, written using the Scala key's type.
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails to set the option
      */
    def set[T](
        key: io.github.libtmux.scaladsl.OptionKey[T],
        value: T
    ): F[Unit] =
      self.server.execution(key.write(self.underlying, value))

    /** Java-interop overload of `set(OptionKey, T)` accepting a Java
      * `io.github.libtmux.OptionKey`. Prefer
      * [[io.github.libtmux.scaladsl.OptionKey]] in Scala code.
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails to set the option
      */
    def set[T](key: io.github.libtmux.OptionKey[T], value: T): F[Unit] =
      self.server.execution(self.underlying.set(key, value))

    /** Sets `name` only if this scope does not already set it (`set-option
      * -o`), returning `true` when set and `false` if already present at this
      * scope.
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails to set the option
      */
    def setIfAbsent(name: String, value: String): F[Boolean] =
      self.server.execution(self.underlying.setIfAbsent(name, value))

    /** Sets `key` only if this scope does not already set it (`set-option -o`),
      * returning `true` when set and `false` if already present at this scope.
      *
      * @throws java.lang.IllegalArgumentException
      *   raised in `F` — if `key` was wrapped with
      *   [[io.github.libtmux.scaladsl.OptionKey.fromJava]] and `value` is not a
      *   `Boolean`, `Int`, or `String`
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails to set the option
      */
    def setIfAbsent[T](
        key: io.github.libtmux.scaladsl.OptionKey[T],
        value: T
    ): F[Boolean] =
      self.server.execution(
        self.underlying.setIfAbsent(key.name, key.format(value))
      )

    /** Java-interop overload of `setIfAbsent(OptionKey, T)` accepting a Java
      * `io.github.libtmux.OptionKey`. Prefer
      * [[io.github.libtmux.scaladsl.OptionKey]] in Scala code.
      *
      * @throws java.lang.IllegalArgumentException
      *   raised in `F` — if `value` is not a `Boolean`, `Integer`, or `String`
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails to set the option
      */
    def setIfAbsent[T](
        key: io.github.libtmux.OptionKey[T],
        value: T
    ): F[Boolean] =
      self.server.execution(
        self.underlying.setIfAbsent(
          key.name(),
          io.github.libtmux.scaladsl.OptionKey.formatJavaValue(value)
        )
      )

    /** Unsets `name` at this scope so any inherited value takes effect.
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails to unset the option
      */
    def unset(name: String): F[Unit] =
      self.server.execution(self.underlying.unset(name))

    /** Unsets `key` at this scope so any inherited value takes effect.
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails to unset the option
      */
    def unset(key: io.github.libtmux.scaladsl.OptionKey[?]): F[Unit] =
      self.server.execution(self.underlying.unset(key.name))

    /** Java-interop overload of `unset(OptionKey)` accepting a Java
      * `io.github.libtmux.OptionKey`. Prefer
      * [[io.github.libtmux.scaladsl.OptionKey]] in Scala code.
      *
      * @throws io.github.libtmux.exception.ServerClosedException
      *   raised in `F` — if this server scope is closed
      * @throws io.github.libtmux.exception.LibTmuxException
      *   raised in `F` — if tmux fails to unset the option
      */
    def unset(key: io.github.libtmux.OptionKey[?]): F[Unit] =
      self.server.execution(self.underlying.unset(key.name()))
  }
}

/** Run shell commands through tmux in the effect type `F`. */
final class Shell[F[_]] private[catseffect] (
    private[catseffect] val underlying: io.github.libtmux.Shell,
    val server: Server[F]
) {
  override def equals(other: Any): Boolean = other match {
    case that: Shell[?] => underlying.equals(that.underlying)
    case _              => false
  }
  override def hashCode(): Int = underlying.hashCode()
  override def toString: String = underlying.toString

  /** The Java handle this wraps: the one escape hatch, as on every handle. */
  def asJava: io.github.libtmux.Shell = underlying
}

object Shell extends generated.ShellOps {
  given [F[_]]: CanEqual[Shell[F], Shell[F]] = CanEqual.derived
  given [F[_]]: (Hash[Shell[F]] & Show[Shell[F]]) = Instances.derived
}

/** Inspect the commands supported by the selected tmux executable. */
final class Commands[F[_]] private[catseffect] (
    private[catseffect] val underlying: io.github.libtmux.Commands,
    val server: Server[F]
) {
  override def equals(other: Any): Boolean = other match {
    case that: Commands[?] => underlying.equals(that.underlying)
    case _                 => false
  }
  override def hashCode(): Int = underlying.hashCode()
  override def toString: String = underlying.toString

  /** The Java handle this wraps: the one escape hatch, as on every handle. */
  def asJava: io.github.libtmux.Commands = underlying
}

object Commands extends generated.CommandsOps {
  given [F[_]]: CanEqual[Commands[F], Commands[F]] = CanEqual.derived
  given [F[_]]: (Hash[Commands[F]] & Show[Commands[F]]) = Instances.derived
}

/** Read, create, and remove the server's paste buffers. */
final class Buffers[F[_]] private[catseffect] (
    private[catseffect] val underlying: io.github.libtmux.Buffers,
    val server: Server[F]
) {
  override def equals(other: Any): Boolean = other match {
    case that: Buffers[?] => underlying.equals(that.underlying)
    case _                => false
  }
  override def hashCode(): Int = underlying.hashCode()
  override def toString: String = underlying.toString

  /** The Java handle this wraps: the one escape hatch, as on every handle. */
  def asJava: io.github.libtmux.Buffers = underlying
}

object Buffers extends generated.BuffersOps {
  given [F[_]]: CanEqual[Buffers[F], Buffers[F]] = CanEqual.derived
  given [F[_]]: (Hash[Buffers[F]] & Show[Buffers[F]]) = Instances.derived
}

/** Read and update environment variables for processes started by tmux. */
final class Environment[F[_]] private[catseffect] (
    private[catseffect] val underlying: io.github.libtmux.Environment,
    val server: Server[F]
) {
  override def equals(other: Any): Boolean = other match {
    case that: Environment[?] => underlying.equals(that.underlying)
    case _                    => false
  }
  override def hashCode(): Int = underlying.hashCode()
  override def toString: String = underlying.toString

  /** The Java handle this wraps: the one escape hatch, as on every handle. */
  def asJava: io.github.libtmux.Environment = underlying
}

object Environment extends generated.EnvironmentOps {
  given [F[_]]: CanEqual[Environment[F], Environment[F]] = CanEqual.derived
  given [F[_]]: (Hash[Environment[F]] & Show[Environment[F]]) =
    Instances.derived
}

/** Read messages recorded by the tmux server. */
final class MessageLog[F[_]] private[catseffect] (
    private[catseffect] val underlying: io.github.libtmux.MessageLog,
    val server: Server[F]
) {
  override def equals(other: Any): Boolean = other match {
    case that: MessageLog[?] => underlying.equals(that.underlying)
    case _                   => false
  }
  override def hashCode(): Int = underlying.hashCode()
  override def toString: String = underlying.toString

  /** The Java handle this wraps: the one escape hatch, as on every handle. */
  def asJava: io.github.libtmux.MessageLog = underlying
}

object MessageLog extends generated.MessageLogOps {
  given [F[_]]: CanEqual[MessageLog[F], MessageLog[F]] = CanEqual.derived
  given [F[_]]: (Hash[MessageLog[F]] & Show[MessageLog[F]]) =
    Instances.derived
}

/** Read and clear the server's command-prompt history. */
final class Prompt[F[_]] private[catseffect] (
    private[catseffect] val underlying: io.github.libtmux.Prompt,
    val server: Server[F]
) {
  override def equals(other: Any): Boolean = other match {
    case that: Prompt[?] => underlying.equals(that.underlying)
    case _               => false
  }
  override def hashCode(): Int = underlying.hashCode()
  override def toString: String = underlying.toString

  /** The Java handle this wraps: the one escape hatch, as on every handle. */
  def asJava: io.github.libtmux.Prompt = underlying
}

object Prompt extends generated.PromptOps {
  given [F[_]]: CanEqual[Prompt[F], Prompt[F]] = CanEqual.derived
  given [F[_]]: (Hash[Prompt[F]] & Show[Prompt[F]]) = Instances.derived
}

/** Read and update bindings in tmux key tables. */
final class Keys[F[_]] private[catseffect] (
    private[catseffect] val underlying: io.github.libtmux.Keys,
    val server: Server[F]
) {
  override def equals(other: Any): Boolean = other match {
    case that: Keys[?] => underlying.equals(that.underlying)
    case _             => false
  }
  override def hashCode(): Int = underlying.hashCode()
  override def toString: String = underlying.toString

  /** The Java handle this wraps: the one escape hatch, as on every handle. */
  def asJava: io.github.libtmux.Keys = underlying
}

object Keys extends generated.KeysOps {
  given [F[_]]: CanEqual[Keys[F], Keys[F]] = CanEqual.derived
  given [F[_]]: (Hash[Keys[F]] & Show[Keys[F]]) = Instances.derived
}
