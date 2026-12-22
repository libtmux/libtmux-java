package io.github.libtmux.scaladsl

import io.github.libtmux.{
  ServerConfig as JavaServerConfig,
  ServerEndpoint as JavaServerEndpoint,
  ServerLaunch as JavaServerLaunch
}
import io.github.libtmux.transport.{
  OperationObserver as JavaOperationObserver,
  OperationReport as JavaOperationReport
}
import java.nio.file.Path
import scala.concurrent.duration.FiniteDuration
import scala.jdk.CollectionConverters.*
import scala.jdk.DurationConverters.*
import scala.jdk.OptionConverters.*

/** Which tmux server to talk to. */
enum ServerEndpoint derives CanEqual {
  case Default
  case NamedSocket(name: String)
  case SocketPath(path: Path)

  /** The underlying Java `ServerEndpoint`. */
  def asJava: JavaServerEndpoint = this match {
    case Default           => JavaServerEndpoint.defaultSocket()
    case NamedSocket(name) => JavaServerEndpoint.namedSocket(name)
    case SocketPath(path)  => JavaServerEndpoint.socketPath(path)
  }

  /** The tmux flags selecting this endpoint, in argv order. */
  def flags: Vector[String] = asJava.flags().asScala.toVector
}

object ServerEndpoint {

  /** tmux's own default server. */
  def defaultSocket: ServerEndpoint = Default

  /** Selects a server by socket name (`-L`). */
  def namedSocket(name: String): ServerEndpoint =
    fromJava(JavaServerEndpoint.namedSocket(name))

  /** Selects a server by socket file path (`-S`). */
  def socketPath(path: Path): ServerEndpoint =
    fromJava(JavaServerEndpoint.socketPath(path))

  /** Selects a server from `LIBTMUX_SOCKET_PATH` / `LIBTMUX_SOCKET`. */
  def fromEnvironment(
      environment: Map[String, String] = sys.env
  ): ServerEndpoint =
    fromJava(JavaServerEndpoint.fromEnvironment(environment.asJava))

  /** Converts a Java `ServerEndpoint` into the Scala enum. */
  def fromJava(java: JavaServerEndpoint): ServerEndpoint = java match {
    case _: JavaServerEndpoint.Default     => Default
    case n: JavaServerEndpoint.NamedSocket => NamedSocket(n.name())
    case p: JavaServerEndpoint.SocketPath  => SocketPath(p.path())
  }

  private[scaladsl] def wrap(java: JavaServerEndpoint): ServerEndpoint =
    fromJava(java)
}

/** Summary of one finished or interrupted tmux command, opaque over Java's
  * `OperationReport`.
  */
opaque type OperationReport = JavaOperationReport

object OperationReport {
  given CanEqual[OperationReport, OperationReport] = CanEqual.derived
  given CanEqual[OperationReport, JavaOperationReport] = CanEqual.derived
  given CanEqual[JavaOperationReport, OperationReport] = CanEqual.derived

  /** Zero-cost wrapper over a Java `OperationReport`. */
  def fromJava(java: JavaOperationReport): OperationReport = java

  /** Extracts report fields as a named tuple for pattern matching. */
  def unapply(
      report: OperationReport
  ): Some[
    (
        id: Long,
        verbs: Vector[String],
        certainty: DispatchOutcome,
        exitCode: Option[Int],
        stdoutLines: Int,
        stderrLines: Int,
        boundedError: String,
        queued: FiniteDuration,
        elapsed: FiniteDuration
    )
  ] =
    Some(
      (
        id = OperationReport.id(report),
        verbs = OperationReport.verbs(report),
        certainty = OperationReport.certainty(report),
        exitCode = OperationReport.exitCode(report),
        stdoutLines = OperationReport.stdoutLines(report),
        stderrLines = OperationReport.stderrLines(report),
        boundedError = OperationReport.boundedError(report),
        queued = OperationReport.queued(report),
        elapsed = OperationReport.elapsed(report)
      )
    )

  private[scaladsl] def wrap(java: JavaOperationReport): OperationReport = java

  extension (self: OperationReport) {

    /** The underlying Java report. */
    def asJava: JavaOperationReport = self

    /** Monotonic counter for this transport. */
    def id: Long = self.id()

    /** Command verbs without their arguments. */
    def verbs: Vector[String] = self.verbs().asScala.toVector

    /** Whether tmux never started, finished, or might have applied the command.
      */
    def certainty: DispatchOutcome = DispatchOutcome.wrap(self.certainty())

    /** Process exit status, or `None` when the process did not finish. */
    def exitCode: Option[Int] = self.exitCode().toScala

    /** Number of stdout lines returned. */
    def stdoutLines: Int = self.stdoutLines()

    /** Number of stderr lines returned. */
    def stderrLines: Int = self.stderrLines()

    /** Bounded stderr excerpt. */
    def boundedError: String = self.boundedError()

    /** Time spent waiting for a free process or writer slot. */
    def queued: FiniteDuration = self.queued().toScala

    /** Execution time after admission. */
    def elapsed: FiniteDuration = self.elapsed().toScala
  }
}

/** Immutable server connection configuration, opaque over Java's
  * `ServerConfig`.
  */
opaque type ServerConfig = JavaServerConfig

object ServerConfig {
  given CanEqual[ServerConfig, ServerConfig] = CanEqual.derived
  given CanEqual[ServerConfig, JavaServerConfig] =
    CanEqual.derived
  given CanEqual[JavaServerConfig, ServerConfig] =
    CanEqual.derived

  /** Zero-cost wrapper over a Java `ServerConfig`. */
  def fromJava(java: JavaServerConfig): ServerConfig = java

  /** Extracts server configuration fields as a named tuple. */
  def unapply(
      config: ServerConfig
  ): Some[
    (
        binary: String,
        endpoint: ServerEndpoint,
        configFile: Option[Path],
        defaultTimeout: FiniteDuration,
        force256Colors: Boolean,
        maxConcurrentCommands: Int,
        observer: Option[OperationReport => Unit]
    )
  ] =
    Some(
      (
        binary = ServerConfig.binary(config),
        endpoint = ServerConfig.endpoint(config),
        configFile = ServerConfig.configFile(config),
        defaultTimeout = ServerConfig.defaultTimeout(config),
        force256Colors = ServerConfig.force256Colors(config),
        maxConcurrentCommands = ServerConfig.maxConcurrentCommands(config),
        observer = ServerConfig.observer(config)
      )
    )

  private[scaladsl] def wrap(java: JavaServerConfig): ServerConfig = java

  private final class ScalaObserverAdapter(
      val java: JavaOperationObserver
  ) extends (OperationReport => Unit) {
    def apply(report: OperationReport): Unit =
      java.accept(OperationReport.asJava(report))

    override def equals(other: Any): Boolean = other match {
      case that: ScalaObserverAdapter => java.equals(that.java)
      case _                          => false
    }

    override def hashCode(): Int = java.hashCode()
  }

  private final class JavaObserverAdapter(
      val scalaFn: OperationReport => Unit
  ) extends JavaOperationObserver {
    def accept(report: io.github.libtmux.transport.OperationReport): Unit =
      scalaFn(OperationReport.wrap(report))

    override def equals(other: Any): Boolean = other match {
      case that: JavaObserverAdapter => scalaFn.equals(that.scalaFn)
      case _                         => false
    }

    override def hashCode(): Int = scalaFn.hashCode()
  }

  private def buildConfig(
      binary: String,
      endpoint: ServerEndpoint,
      configFile: Option[Path],
      defaultTimeout: FiniteDuration,
      force256Colors: Boolean,
      observer: Option[OperationReport => Unit],
      maxConcurrentCommands: Int,
      existingObserver: Option[JavaOperationObserver] = None
  ): ServerConfig = {
    val b = JavaServerConfig
      .builder()
      .binary(binary)
      .endpoint(endpoint.asJava)
      .defaultTimeout(defaultTimeout.toJava)
      .force256Colors(force256Colors)
      .maxConcurrentCommands(maxConcurrentCommands)
    configFile.foreach { p =>
      val _ = b.configFile(p)
    }
    observer.foreach {
      case adapter: ScalaObserverAdapter => val _ = b.observer(adapter.java)
      case fn                            =>
        val reused = existingObserver.filter {
          case a: JavaObserverAdapter => a.scalaFn eq fn
          case _                      => false
        }
        val _ = b.observer(reused.getOrElse(new JavaObserverAdapter(fn)))
    }
    b.build()
  }

  // Non-env defaults only: endpoint is evaluated per call via
  // ServerEndpoint.fromEnvironment() so LIBTMUX_SOCKET / LIBTMUX_SOCKET_PATH
  // are never frozen or validated when a caller supplies an explicit endpoint.
  private lazy val nonEnvDefaults: JavaServerConfig =
    JavaServerConfig
      .builder()
      .endpoint(ServerEndpoint.Default.asJava)
      .build()

  /** Builds a server configuration from named parameters.
    *
    * @param binary
    *   tmux executable name or path
    * @param endpoint
    *   target server endpoint ([[ServerEndpoint]])
    * @param configFile
    *   optional tmux config file (`-f`)
    * @param defaultTimeout
    *   per-command default deadline
    * @param force256Colors
    *   pass `-2` for 256-color mode
    * @param observer
    *   callback notified of each finished or interrupted command; wrapped in an
    *   equality-preserving adapter so configs sharing a function reference
    *   compare equal
    * @param maxConcurrentCommands
    *   transport command concurrency bound
    */
  def apply(
      binary: String = nonEnvDefaults.binary(),
      endpoint: ServerEndpoint = ServerEndpoint.fromEnvironment(),
      configFile: Option[Path] = None,
      defaultTimeout: FiniteDuration = nonEnvDefaults.defaultTimeout().toScala,
      force256Colors: Boolean = nonEnvDefaults.force256Colors(),
      observer: Option[OperationReport => Unit] = None,
      maxConcurrentCommands: Int = nonEnvDefaults.maxConcurrentCommands()
  ): ServerConfig = buildConfig(
    binary,
    endpoint,
    configFile,
    defaultTimeout,
    force256Colors,
    observer,
    maxConcurrentCommands
  )

  extension (self: ServerConfig) {

    /** The underlying Java `ServerConfig`. */
    def asJava: JavaServerConfig = self

    /** The tmux executable name or path. */
    def binary: String = self.binary()

    /** The selected server endpoint. */
    def endpoint: ServerEndpoint = ServerEndpoint.wrap(self.endpoint())

    /** Optional tmux config file (`-f`). */
    def configFile: Option[Path] = self.configFile().toScala

    /** Per-command default timeout. */
    def defaultTimeout: FiniteDuration = self.defaultTimeout().toScala

    /** Whether `-2` is passed to tmux. */
    def force256Colors: Boolean = self.force256Colors()

    /** Transport command concurrency bound. */
    def maxConcurrentCommands: Int = self.maxConcurrentCommands()

    /** Callback receiving one [[OperationReport]] after each command, or `None`
      * when using Java's default `OperationObserver.NONE`.
      */
    def observer: Option[OperationReport => Unit] =
      self.observer() match {
        case javaObs if javaObs.equals(JavaOperationObserver.NONE) => None
        case adapter: JavaObserverAdapter => Some(adapter.scalaFn)
        case javaObs => Some(new ScalaObserverAdapter(javaObs))
      }

    /** Returns a copy with any supplied fields replaced. Omitting `observer`
      * preserves the existing Java observer identity so `cfg.copy() == cfg`.
      */
    def copy(
        binary: String = self.binary(),
        endpoint: ServerEndpoint = ServerEndpoint.wrap(self.endpoint()),
        configFile: Option[Path] = self.configFile().toScala,
        defaultTimeout: FiniteDuration = self.defaultTimeout().toScala,
        force256Colors: Boolean = self.force256Colors(),
        observer: Option[OperationReport => Unit] = ServerConfig.observer(self),
        maxConcurrentCommands: Int = self.maxConcurrentCommands()
    ): ServerConfig = buildConfig(
      binary,
      endpoint,
      configFile,
      defaultTimeout,
      force256Colors,
      observer,
      maxConcurrentCommands,
      Some(self.observer())
    )

    /** Returns a copy with `binary` as its tmux executable. */
    def withBinary(binary: String): ServerConfig = copy(binary = binary)

    /** Returns a copy targeting `endpoint`. */
    def withEndpoint(endpoint: ServerEndpoint): ServerConfig =
      copy(endpoint = endpoint)

    /** Returns a copy loading tmux config file `configFile`. */
    def withConfigFile(configFile: Path): ServerConfig =
      copy(configFile = Some(configFile))

    /** Returns a copy with no tmux config file (`-f`). */
    def withoutConfigFile: ServerConfig = copy(configFile = None)

    /** Returns a copy toggling `-2` (256-color mode). */
    def withForce256Colors(enabled: Boolean): ServerConfig =
      copy(force256Colors = enabled)

    /** Returns a copy reporting each command outcome to `observer`. */
    def withObserver(observer: OperationReport => Unit): ServerConfig =
      copy(observer = Some(observer))

    /** Returns a copy with the default no-op command observer. */
    def withoutObserver: ServerConfig = copy(observer = None)

    /** Returns a copy with `timeout` as its default per-command deadline. */
    def withDefaultTimeout(timeout: FiniteDuration): ServerConfig =
      copy(defaultTimeout = timeout)

    /** Returns a copy with `limit` as its transport concurrency bound. */
    def withMaxConcurrentCommands(limit: Int): ServerConfig =
      copy(maxConcurrentCommands = limit)

    /** Resolved path to the tmux executable (searching `PATH` when
      * unqualified).
      */
    def binaryPath: String = self.binaryPath()

    /** Command prefix (`binary`, `-u`, optional `-2`, endpoint flags, and
      * optional `-f`).
      */
    def endpointCommand: Vector[String] =
      self.endpointCommand().asScala.toVector
  }
}

/** Immutable private server launch configuration, opaque over Java's
  * `ServerLaunch`.
  */
opaque type ServerLaunch = JavaServerLaunch

object ServerLaunch {
  given CanEqual[ServerLaunch, ServerLaunch] = CanEqual.derived
  given CanEqual[ServerLaunch, JavaServerLaunch] =
    CanEqual.derived
  given CanEqual[JavaServerLaunch, ServerLaunch] =
    CanEqual.derived

  /** Zero-cost wrapper over a Java `ServerLaunch`. */
  def fromJava(java: JavaServerLaunch): ServerLaunch = java

  /** Extracts private server launch fields as a named tuple. */
  def unapply(
      launch: ServerLaunch
  ): Some[
    (
        binary: String,
        configFile: Option[Path],
        root: Path,
        timeout: FiniteDuration
    )
  ] =
    Some(
      (
        binary = ServerLaunch.binary(launch),
        configFile = ServerLaunch.configFile(launch),
        root = ServerLaunch.root(launch),
        timeout = ServerLaunch.timeout(launch)
      )
    )

  private[scaladsl] def wrap(java: JavaServerLaunch): ServerLaunch = java

  private lazy val defaults: JavaServerLaunch =
    JavaServerLaunch.builder().build()

  /** Builds a private server launch configuration from named parameters.
    *
    * @param binary
    *   tmux executable name or path
    * @param configFile
    *   optional tmux config file (`-f`)
    * @param root
    *   parent directory where the private server directory is created
    * @param timeout
    *   startup and shutdown timeout
    */
  def apply(
      binary: String = defaults.binary(),
      configFile: Option[Path] = None,
      root: Path = defaults.root(),
      timeout: FiniteDuration = defaults.timeout().toScala
  ): ServerLaunch = {
    val b = JavaServerLaunch
      .builder()
      .binary(binary)
      .root(root)
      .timeout(timeout.toJava)
    configFile.foreach { p =>
      val _ = b.configFile(p)
    }
    b.build()
  }

  extension (self: ServerLaunch) {

    /** The underlying Java `ServerLaunch`. */
    def asJava: JavaServerLaunch = self

    /** The tmux executable name or path. */
    def binary: String = self.binary()

    /** Optional tmux config file (`-f`). */
    def configFile: Option[Path] = self.configFile().toScala

    /** Parent directory where the private server directory is created. */
    def root: Path = self.root()

    /** Startup and shutdown timeout. */
    def timeout: FiniteDuration = self.timeout().toScala

    /** Returns a copy with any supplied fields replaced. */
    def copy(
        binary: String = self.binary(),
        configFile: Option[Path] = self.configFile().toScala,
        root: Path = self.root(),
        timeout: FiniteDuration = self.timeout().toScala
    ): ServerLaunch = ServerLaunch(
      binary = binary,
      configFile = configFile,
      root = root,
      timeout = timeout
    )

    /** Returns a copy with `binary` as its tmux executable. */
    def withBinary(binary: String): ServerLaunch = copy(binary = binary)

    /** Returns a copy loading tmux config file `configFile`. */
    def withConfigFile(configFile: Path): ServerLaunch =
      copy(configFile = Some(configFile))

    /** Returns a copy creating the private server directory under `root`. */
    def withRoot(root: Path): ServerLaunch = copy(root = root)

    /** Returns a copy with startup and shutdown `timeout`. */
    def withTimeout(timeout: FiniteDuration): ServerLaunch =
      copy(timeout = timeout)

    /** Returns a copy clearing `configFile`. */
    def withoutConfigFile: ServerLaunch = copy(configFile = None)
  }
}
