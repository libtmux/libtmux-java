package io.github.libtmux.scaladsl

import io.github.libtmux.{
  CaptureSpec as JavaCaptureSpec,
  PaneSize as JavaPaneSize,
  PaneStart as JavaPaneStart,
  SessionSpec as JavaSessionSpec,
  SplitSpec as JavaSplitSpec,
  WindowSpec as JavaWindowSpec
}
import java.nio.file.Path
import scala.annotation.targetName
import scala.collection.immutable.VectorMap
import scala.jdk.CollectionConverters.*
import scala.jdk.OptionConverters.*

/** How big a new pane should be when splitting. Uses a `sealed trait` rather
  * than a Scala 3 `enum` so `Cells` and `Percent` validate eagerly via
  * `require(...)` at construction.
  */
sealed trait PaneSize derives CanEqual {

  /** The underlying Java `PaneSize`. */
  def asJava: JavaPaneSize = this match {
    case PaneSize.Cells(count)   => JavaPaneSize.cells(count)
    case PaneSize.Percent(share) => JavaPaneSize.percent(share)
  }

  /** The value passed after `-l`. */
  def flagValue: String = asJava.flagValue()
}

object PaneSize {

  /** A size in terminal cells.
    *
    * @throws java.lang.IllegalArgumentException
    *   if `count` is not positive
    */
  final case class Cells(count: Int) extends PaneSize {
    require(count > 0, s"count must be positive, got $count")
  }

  /** A percentage share between `1` and `100`.
    *
    * @throws java.lang.IllegalArgumentException
    *   if `share` is outside `1..100`
    */
  final case class Percent(share: Int) extends PaneSize {
    require(share >= 1 && share <= 100, s"share must be in 1..100, got $share")
  }

  /** A size in terminal cells.
    *
    * @throws java.lang.IllegalArgumentException
    *   if `count` is not positive
    */
  def cells(count: Int): PaneSize = Cells(count)

  /** A percentage share between `1` and `100`.
    *
    * @throws java.lang.IllegalArgumentException
    *   if `share` is outside `1..100`
    */
  def percent(share: Int): PaneSize = Percent(share)

  /** Converts a Java `PaneSize` into the Scala ADT. */
  def fromJava(java: JavaPaneSize): PaneSize = java match {
    case c: JavaPaneSize.Cells   => Cells(c.count())
    case p: JavaPaneSize.Percent => Percent(p.share())
  }

  private[scaladsl] def wrap(java: JavaPaneSize): PaneSize = fromJava(java)
}

/** What runs in a newly created pane.
  *
  * Matches Java's sealed `PaneStart` ADT and rejects an empty command via
  * `require(...)` at construction.
  */
sealed trait PaneStart derives CanEqual {

  /** The underlying Java `PaneStart`. */
  def asJava: JavaPaneStart = this match {
    case PaneStart.Shell         => JavaPaneStart.shell()
    case PaneStart.Command(argv) => new JavaPaneStart.Command(argv.asJava)
    case PaneStart.Empty         => JavaPaneStart.empty()
  }
}

object PaneStart {

  /** Whatever the session's `default-command` or shell is. */
  case object Shell extends PaneStart

  /** A command, which closes the pane when it exits unless the pane is kept.
    *
    * @throws java.lang.IllegalArgumentException
    *   if `argv` is empty
    */
  final case class Command(argv: Vector[String]) extends PaneStart {
    require(argv.nonEmpty, "command must not be empty")
  }

  /** No process at all. Requires tmux 3.7. */
  case object Empty extends PaneStart

  /** Builds a [[PaneStart.Command]] from varargs.
    *
    * @throws java.lang.IllegalArgumentException
    *   if `args` is empty
    */
  def command(args: String*): PaneStart = Command(args.toVector)

  /** Builds a [[PaneStart.Command]] from a sequence.
    *
    * @throws java.lang.IllegalArgumentException
    *   if `args` is empty
    */
  @targetName("commandSeq")
  def command(args: Seq[String]): PaneStart = Command(args.toVector)

  /** Converts a Java `PaneStart` into the Scala ADT. */
  def fromJava(java: JavaPaneStart): PaneStart = java match {
    case _: JavaPaneStart.Shell   => Shell
    case c: JavaPaneStart.Command => Command(c.argv().asScala.toVector)
    case _: JavaPaneStart.Empty   => Empty
  }

  private[scaladsl] def wrap(java: JavaPaneStart): PaneStart = fromJava(java)
}

/** Initial sizing policy for a new session. */
enum SessionSizing derives CanEqual {
  case Default
  case Fixed(dimensions: Dimensions)
  case WithoutSize
}

/** Policy when creating a window at an index already occupied. */
enum WindowCollision derives CanEqual {
  case Fail, Replace, Reuse
}

/** First line bound for [[CaptureSpec]]. */
enum CaptureStart derives CanEqual {
  case Line(index: Int)
  case StartOfHistory
}

/** Last line bound for [[CaptureSpec]]. */
enum CaptureEnd derives CanEqual {
  case Line(index: Int)
  case EndOfHistory
}

/** Trailing-space handling for [[CaptureSpec]]. */
enum TrailingSpace derives CanEqual {
  case Default, Preserve, Trim
}

/** Immutable session specification, opaque over Java's `SessionSpec`. */
opaque type SessionSpec = JavaSessionSpec

object SessionSpec {
  given CanEqual[SessionSpec, SessionSpec] = CanEqual.derived
  given CanEqual[SessionSpec, JavaSessionSpec] =
    CanEqual.derived
  given CanEqual[JavaSessionSpec, SessionSpec] =
    CanEqual.derived

  /** Zero-cost wrapper over a Java `SessionSpec`. */
  def fromJava(java: JavaSessionSpec): SessionSpec = java

  /** Extracts session specification fields as a named tuple. `detached` is
    * always `true` (sessions created without a tty cannot attach), so it is
    * omitted from `apply` and `copy`.
    */
  def unapply(
      spec: SessionSpec
  ): Some[
    (
        name: Option[String],
        firstWindowName: Option[String],
        command: Vector[String],
        directory: Option[Path],
        environment: VectorMap[String, String],
        detached: Boolean,
        sizing: SessionSizing,
        detachOthers: Boolean,
        clientFlags: Vector[String]
    )
  ] =
    Some(
      (
        name = SessionSpec.name(spec),
        firstWindowName = SessionSpec.firstWindowName(spec),
        command = SessionSpec.command(spec),
        directory = SessionSpec.directory(spec),
        environment = SessionSpec.environment(spec),
        detached = SessionSpec.detached(spec),
        sizing = SessionSpec.sizing(spec),
        detachOthers = SessionSpec.detachOthers(spec),
        clientFlags = SessionSpec.clientFlags(spec)
      )
    )

  private[scaladsl] def wrap(java: JavaSessionSpec): SessionSpec = java

  /** Builds a session specification from named parameters.
    *
    * @param name
    *   requested session name
    * @param firstWindowName
    *   name of the initial window
    * @param command
    *   command argv to run in the initial pane
    * @param directory
    *   initial working directory
    * @param environment
    *   environment variables passed to the new session
    * @param sizing
    *   initial sizing policy ([[SessionSizing]])
    * @param detachOthers
    *   detach other clients on this session
    * @param clientFlags
    *   client flags passed to tmux
    */
  def apply(
      name: Option[String] = None,
      firstWindowName: Option[String] = None,
      command: Seq[String] = Seq.empty,
      directory: Option[Path] = None,
      environment: Map[String, String] = Map.empty,
      sizing: SessionSizing = SessionSizing.Default,
      detachOthers: Boolean = false,
      clientFlags: Seq[String] = Seq.empty
  ): SessionSpec = {
    val b = JavaSessionSpec.builder()
    name.foreach { n =>
      val _ = b.named(n)
    }
    firstWindowName.foreach { n =>
      val _ = b.firstWindowNamed(n)
    }
    if (command.nonEmpty) { val _ = b.running(command*) }
    directory.foreach { d =>
      val _ = b.in(d)
    }
    if (environment.nonEmpty) { val _ = b.environment(environment.asJava) }
    sizing match {
      case SessionSizing.Default     => ()
      case SessionSizing.Fixed(dims) => val _ = b.sized(dims.asJava)
      case SessionSizing.WithoutSize => val _ = b.withoutSize()
    }
    if (detachOthers) { val _ = b.detachOthers() }
    if (clientFlags.nonEmpty) { val _ = b.clientFlags(clientFlags*) }
    b.build()
  }

  extension (self: SessionSpec) {

    /** The underlying Java `SessionSpec`. */
    def asJava: JavaSessionSpec = self

    /** Requested session name, if specified. */
    def name: Option[String] = self.name().toScala

    /** Initial working directory, if specified. */
    def directory: Option[Path] = self.directory().toScala

    /** Environment variables passed to the new session. */
    def environment: VectorMap[String, String] =
      VectorMap.from(self.environment().asScala)

    /** Whether the session starts detached. */
    def detached: Boolean = self.detached()

    /** Initial window name configured via `firstWindowName` /
      * `withFirstWindowName`, if specified.
      */
    def firstWindowName: Option[String] = self.windowName().toScala

    /** Explicit initial dimensions, if specified. */
    def size: Option[Dimensions] = self.size().toScala.map(Dimensions.wrap)

    /** Whether explicit initial sizing was suppressed. */
    def isWithoutSize: Boolean = self.withoutSize()

    /** Resolved sizing policy. */
    def sizing: SessionSizing =
      if (self.withoutSize()) SessionSizing.WithoutSize
      else
        self.size().toScala match {
          case Some(d) => SessionSizing.Fixed(Dimensions.wrap(d))
          case None    => SessionSizing.Default
        }

    /** Whether other clients should be detached. */
    def detachOthers: Boolean = self.detachOthers()

    /** Client flags passed to tmux. */
    def clientFlags: Vector[String] = self.clientFlags().asScala.toVector

    /** Command argv to run in the initial pane. */
    def command: Vector[String] = self.command().asScala.toVector

    /** Returns a copy with any supplied fields replaced. */
    def copy(
        name: Option[String] = self.name().toScala,
        firstWindowName: Option[String] = self.windowName().toScala,
        command: Seq[String] = self.command().asScala.toVector,
        directory: Option[Path] = self.directory().toScala,
        environment: Map[String, String] =
          VectorMap.from(self.environment().asScala),
        sizing: SessionSizing = self.sizing,
        detachOthers: Boolean = self.detachOthers(),
        clientFlags: Seq[String] = self.clientFlags().asScala.toVector
    ): SessionSpec = SessionSpec(
      name = name,
      firstWindowName = firstWindowName,
      command = command,
      directory = directory,
      environment = environment,
      sizing = sizing,
      detachOthers = detachOthers,
      clientFlags = clientFlags
    )

    /** Returns a copy with `name` as the requested session name. */
    def withName(name: String): SessionSpec = copy(name = Some(name))

    /** Returns a copy with `windowName` as the initial window name. */
    def withFirstWindowName(windowName: String): SessionSpec =
      copy(firstWindowName = Some(windowName))

    /** Returns a copy running `command` in the initial pane. */
    @targetName("withCommandSeq")
    def withCommand(command: Seq[String]): SessionSpec = copy(command = command)

    /** Returns a copy running `first` followed by `rest` in the initial pane.
      */
    def withCommand(first: String, rest: String*): SessionSpec =
      withCommand(first +: rest)

    /** Returns a copy starting in `directory`. */
    def withDirectory(directory: Path): SessionSpec =
      copy(directory = Some(directory))

    /** Returns a copy passing `environment` variables to the session. */
    def withEnvironment(environment: Map[String, String]): SessionSpec =
      copy(environment = environment)

    /** Returns a copy with `sizing` as its initial sizing policy. */
    def withSizing(sizing: SessionSizing): SessionSpec = copy(sizing = sizing)

    /** Returns a copy controlling whether other clients are detached. */
    def withDetachOthers(enabled: Boolean): SessionSpec =
      copy(detachOthers = enabled)

    /** Returns a copy passing `clientFlags` to tmux. */
    def withClientFlags(clientFlags: Seq[String]): SessionSpec =
      copy(clientFlags = clientFlags)

    /** Returns a copy clearing the requested session name. */
    def withoutName: SessionSpec = copy(name = None)

    /** Returns a copy clearing the initial window name. */
    def withoutFirstWindowName: SessionSpec = copy(firstWindowName = None)

    /** Returns a copy clearing the initial working directory. */
    def withoutDirectory: SessionSpec = copy(directory = None)

    /** Returns a copy clearing the command argv. */
    def withoutCommand: SessionSpec = copy(command = Seq.empty)

    /** Returns a copy clearing all environment variables. */
    def withoutEnvironment: SessionSpec = copy(environment = Map.empty)

    /** Returns a copy clearing all client flags. */
    def withoutClientFlags: SessionSpec = copy(clientFlags = Seq.empty)
  }
}

/** Immutable window specification, opaque over Java's `WindowSpec`. */
opaque type WindowSpec = JavaWindowSpec

object WindowSpec {
  given CanEqual[WindowSpec, WindowSpec] = CanEqual.derived
  given CanEqual[WindowSpec, JavaWindowSpec] =
    CanEqual.derived
  given CanEqual[JavaWindowSpec, WindowSpec] =
    CanEqual.derived

  /** Zero-cost wrapper over a Java `WindowSpec`. */
  def fromJava(java: JavaWindowSpec): WindowSpec = java

  /** Extracts window specification fields as a named tuple. */
  def unapply(
      spec: WindowSpec
  ): Some[
    (
        name: Option[String],
        command: Vector[String],
        directory: Option[Path],
        environment: VectorMap[String, String],
        detached: Boolean,
        placement: Option[WindowPlacement],
        index: Option[WindowIndex],
        onExisting: WindowCollision
    )
  ] =
    Some(
      (
        name = WindowSpec.name(spec),
        command = WindowSpec.command(spec),
        directory = WindowSpec.directory(spec),
        environment = WindowSpec.environment(spec),
        detached = WindowSpec.detached(spec),
        placement = WindowSpec.placement(spec),
        index = WindowSpec.index(spec),
        onExisting = WindowSpec.onExisting(spec)
      )
    )

  private[scaladsl] def wrap(java: JavaWindowSpec): WindowSpec = java

  /** Builds a window specification from named parameters.
    *
    * @param name
    *   requested window name
    * @param command
    *   command argv to run in the new window's pane
    * @param directory
    *   initial working directory
    * @param environment
    *   environment variables passed to the new window
    * @param detached
    *   leave focus on the previous active window
    * @param placement
    *   relative placement against the current window ([[WindowPlacement]])
    * @param index
    *   explicit window index
    * @param onExisting
    *   policy when `index` is already occupied ([[WindowCollision]])
    */
  def apply(
      name: Option[String] = None,
      command: Seq[String] = Seq.empty,
      directory: Option[Path] = None,
      environment: Map[String, String] = Map.empty,
      detached: Boolean = false,
      placement: Option[WindowPlacement] = None,
      index: Option[WindowIndex | Int] = None,
      onExisting: WindowCollision = WindowCollision.Fail
  ): WindowSpec = {
    val b = JavaWindowSpec.builder()
    name.foreach { n =>
      val _ = b.named(n)
    }
    if (command.nonEmpty) { val _ = b.running(command*) }
    directory.foreach { d =>
      val _ = b.in(d)
    }
    if (environment.nonEmpty) { val _ = b.environment(environment.asJava) }
    if (detached) { val _ = b.detached() }
    placement.foreach {
      case WindowPlacement.After  => val _ = b.after()
      case WindowPlacement.Before => val _ = b.before()
    }
    index.foreach { i =>
      val _ = b.atIndex(WindowIndex.toIntOrSelf(i))
    }
    onExisting match {
      case WindowCollision.Fail    => ()
      case WindowCollision.Replace => val _ = b.replaceExisting()
      case WindowCollision.Reuse   => val _ = b.reuseExisting()
    }
    b.build()
  }

  extension (self: WindowSpec) {

    /** The underlying Java `WindowSpec`. */
    def asJava: JavaWindowSpec = self

    /** Requested window name, if specified. */
    def name: Option[String] = self.name().toScala

    /** Initial working directory, if specified. */
    def directory: Option[Path] = self.directory().toScala

    /** Environment variables passed to the new window. */
    def environment: VectorMap[String, String] =
      VectorMap.from(self.environment().asScala)

    /** Whether the window starts detached. */
    def detached: Boolean = self.detached()

    /** Relative placement against the current window, if specified. */
    def placement: Option[WindowPlacement] =
      self.placement().toScala.map(WindowPlacement.wrap)

    /** Explicit window index, if specified. */
    def index: Option[WindowIndex] =
      self.index().toScala.map(i => WindowIndex(i.intValue()))

    /** Whether an existing window at `index` should be replaced. */
    def replaceExisting: Boolean = self.replaceExisting()

    /** Whether an existing window at `index` should be reused. */
    def reuseExisting: Boolean = self.reuseExisting()

    /** Resolved collision policy when `index` already exists. */
    def onExisting: WindowCollision =
      if (self.replaceExisting()) WindowCollision.Replace
      else if (self.reuseExisting()) WindowCollision.Reuse
      else WindowCollision.Fail

    /** Command argv to run in the new window's pane. */
    def command: Vector[String] = self.command().asScala.toVector

    /** Returns a copy with any supplied fields replaced. */
    def copy(
        name: Option[String] = self.name().toScala,
        command: Seq[String] = self.command().asScala.toVector,
        directory: Option[Path] = self.directory().toScala,
        environment: Map[String, String] =
          VectorMap.from(self.environment().asScala),
        detached: Boolean = self.detached(),
        placement: Option[WindowPlacement] =
          self.placement().toScala.map(WindowPlacement.wrap),
        index: Option[WindowIndex | Int] =
          self.index().toScala.map(i => WindowIndex(i.intValue())),
        onExisting: WindowCollision = self.onExisting
    ): WindowSpec = WindowSpec(
      name = name,
      command = command,
      directory = directory,
      environment = environment,
      detached = detached,
      placement = placement,
      index = index,
      onExisting = onExisting
    )

    /** Returns a copy with `name` as the requested window name. */
    def withName(name: String): WindowSpec = copy(name = Some(name))

    /** Returns a copy running `command` in the new window. */
    @targetName("withCommandSeq")
    def withCommand(command: Seq[String]): WindowSpec = copy(command = command)

    /** Returns a copy running `first` followed by `rest` in the new window. */
    def withCommand(first: String, rest: String*): WindowSpec =
      withCommand(first +: rest)

    /** Returns a copy starting in `directory`. */
    def withDirectory(directory: Path): WindowSpec =
      copy(directory = Some(directory))

    /** Returns a copy passing `environment` variables to the window. */
    def withEnvironment(environment: Map[String, String]): WindowSpec =
      copy(environment = environment)

    /** Returns a copy controlling whether the window starts detached. */
    def withDetached(enabled: Boolean): WindowSpec = copy(detached = enabled)

    /** Returns a copy with relative `placement`. */
    def withPlacement(placement: WindowPlacement): WindowSpec =
      copy(placement = Some(placement))

    /** Returns a copy targeting window `index`. */
    def withIndex(index: WindowIndex | Int): WindowSpec =
      copy(index = Some(index))

    /** Returns a copy with `onExisting` collision policy. */
    def withOnExisting(onExisting: WindowCollision): WindowSpec =
      copy(onExisting = onExisting)

    /** Returns a copy clearing the requested window name. */
    def withoutName: WindowSpec = copy(name = None)

    /** Returns a copy clearing the initial working directory. */
    def withoutDirectory: WindowSpec = copy(directory = None)

    /** Returns a copy clearing relative placement. */
    def withoutPlacement: WindowSpec = copy(placement = None)

    /** Returns a copy clearing the explicit window index. */
    def withoutIndex: WindowSpec = copy(index = None)

    /** Returns a copy clearing the command argv. */
    def withoutCommand: WindowSpec = copy(command = Seq.empty)

    /** Returns a copy clearing all environment variables. */
    def withoutEnvironment: WindowSpec = copy(environment = Map.empty)
  }
}

/** What tmux does with a pane created by [[SplitSpec]] after its process exits.
  */
enum ExitBehavior derives CanEqual {

  /** Close the pane when its process exits (tmux default). */
  case Close

  /** Leave the pane open after exit, optionally showing `message`. */
  case Keep(message: Option[String] = None)
}

/** Immutable pane split specification, opaque over Java's `SplitSpec`. */
opaque type SplitSpec = JavaSplitSpec

object SplitSpec {
  given CanEqual[SplitSpec, SplitSpec] = CanEqual.derived
  given CanEqual[SplitSpec, JavaSplitSpec] =
    CanEqual.derived
  given CanEqual[JavaSplitSpec, SplitSpec] =
    CanEqual.derived

  /** Zero-cost wrapper over a Java `SplitSpec`. */
  def fromJava(java: JavaSplitSpec): SplitSpec = java

  /** Extracts split specification fields as a named tuple. */
  def unapply(
      spec: SplitSpec
  ): Some[
    (
        direction: SplitDirection,
        size: Option[PaneSize],
        start: PaneStart,
        directory: Option[Path],
        environment: VectorMap[String, String],
        detached: Boolean,
        fullWindow: Boolean,
        zoomed: Boolean,
        exitBehavior: ExitBehavior,
        style: Option[String],
        activeBorderStyle: Option[String],
        inactiveBorderStyle: Option[String]
    )
  ] =
    Some(
      (
        direction = SplitSpec.direction(spec),
        size = SplitSpec.size(spec),
        start = SplitSpec.start(spec),
        directory = SplitSpec.directory(spec),
        environment = SplitSpec.environment(spec),
        detached = SplitSpec.detached(spec),
        fullWindow = SplitSpec.fullWindow(spec),
        zoomed = SplitSpec.zoomed(spec),
        exitBehavior = SplitSpec.exitBehavior(spec),
        style = SplitSpec.style(spec),
        activeBorderStyle = SplitSpec.activeBorderStyle(spec),
        inactiveBorderStyle = SplitSpec.inactiveBorderStyle(spec)
      )
    )

  private[scaladsl] def wrap(java: JavaSplitSpec): SplitSpec = java

  /** Builds a pane split specification from named parameters.
    *
    * @param direction
    *   side of the target pane where the new pane appears
    * @param size
    *   explicit size in cells or percentage share ([[PaneSize]])
    * @param start
    *   what runs inside the new pane ([[PaneStart]])
    * @param directory
    *   initial working directory
    * @param environment
    *   environment variables passed to the new pane
    * @param detached
    *   leave focus in the original pane
    * @param fullWindow
    *   split across the full window rather than the target pane
    * @param zoomed
    *   start the new pane zoomed
    * @param exitBehavior
    *   whether to close the pane or keep it open after its process exits
    *   ([[ExitBehavior]])
    * @param style
    *   tmux pane style
    * @param activeBorderStyle
    *   active pane border style
    * @param inactiveBorderStyle
    *   inactive pane border style
    * @throws java.lang.IllegalArgumentException
    *   if `size` contains a non-positive cell count or percentage outside
    *   `1..100`
    */
  def apply(
      direction: SplitDirection = SplitDirection.Below,
      size: Option[PaneSize] = None,
      start: PaneStart = PaneStart.Shell,
      directory: Option[Path] = None,
      environment: Map[String, String] = Map.empty,
      detached: Boolean = false,
      fullWindow: Boolean = false,
      zoomed: Boolean = false,
      exitBehavior: ExitBehavior = ExitBehavior.Close,
      style: Option[String] = None,
      activeBorderStyle: Option[String] = None,
      inactiveBorderStyle: Option[String] = None
  ): SplitSpec = {
    val b = JavaSplitSpec.builder()
    direction match {
      case SplitDirection.Below => val _ = b.below()
      case SplitDirection.Above => val _ = b.above()
      case SplitDirection.Right => val _ = b.toRight()
      case SplitDirection.Left  => val _ = b.toLeft()
    }
    size.foreach {
      case PaneSize.Cells(count)   => val _ = b.cells(count)
      case PaneSize.Percent(share) => val _ = b.percent(share)
    }
    val _ = b.start(start.asJava)
    directory.foreach { d =>
      val _ = b.in(d)
    }
    if (environment.nonEmpty) { val _ = b.environment(environment.asJava) }
    if (detached) { val _ = b.detached() }
    if (fullWindow) { val _ = b.fullWindow() }
    if (zoomed) { val _ = b.zoomed() }
    exitBehavior match {
      case ExitBehavior.Close           => ()
      case ExitBehavior.Keep(None)      => val _ = b.keepOnExit()
      case ExitBehavior.Keep(Some(msg)) => val _ = b.keepOnExit(msg)
    }
    style.foreach { s =>
      val _ = b.style(s)
    }
    activeBorderStyle.foreach { s =>
      val _ = b.activeBorderStyle(s)
    }
    inactiveBorderStyle.foreach { s =>
      val _ = b.inactiveBorderStyle(s)
    }
    b.build()
  }

  extension (self: SplitSpec) {

    /** The underlying Java `SplitSpec`. */
    def asJava: JavaSplitSpec = self

    /** Direction in which the new pane is placed. */
    def direction: SplitDirection = SplitDirection.wrap(self.direction())

    /** Explicit cell count or percentage share, if specified. */
    def size: Option[PaneSize] = self.size().toScala.map(PaneSize.wrap)

    /** What runs inside the new pane. */
    def start: PaneStart = PaneStart.wrap(self.start())

    /** Initial working directory, if specified. */
    def directory: Option[Path] = self.directory().toScala

    /** Environment variables passed to the new pane. */
    def environment: VectorMap[String, String] =
      VectorMap.from(self.environment().asScala)

    /** Whether the split leaves focus in the original pane. */
    def detached: Boolean = self.detached()

    /** Whether the split spans the full window. */
    def fullWindow: Boolean = self.fullWindow()

    /** Whether the new pane starts zoomed. */
    def zoomed: Boolean = self.zoomed()

    /** What happens when the pane's process exits. */
    def exitBehavior: ExitBehavior =
      if (self.keepOnExit()) ExitBehavior.Keep(self.exitMessage().toScala)
      else ExitBehavior.Close

    /** tmux pane style, if specified. */
    def style: Option[String] = self.style().toScala

    /** Active pane border style, if specified. */
    def activeBorderStyle: Option[String] = self.activeBorderStyle().toScala

    /** Inactive pane border style, if specified. */
    def inactiveBorderStyle: Option[String] = self.inactiveBorderStyle().toScala

    /** Returns a copy with any supplied fields replaced. */
    def copy(
        direction: SplitDirection = SplitDirection.wrap(self.direction()),
        size: Option[PaneSize] = self.size().toScala.map(PaneSize.wrap),
        start: PaneStart = PaneStart.wrap(self.start()),
        directory: Option[Path] = self.directory().toScala,
        environment: Map[String, String] =
          VectorMap.from(self.environment().asScala),
        detached: Boolean = self.detached(),
        fullWindow: Boolean = self.fullWindow(),
        zoomed: Boolean = self.zoomed(),
        exitBehavior: ExitBehavior = self.exitBehavior,
        style: Option[String] = self.style().toScala,
        activeBorderStyle: Option[String] = self.activeBorderStyle().toScala,
        inactiveBorderStyle: Option[String] = self.inactiveBorderStyle().toScala
    ): SplitSpec = SplitSpec(
      direction = direction,
      size = size,
      start = start,
      directory = directory,
      environment = environment,
      detached = detached,
      fullWindow = fullWindow,
      zoomed = zoomed,
      exitBehavior = exitBehavior,
      style = style,
      activeBorderStyle = activeBorderStyle,
      inactiveBorderStyle = inactiveBorderStyle
    )

    /** Returns a copy placing the new pane in `direction`. */
    def withDirection(direction: SplitDirection): SplitSpec =
      copy(direction = direction)

    /** Returns a copy sizing the new pane with `size`. */
    def withSize(size: PaneSize): SplitSpec = copy(size = Some(size))

    /** Returns a copy running `start` inside the new pane. */
    def withStart(start: PaneStart): SplitSpec = copy(start = start)

    /** Returns a copy starting in `directory`. */
    def withDirectory(directory: Path): SplitSpec =
      copy(directory = Some(directory))

    /** Returns a copy passing `environment` variables to the pane. */
    def withEnvironment(environment: Map[String, String]): SplitSpec =
      copy(environment = environment)

    /** Returns a copy controlling whether focus stays in the original pane. */
    def withDetached(enabled: Boolean): SplitSpec = copy(detached = enabled)

    /** Returns a copy controlling whether the split spans the full window. */
    def withFullWindow(enabled: Boolean): SplitSpec = copy(fullWindow = enabled)

    /** Returns a copy controlling whether the new pane starts zoomed. */
    def withZoomed(enabled: Boolean): SplitSpec = copy(zoomed = enabled)

    /** Returns a copy setting `exitBehavior` for when the pane exits. */
    def withExitBehavior(exitBehavior: ExitBehavior): SplitSpec =
      copy(exitBehavior = exitBehavior)

    /** Returns a copy with tmux pane `style`. */
    def withStyle(style: String): SplitSpec = copy(style = Some(style))

    /** Returns a copy with `activeBorderStyle`. */
    def withActiveBorderStyle(activeBorderStyle: String): SplitSpec =
      copy(activeBorderStyle = Some(activeBorderStyle))

    /** Returns a copy with `inactiveBorderStyle`. */
    def withInactiveBorderStyle(inactiveBorderStyle: String): SplitSpec =
      copy(inactiveBorderStyle = Some(inactiveBorderStyle))

    /** Returns a copy clearing the explicit pane size. */
    def withoutSize: SplitSpec = copy(size = None)

    /** Returns a copy clearing the initial working directory. */
    def withoutDirectory: SplitSpec = copy(directory = None)

    /** Returns a copy clearing any extra environment variables. */
    def withoutEnvironment: SplitSpec = copy(environment = Map.empty)

    /** Returns a copy clearing the tmux pane `style`. */
    def withoutStyle: SplitSpec = copy(style = None)

    /** Returns a copy clearing `activeBorderStyle`. */
    def withoutActiveBorderStyle: SplitSpec = copy(activeBorderStyle = None)

    /** Returns a copy clearing `inactiveBorderStyle`. */
    def withoutInactiveBorderStyle: SplitSpec = copy(inactiveBorderStyle = None)
  }
}

/** Immutable pane capture specification, opaque over Java's `CaptureSpec`.
  * Java's `CaptureSpec` intentionally exposes no field getters because it
  * encodes directly to `capture-pane` argv flags.
  */
opaque type CaptureSpec = JavaCaptureSpec

object CaptureSpec {
  given CanEqual[CaptureSpec, CaptureSpec] = CanEqual.derived
  given CanEqual[CaptureSpec, JavaCaptureSpec] =
    CanEqual.derived
  given CanEqual[JavaCaptureSpec, CaptureSpec] =
    CanEqual.derived

  /** Zero-cost wrapper over a Java `CaptureSpec`. */
  def fromJava(java: JavaCaptureSpec): CaptureSpec = java

  private[scaladsl] def wrap(java: JavaCaptureSpec): CaptureSpec = java

  /** Builds a pane capture specification from named parameters.
    *
    * @param from
    *   first line bound ([[CaptureStart]])
    * @param to
    *   last line bound ([[CaptureEnd]])
    * @param escapeSequences
    *   preserve ANSI escape sequences (`-e`)
    * @param escapeNonPrintable
    *   escape non-printable characters (`-C`)
    * @param joinWrappedLines
    *   join wrapped lines (`-J`)
    * @param trailingSpace
    *   trailing-space handling ([[TrailingSpace]]; `Trim` requires tmux 3.4+)
    * @param alternateScreen
    *   capture the alternate screen (`-a`)
    * @param pendingOnly
    *   capture only pending output (`-P`)
    * @param modeScreen
    *   capture the active mode screen (`-M`; tmux 3.6+)
    * @param hyperlinks
    *   include OSC 8 hyperlinks (`-H`; tmux 3.7+)
    * @param lineNumbers
    *   include line numbers (`-L`; tmux 3.7+)
    */
  def apply(
      from: Option[CaptureStart] = None,
      to: Option[CaptureEnd] = None,
      escapeSequences: Boolean = false,
      escapeNonPrintable: Boolean = false,
      joinWrappedLines: Boolean = false,
      trailingSpace: TrailingSpace = TrailingSpace.Default,
      alternateScreen: Boolean = false,
      pendingOnly: Boolean = false,
      modeScreen: Boolean = false,
      hyperlinks: Boolean = false,
      lineNumbers: Boolean = false
  ): CaptureSpec = {
    val b = JavaCaptureSpec.builder()
    from.foreach {
      case CaptureStart.Line(line)     => val _ = b.from(line)
      case CaptureStart.StartOfHistory => val _ = b.fromStartOfHistory()
    }
    to.foreach {
      case CaptureEnd.Line(line)   => val _ = b.to(line)
      case CaptureEnd.EndOfHistory => val _ = b.toEndOfHistory()
    }
    if (escapeSequences) { val _ = b.withEscapeSequences() }
    if (escapeNonPrintable) { val _ = b.escapingNonPrintable() }
    if (joinWrappedLines) { val _ = b.joiningWrappedLines() }
    trailingSpace match {
      case TrailingSpace.Default  => ()
      case TrailingSpace.Preserve => val _ = b.preservingTrailingSpace()
      case TrailingSpace.Trim     => val _ = b.trimmingTrailingSpace()
    }
    if (alternateScreen) { val _ = b.fromAlternateScreen() }
    if (pendingOnly) { val _ = b.pendingOnly() }
    if (modeScreen) { val _ = b.fromModeScreen() }
    if (hyperlinks) { val _ = b.withHyperlinks() }
    if (lineNumbers) { val _ = b.withLineNumbers() }
    b.build()
  }

  extension (self: CaptureSpec) {

    /** The underlying Java `CaptureSpec`. */
    def asJava: JavaCaptureSpec = self
  }
}
