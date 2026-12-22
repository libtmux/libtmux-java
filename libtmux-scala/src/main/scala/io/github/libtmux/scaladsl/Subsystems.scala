package io.github.libtmux.scaladsl

import io.github.libtmux.{
  Buffers as JavaBuffers,
  Commands as JavaCommands,
  Environment as JavaEnvironment,
  Hooks as JavaHooks,
  Keys as JavaKeys,
  MessageLog as JavaMessageLog,
  OptionKey as JavaOptionKey,
  Options as JavaOptions,
  Prompt as JavaPrompt,
  Shell as JavaShell
}
import scala.jdk.OptionConverters.*

/** Read and update tmux hooks. */
opaque type Hooks = JavaHooks
object Hooks extends generated.HooksOps {
  private[scaladsl] def wrap(java: JavaHooks): Hooks = java
  given CanEqual[Hooks, Hooks] = CanEqual.derived
  extension (self: Hooks) {

    /** The underlying Java `Hooks`. */
    def asJava: JavaHooks = self
  }
}

/** Read and update options on a server, session, window, or pane. */
opaque type Options = JavaOptions
object Options extends generated.OptionsOps {
  private[scaladsl] def wrap(java: JavaOptions): Options = java
  given CanEqual[Options, Options] = CanEqual.derived
  extension (self: Options) {

    /** The underlying Java `Options`. */
    def asJava: JavaOptions = self

    /** The value in effect at this scope, inherited when unset here. */
    def get(name: String): Option[String] = self.asJava.get(name).toScala

    /** As `get(String)`, read as the Scala key's unboxed type. */
    def get[T](key: OptionKey[T]): Option[T] = key.read(self.asJava)

    /** Java-interop overload of `get(OptionKey)` accepting a Java
      * `io.github.libtmux.OptionKey`. Prefer [[OptionKey]] in Scala code.
      */
    def get[T](key: JavaOptionKey[T]): Option[T] = self.asJava.get(key).toScala

    /** Sets one option at this scope. */
    def set(name: String, value: String): Unit = self.asJava.set(name, value)

    /** As `set(String, String)`, written using the Scala key's type. */
    def set[T](key: OptionKey[T], value: T): Unit =
      key.write(self.asJava, value)

    /** Java-interop overload of `set(OptionKey, T)` accepting a Java
      * `io.github.libtmux.OptionKey`. Prefer [[OptionKey]] in Scala code.
      */
    def set[T](key: JavaOptionKey[T], value: T): Unit =
      self.asJava.set(key, value)

    /** Sets `name` only if this scope does not already set it (`set-option
      * -o`), returning `true` when set and `false` if already present at this
      * scope.
      */
    def setIfAbsent(name: String, value: String): Boolean =
      self.asJava.setIfAbsent(name, value)

    /** Sets `key` only if this scope does not already set it (`set-option -o`),
      * returning `true` when set and `false` if already present at this scope.
      *
      * @throws java.lang.IllegalArgumentException
      *   if `key` was wrapped with [[OptionKey.fromJava]] and `value` is not a
      *   `Boolean`, `Int`, or `String`
      */
    def setIfAbsent[T](key: OptionKey[T], value: T): Boolean =
      self.asJava.setIfAbsent(key.name, key.format(value))

    /** Java-interop overload of `setIfAbsent(OptionKey, T)` accepting a Java
      * `io.github.libtmux.OptionKey`. Prefer [[OptionKey]] in Scala code.
      *
      * @throws java.lang.IllegalArgumentException
      *   if `value` is not a `Boolean`, `Integer`, or `String`
      */
    def setIfAbsent[T](key: JavaOptionKey[T], value: T): Boolean =
      self.asJava.setIfAbsent(key.name(), OptionKey.formatJavaValue(value))

    /** Unsets `name` at this scope so any inherited value takes effect. */
    def unset(name: String): Unit = self.asJava.unset(name)

    /** Unsets `key` at this scope so any inherited value takes effect. */
    def unset(key: OptionKey[?]): Unit = self.asJava.unset(key.name)

    /** Java-interop overload of `unset(OptionKey)` accepting a Java
      * `io.github.libtmux.OptionKey`. Prefer [[OptionKey]] in Scala code.
      */
    def unset(key: JavaOptionKey[?]): Unit = self.asJava.unset(key.name())
  }
}

/** Run shell commands through tmux. */
opaque type Shell = JavaShell
object Shell extends generated.ShellOps {
  private[scaladsl] def wrap(java: JavaShell): Shell = java
  given CanEqual[Shell, Shell] = CanEqual.derived
  extension (self: Shell) {

    /** The underlying Java `Shell`. */
    def asJava: JavaShell = self
  }
}

/** Inspect commands supported by the selected tmux executable. */
opaque type Commands = JavaCommands
object Commands extends generated.CommandsOps {
  private[scaladsl] def wrap(java: JavaCommands): Commands = java
  given CanEqual[Commands, Commands] = CanEqual.derived
  extension (self: Commands) {

    /** The underlying Java `Commands`. */
    def asJava: JavaCommands = self
  }
}

/** Read, create, and remove the server's paste buffers. */
opaque type Buffers = JavaBuffers
object Buffers extends generated.BuffersOps {
  private[scaladsl] def wrap(java: JavaBuffers): Buffers = java
  given CanEqual[Buffers, Buffers] = CanEqual.derived
  extension (self: Buffers) {

    /** The underlying Java `Buffers`. */
    def asJava: JavaBuffers = self
  }
}

/** Read and update environment variables for processes started by tmux. */
opaque type Environment = JavaEnvironment
object Environment extends generated.EnvironmentOps {
  private[scaladsl] def wrap(java: JavaEnvironment): Environment = java
  given CanEqual[Environment, Environment] = CanEqual.derived
  extension (self: Environment) {

    /** The underlying Java `Environment`. */
    def asJava: JavaEnvironment = self
  }
}

/** Read messages recorded by the tmux server. */
opaque type MessageLog = JavaMessageLog
object MessageLog extends generated.MessageLogOps {
  private[scaladsl] def wrap(java: JavaMessageLog): MessageLog = java
  given CanEqual[MessageLog, MessageLog] = CanEqual.derived
  extension (self: MessageLog) {

    /** The underlying Java `MessageLog`. */
    def asJava: JavaMessageLog = self
  }
}

/** Read and clear the server's command-prompt history. */
opaque type Prompt = JavaPrompt
object Prompt extends generated.PromptOps {
  private[scaladsl] def wrap(java: JavaPrompt): Prompt = java
  given CanEqual[Prompt, Prompt] = CanEqual.derived
  extension (self: Prompt) {

    /** The underlying Java `Prompt`. */
    def asJava: JavaPrompt = self
  }
}

/** Read and update bindings in tmux key tables. */
opaque type Keys = JavaKeys
object Keys extends generated.KeysOps {
  private[scaladsl] def wrap(java: JavaKeys): Keys = java
  given CanEqual[Keys, Keys] = CanEqual.derived
  extension (self: Keys) {

    /** The underlying Java `Keys`. */
    def asJava: JavaKeys = self
  }
}
