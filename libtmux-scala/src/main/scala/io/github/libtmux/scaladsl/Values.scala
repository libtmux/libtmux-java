package io.github.libtmux.scaladsl

import io.github.libtmux.{
  BufferInfo as JavaBufferInfo,
  Dimensions as JavaDimensions,
  PaneEdges as JavaPaneEdges,
  PaneId as JavaPaneId,
  PanePosition as JavaPanePosition,
  PaneRun as JavaPaneRun,
  SessionId as JavaSessionId,
  TextWait as JavaTextWait,
  TmuxVersion as JavaTmuxVersion,
  WindowId as JavaWindowId,
  WindowIndex as JavaWindowIndex
}
import io.github.libtmux.batch.{
  BatchResult as JavaBatchResult,
  OperationResult as JavaOperationResult
}
import io.github.libtmux.transport.CommandResult as JavaCommandResult
import scala.jdk.CollectionConverters.*
import scala.jdk.OptionConverters.*

// Re-export query entry points at package level alongside the other value
// mirrors so callers writing `import io.github.libtmux.scaladsl.{Expr,
// CardinalityError, exactlyOne, atMostOne}` find them here.
export io.github.libtmux.scaladsl.query.{
  CardinalityError,
  Expr,
  QueryTarget,
  atMostOne,
  exactlyOne
}

// Zero-cost opaque mirrors over Java IDs, geometry/core values, and command
// execution results. Related domain groups live in `Enums.scala`,
// `Snapshots.scala`, and `ControlValues.scala`.
//
// All record and ID mirrors are unbounded opaque types exposing pure Scala
// property accessors without `()`, carrying `CanEqual` (including cross-Java
// `CanEqual[X, JavaX]` and `CanEqual[JavaX, X]`) in their own companions
// (avoiding Scala 3's false `-Wunused:imports` diagnostic on imported
// `CanEqual` givens), and exposing `.asJava` and `fromJava` for Java interop.

// ---------------------------------------------------------------------------
// Unbounded IDs and core value records
// ---------------------------------------------------------------------------

/** Stable tmux pane identifier, such as `%2`. */
opaque type PaneId = JavaPaneId
object PaneId {

  /** @throws java.lang.IllegalArgumentException
    *   if `value` is not a valid tmux pane id
    */
  def apply(value: String): PaneId = new JavaPaneId(value)

  /** Zero-cost wrapper over a Java `PaneId`. */
  def apply(java: JavaPaneId): PaneId = java

  /** Zero-cost wrapper over a Java `PaneId`. */
  def fromJava(java: JavaPaneId): PaneId = java

  /** Extracts the raw pane identifier string for pattern matching. */
  def unapply(id: PaneId): Some[String] = Some(id.value())
  private[scaladsl] def wrap(java: JavaPaneId): PaneId = java
  private[scaladsl] def formatOrString(value: PaneId | String): String =
    value match {
      case s: String      => s
      case id: JavaPaneId => id.value()
    }
  private[scaladsl] def formatWatchTarget(
      target: PaneId | WindowId | SessionId
  ): String = target match {
    case p: JavaPaneId    => p.value()
    case w: JavaWindowId  => w.value()
    case s: JavaSessionId => s.value()
  }
  given CanEqual[PaneId, PaneId] = CanEqual.derived
  given CanEqual[PaneId, JavaPaneId] = CanEqual.derived
  given CanEqual[JavaPaneId, PaneId] = CanEqual.derived
  extension (self: PaneId) {

    /** The underlying Java `PaneId`. */
    def asJava: JavaPaneId = self

    /** The raw tmux pane identifier string, such as `"%2"`. */
    def value: String = self.value()
  }
}

/** Stable tmux session identifier, such as `$0`. */
opaque type SessionId = JavaSessionId
object SessionId {

  /** @throws java.lang.IllegalArgumentException
    *   if `value` is not a valid tmux session id
    */
  def apply(value: String): SessionId = new JavaSessionId(value)

  /** Zero-cost wrapper over a Java `SessionId`. */
  def apply(java: JavaSessionId): SessionId = java

  /** Zero-cost wrapper over a Java `SessionId`. */
  def fromJava(java: JavaSessionId): SessionId = java

  /** Extracts the raw session identifier string for pattern matching. */
  def unapply(id: SessionId): Some[String] = Some(id.value())
  private[scaladsl] def wrap(java: JavaSessionId): SessionId = java
  private[scaladsl] def formatOrString(value: SessionId | String): String =
    value match {
      case s: String         => s
      case id: JavaSessionId => id.value()
    }
  given CanEqual[SessionId, SessionId] = CanEqual.derived
  given CanEqual[SessionId, JavaSessionId] = CanEqual.derived
  given CanEqual[JavaSessionId, SessionId] = CanEqual.derived
  extension (self: SessionId) {

    /** The underlying Java `SessionId`. */
    def asJava: JavaSessionId = self

    /** The raw tmux session identifier string, such as `"$0"`. */
    def value: String = self.value()
  }
}

/** Stable tmux window identifier, such as `@1`. */
opaque type WindowId = JavaWindowId
object WindowId {

  /** @throws java.lang.IllegalArgumentException
    *   if `value` is not a valid tmux window id
    */
  def apply(value: String): WindowId = new JavaWindowId(value)

  /** Zero-cost wrapper over a Java `WindowId`. */
  def apply(java: JavaWindowId): WindowId = java

  /** Zero-cost wrapper over a Java `WindowId`. */
  def fromJava(java: JavaWindowId): WindowId = java

  /** Extracts the raw window identifier string for pattern matching. */
  def unapply(id: WindowId): Some[String] = Some(id.value())
  private[scaladsl] def wrap(java: JavaWindowId): WindowId = java
  private[scaladsl] def formatOrString(value: WindowId | String): String =
    value match {
      case s: String        => s
      case id: JavaWindowId => id.value()
    }
  given CanEqual[WindowId, WindowId] = CanEqual.derived
  given CanEqual[WindowId, JavaWindowId] = CanEqual.derived
  given CanEqual[JavaWindowId, WindowId] = CanEqual.derived
  extension (self: WindowId) {

    /** The underlying Java `WindowId`. */
    def asJava: JavaWindowId = self

    /** The raw tmux window identifier string, such as `"@1"`. */
    def value: String = self.value()
  }
}

/** Position of a window link inside a session. */
opaque type WindowIndex = JavaWindowIndex
object WindowIndex {

  /** @throws java.lang.IllegalArgumentException
    *   if `value` is negative
    */
  def apply(value: Int): WindowIndex = new JavaWindowIndex(value)

  /** Zero-cost wrapper over a Java `WindowIndex`. */
  def apply(java: JavaWindowIndex): WindowIndex = java

  /** Zero-cost wrapper over a Java `WindowIndex`. */
  def fromJava(java: JavaWindowIndex): WindowIndex = java

  /** Extracts the numeric window index for pattern matching. */
  def unapply(index: WindowIndex): Some[Int] = Some(index.value())
  private[scaladsl] def wrap(java: JavaWindowIndex): WindowIndex = java
  private[scaladsl] def toIntOrSelf(value: WindowIndex | Int): Int =
    value match {
      case i: Int              => i
      case wi: JavaWindowIndex => wi.value()
    }
  given CanEqual[WindowIndex, WindowIndex] = CanEqual.derived
  given CanEqual[WindowIndex, JavaWindowIndex] = CanEqual.derived
  given CanEqual[JavaWindowIndex, WindowIndex] = CanEqual.derived
  given Ordering[WindowIndex] = Ordering.by(_.value)
  extension (self: WindowIndex) {

    /** The underlying Java `WindowIndex`. */
    def asJava: JavaWindowIndex = self

    /** The non-negative numeric index within its session. */
    def value: Int = self.value()

    /** Returns `true` if this index precedes `other`. */
    def <(other: WindowIndex): Boolean = self.value() < other.value()

    /** Returns `true` if this index precedes or equals `other`. */
    def <=(other: WindowIndex): Boolean = self.value() <= other.value()

    /** Returns `true` if this index follows `other`. */
    def >(other: WindowIndex): Boolean = self.value() > other.value()

    /** Returns `true` if this index follows or equals `other`. */
    def >=(other: WindowIndex): Boolean = self.value() >= other.value()
  }
}

/** Width and height in terminal cells. */
opaque type Dimensions = JavaDimensions
object Dimensions {

  /** @throws java.lang.IllegalArgumentException
    *   if `width` or `height` is not positive
    */
  def apply(width: Int, height: Int): Dimensions =
    new JavaDimensions(width, height)

  /** Zero-cost wrapper over a Java `Dimensions`. */
  def apply(java: JavaDimensions): Dimensions = java

  /** Zero-cost wrapper over a Java `Dimensions`. */
  def fromJava(java: JavaDimensions): Dimensions = java

  /** Extracts `(width, height)` for pattern matching. */
  def unapply(dimensions: Dimensions): Some[(width: Int, height: Int)] =
    Some((width = dimensions.width(), height = dimensions.height()))
  private[scaladsl] def wrap(java: JavaDimensions): Dimensions = java
  given CanEqual[Dimensions, Dimensions] = CanEqual.derived
  given CanEqual[Dimensions, JavaDimensions] = CanEqual.derived
  given CanEqual[JavaDimensions, Dimensions] = CanEqual.derived
  extension (self: Dimensions) {

    /** The underlying Java `Dimensions`. */
    def asJava: JavaDimensions = self

    /** Width in terminal columns. */
    def width: Int = self.width()

    /** Height in terminal rows. */
    def height: Int = self.height()
  }
}

/** Top-left column and row of a pane within its window. */
opaque type PanePosition = JavaPanePosition
object PanePosition {

  /** Constructs a pane position at column `left` and row `top`. */
  def apply(left: Int, top: Int): PanePosition = new JavaPanePosition(left, top)

  /** Zero-cost wrapper over a Java `PanePosition`. */
  def apply(java: JavaPanePosition): PanePosition = java

  /** Zero-cost wrapper over a Java `PanePosition`. */
  def fromJava(java: JavaPanePosition): PanePosition = java

  /** Extracts `(left, top)` for pattern matching. */
  def unapply(position: PanePosition): Some[(left: Int, top: Int)] =
    Some((left = position.left(), top = position.top()))
  private[scaladsl] def wrap(java: JavaPanePosition): PanePosition = java
  given CanEqual[PanePosition, PanePosition] = CanEqual.derived
  given CanEqual[PanePosition, JavaPanePosition] = CanEqual.derived
  given CanEqual[JavaPanePosition, PanePosition] = CanEqual.derived
  extension (self: PanePosition) {

    /** The underlying Java `PanePosition`. */
    def asJava: JavaPanePosition = self

    /** Zero-based column offset from the window's left edge. */
    def left: Int = self.left()

    /** Zero-based row offset from the window's top edge. */
    def top: Int = self.top()
  }
}

/** Which edges of its window a pane touches. */
opaque type PaneEdges = JavaPaneEdges
object PaneEdges {

  /** Constructs edge contact flags for a pane. */
  def apply(
      top: Boolean,
      bottom: Boolean,
      left: Boolean,
      right: Boolean
  ): PaneEdges = new JavaPaneEdges(top, bottom, left, right)

  /** Zero-cost wrapper over a Java `PaneEdges`. */
  def apply(java: JavaPaneEdges): PaneEdges = java

  /** Zero-cost wrapper over a Java `PaneEdges`. */
  def fromJava(java: JavaPaneEdges): PaneEdges = java

  /** Extracts `(top, bottom, left, right)` for pattern matching. */
  def unapply(
      edges: PaneEdges
  ): Some[(top: Boolean, bottom: Boolean, left: Boolean, right: Boolean)] =
    Some(
      (
        top = edges.top(),
        bottom = edges.bottom(),
        left = edges.left(),
        right = edges.right()
      )
    )
  private[scaladsl] def wrap(java: JavaPaneEdges): PaneEdges = java
  given CanEqual[PaneEdges, PaneEdges] = CanEqual.derived
  given CanEqual[PaneEdges, JavaPaneEdges] = CanEqual.derived
  given CanEqual[JavaPaneEdges, PaneEdges] = CanEqual.derived
  extension (self: PaneEdges) {

    /** The underlying Java `PaneEdges`. */
    def asJava: JavaPaneEdges = self

    /** Whether the pane touches the window's top edge. */
    def top: Boolean = self.top()

    /** Whether the pane touches the window's bottom edge. */
    def bottom: Boolean = self.bottom()

    /** Whether the pane touches the window's left edge. */
    def left: Boolean = self.left()

    /** Whether the pane touches the window's right edge. */
    def right: Boolean = self.right()

    /** Whether the pane touches all four edges of its window. */
    def fillsWindow: Boolean = self.fillsWindow()
  }
}

/** One tmux paste buffer's name and byte size. */
opaque type BufferInfo = JavaBufferInfo
object BufferInfo {

  /** Constructs paste buffer metadata for `name` and byte `size`. */
  def apply(name: String, size: Int): BufferInfo =
    new JavaBufferInfo(name, size)

  /** Zero-cost wrapper over a Java `BufferInfo`. */
  def apply(java: JavaBufferInfo): BufferInfo = java

  /** Zero-cost wrapper over a Java `BufferInfo`. */
  def fromJava(java: JavaBufferInfo): BufferInfo = java

  /** Extracts `(name, size)` for pattern matching. */
  def unapply(info: BufferInfo): Some[(name: String, size: Int)] =
    Some((name = info.name(), size = info.size()))
  private[scaladsl] def wrap(java: JavaBufferInfo): BufferInfo = java
  given CanEqual[BufferInfo, BufferInfo] = CanEqual.derived
  given CanEqual[BufferInfo, JavaBufferInfo] = CanEqual.derived
  given CanEqual[JavaBufferInfo, BufferInfo] = CanEqual.derived
  extension (self: BufferInfo) {

    /** The underlying Java `BufferInfo`. */
    def asJava: JavaBufferInfo = self

    /** The tmux paste buffer name. */
    def name: String = self.name()

    /** Stored buffer payload length in bytes. */
    def size: Int = self.size()
  }
}

/** Parsed tmux version with natural ordering. */
opaque type TmuxVersion = JavaTmuxVersion
object TmuxVersion {

  /** Constructs a released tmux version from `major`, `minor`, and `patch`. */
  def apply(major: Int, minor: Int, patch: String): TmuxVersion =
    new JavaTmuxVersion(major, minor, patch)

  /** Constructs a tmux version, optionally marked as a development build. */
  def apply(
      major: Int,
      minor: Int,
      patch: String,
      development: Boolean
  ): TmuxVersion =
    new JavaTmuxVersion(major, minor, patch, development)

  /** Constructs a tmux version including development and pre-release metadata.
    */
  def apply(
      major: Int,
      minor: Int,
      patch: String,
      development: Boolean,
      preRelease: String
  ): TmuxVersion =
    new JavaTmuxVersion(major, minor, patch, development, preRelease)

  /** Parses a tmux version string such as `"3.5a"` or `"next-3.6"`.
    *
    * @throws java.lang.IllegalArgumentException
    *   if `reported` is not a recognized tmux version string
    */
  def parse(reported: String): TmuxVersion = JavaTmuxVersion.parse(reported)

  /** Zero-cost wrapper over a Java `TmuxVersion`. */
  def apply(java: JavaTmuxVersion): TmuxVersion = java

  /** Zero-cost wrapper over a Java `TmuxVersion`. */
  def fromJava(java: JavaTmuxVersion): TmuxVersion = java

  /** Extracts `(major, minor, patch, development, preRelease)` for pattern
    * matching.
    */
  def unapply(
      version: TmuxVersion
  ): Some[
    (
        major: Int,
        minor: Int,
        patch: String,
        development: Boolean,
        preRelease: String
    )
  ] =
    Some(
      (
        major = version.major(),
        minor = version.minor(),
        patch = version.patch(),
        development = version.development(),
        preRelease = version.preRelease()
      )
    )
  private[scaladsl] def wrap(java: JavaTmuxVersion): TmuxVersion = java
  given CanEqual[TmuxVersion, TmuxVersion] = CanEqual.derived
  given CanEqual[TmuxVersion, JavaTmuxVersion] = CanEqual.derived
  given CanEqual[JavaTmuxVersion, TmuxVersion] = CanEqual.derived
  given Ordering[TmuxVersion] = (a, b) => a.compareTo(b)
  extension (self: TmuxVersion) {

    /** The underlying Java `TmuxVersion`. */
    def asJava: JavaTmuxVersion = self

    /** Major release number. */
    def major: Int = self.major()

    /** Minor release number. */
    def minor: Int = self.minor()

    /** Patch suffix (such as `"a"`), or empty if none. */
    def patch: String = self.patch()

    /** Whether this represents a development build (such as `next-3.6`). */
    def development: Boolean = self.development()

    /** Pre-release suffix (such as `"rc"`), or empty if none. */
    def preRelease: String = self.preRelease()

    /** Returns `true` if this version is at least `other`. */
    def atLeast(other: TmuxVersion): Boolean = self.atLeast(other.asJava)

    /** Returns `true` if this version shares the same release line as `other`.
      */
    def sameRelease(other: TmuxVersion): Boolean =
      self.sameRelease(other.asJava)

    /** Compares this version to `other` using tmux release ordering. */
    def compareTo(other: TmuxVersion): Int = self.compareTo(other.asJava)

    /** Returns `true` if this version precedes `other`. */
    def <(other: TmuxVersion): Boolean = self.compareTo(other.asJava) < 0

    /** Returns `true` if this version precedes or equals `other`. */
    def <=(other: TmuxVersion): Boolean = self.compareTo(other.asJava) <= 0

    /** Returns `true` if this version follows `other`. */
    def >(other: TmuxVersion): Boolean = self.compareTo(other.asJava) > 0

    /** Returns `true` if this version follows or equals `other`. */
    def >=(other: TmuxVersion): Boolean = self.compareTo(other.asJava) >= 0
  }
}

/** Result of one raw tmux invocation. */
opaque type CommandResult = JavaCommandResult
object CommandResult {

  /** Zero-cost wrapper over a Java `CommandResult`. */
  def fromJava(java: JavaCommandResult): CommandResult = java

  /** Extracts `(exitCode, stdout, stderr)` for pattern matching. */
  def unapply(
      result: CommandResult
  ): Some[(exitCode: Int, stdout: Vector[String], stderr: Vector[String])] =
    Some(
      (
        exitCode = result.exitCode(),
        stdout = result.stdout().asScala.toVector,
        stderr = result.stderr().asScala.toVector
      )
    )
  private[scaladsl] def wrap(java: JavaCommandResult): CommandResult = java
  given CanEqual[CommandResult, CommandResult] = CanEqual.derived
  given CanEqual[CommandResult, JavaCommandResult] = CanEqual.derived
  given CanEqual[JavaCommandResult, CommandResult] = CanEqual.derived
  extension (self: CommandResult) {

    /** The underlying Java `CommandResult`. */
    def asJava: JavaCommandResult = self

    /** Process exit status returned by tmux. */
    def exitCode: Int = self.exitCode()

    /** Standard output lines returned by tmux. */
    def stdout: Vector[String] = self.stdout().asScala.toVector

    /** Standard error lines returned by tmux. */
    def stderr: Vector[String] = self.stderr().asScala.toVector

    /** Whether tmux exited with status `0`. */
    def succeeded: Boolean = self.succeeded()
  }
}

/** Result of one operation inside a batch or command chain. */
opaque type OperationResult = JavaOperationResult
object OperationResult {

  /** Zero-cost wrapper over a Java `OperationResult`. */
  def fromJava(java: JavaOperationResult): OperationResult = java

  /** Extracts `(argv, outcome, stdout, stderr)` for pattern matching. */
  def unapply(
      result: OperationResult
  ): Some[
    (
        argv: Vector[String],
        outcome: OperationOutcome,
        stdout: Vector[String],
        stderr: Vector[String]
    )
  ] =
    Some(
      (
        argv = result.argv().asScala.toVector,
        outcome = OperationOutcome.wrap(result.outcome()),
        stdout = result.stdout().asScala.toVector,
        stderr = result.stderr().asScala.toVector
      )
    )
  private[scaladsl] def wrap(java: JavaOperationResult): OperationResult = java
  given CanEqual[OperationResult, OperationResult] = CanEqual.derived
  given CanEqual[OperationResult, JavaOperationResult] = CanEqual.derived
  given CanEqual[JavaOperationResult, OperationResult] = CanEqual.derived
  extension (self: OperationResult) {

    /** The underlying Java `OperationResult`. */
    def asJava: JavaOperationResult = self

    /** Argument vector issued for this operation. */
    def argv: Vector[String] = self.argv().asScala.toVector

    /** Outcome classification for this operation. */
    def outcome: OperationOutcome = OperationOutcome.wrap(self.outcome())

    /** Standard output lines produced by this operation. */
    def stdout: Vector[String] = self.stdout().asScala.toVector

    /** Standard error lines produced by this operation. */
    def stderr: Vector[String] = self.stderr().asScala.toVector

    /** Whether this operation completed successfully. */
    def succeeded: Boolean = self.succeeded()
  }
}

/** Result of a batch or command chain. */
opaque type BatchResult = JavaBatchResult
object BatchResult {

  /** Zero-cost wrapper over a Java `BatchResult`. */
  def fromJava(java: JavaBatchResult): BatchResult = java

  /** Extracts `(operations, succeeded, failure)` for pattern matching. */
  def unapply(
      result: BatchResult
  ): Some[
    (
        operations: Vector[OperationResult],
        succeeded: Boolean,
        failure: Option[OperationResult]
    )
  ] =
    Some(
      (
        operations = result.operations().asScala.toVector,
        succeeded = result.succeeded(),
        failure = result.failure().toScala
      )
    )
  private[scaladsl] def wrap(java: JavaBatchResult): BatchResult = java
  given CanEqual[BatchResult, BatchResult] = CanEqual.derived
  given CanEqual[BatchResult, JavaBatchResult] = CanEqual.derived
  given CanEqual[JavaBatchResult, BatchResult] = CanEqual.derived
  extension (self: BatchResult) {

    /** The underlying Java `BatchResult`. */
    def asJava: JavaBatchResult = self

    /** Per-operation results in submission order. */
    def operations: Vector[OperationResult] =
      self.operations().asScala.toVector

    /** Whether every operation in the batch completed successfully. */
    def succeeded: Boolean = self.succeeded()

    /** The first failing operation, if any. */
    def failure: Option[OperationResult] = self.failure().toScala
  }
}

/** Result of running a command inside a pane. */
opaque type PaneRun = JavaPaneRun
object PaneRun {

  /** Why a pane command run ended. */
  enum Outcome derives CanEqual {
    case Finished, TimedOut, ServerGone

    /** Converts this outcome to Java's `PaneRun.Outcome`. */
    def asJava: JavaPaneRun.Outcome = this match {
      case Finished   => JavaPaneRun.Outcome.FINISHED
      case TimedOut   => JavaPaneRun.Outcome.TIMED_OUT
      case ServerGone => JavaPaneRun.Outcome.SERVER_GONE
    }
  }
  object Outcome {
    private given CanEqual[JavaPaneRun.Outcome, JavaPaneRun.Outcome] =
      CanEqual.derived

    /** Converts a Java `PaneRun.Outcome` into the Scala enum. */
    def fromJava(java: JavaPaneRun.Outcome): Outcome = wrap(java)
    private[scaladsl] def wrap(java: JavaPaneRun.Outcome): Outcome =
      java match {
        case JavaPaneRun.Outcome.FINISHED    => Finished
        case JavaPaneRun.Outcome.TIMED_OUT   => TimedOut
        case JavaPaneRun.Outcome.SERVER_GONE => ServerGone
      }
  }

  /** Zero-cost wrapper over a Java `PaneRun`. */
  def fromJava(java: JavaPaneRun): PaneRun = java

  /** Extracts `(outcome, exitStatus, output, exact)` for pattern matching. */
  def unapply(
      run: PaneRun
  ): Some[
    (
        outcome: Outcome,
        exitStatus: Option[Int],
        output: Vector[String],
        exact: Boolean
    )
  ] =
    Some(
      (
        outcome = Outcome.wrap(run.outcome()),
        exitStatus = run.exitStatus().toScala,
        output = run.output().asScala.toVector,
        exact = run.exact()
      )
    )
  private[scaladsl] def wrap(java: JavaPaneRun): PaneRun = java
  given CanEqual[PaneRun, PaneRun] = CanEqual.derived
  given CanEqual[PaneRun, JavaPaneRun] = CanEqual.derived
  given CanEqual[JavaPaneRun, PaneRun] = CanEqual.derived
  extension (self: PaneRun) {

    /** The underlying Java `PaneRun`. */
    def asJava: JavaPaneRun = self

    /** Whether the command finished, timed out, or lost the server. */
    def outcome: Outcome = Outcome.wrap(self.outcome())

    /** Process exit status when the command finished normally. */
    def exitStatus: Option[Int] = self.exitStatus().toScala

    /** Captured output lines produced by the command. */
    def output: Vector[String] = self.output().asScala.toVector

    /** Whether the captured output came from exact delimiter framing without
      * truncation or fallback matching.
      */
    def exact: Boolean = self.exact()

    /** Whether the command finished with exit status `0`. */
    def succeeded: Boolean = self.succeeded()
  }
}

/** Outcome of waiting for text plus the screen lines read. */
opaque type TextWait = JavaTextWait
object TextWait {

  /** Zero-cost wrapper over a Java `TextWait`. */
  def fromJava(java: JavaTextWait): TextWait = java

  /** Extracts `(outcome, output)` for pattern matching. */
  def unapply(
      wait: TextWait
  ): Some[(outcome: TextOutcome, output: Vector[String])] =
    Some(
      (
        outcome = TextOutcome.wrap(wait.outcome()),
        output = wait.output().asScala.toVector
      )
    )
  private[scaladsl] def wrap(java: JavaTextWait): TextWait = java
  given CanEqual[TextWait, TextWait] = CanEqual.derived
  given CanEqual[TextWait, JavaTextWait] = CanEqual.derived
  given CanEqual[JavaTextWait, TextWait] = CanEqual.derived
  extension (self: TextWait) {

    /** The underlying Java `TextWait`. */
    def asJava: JavaTextWait = self

    /** Why waiting for the target text ended. */
    def outcome: TextOutcome = TextOutcome.wrap(self.outcome())

    /** Screen lines captured when the wait ended. */
    def output: Vector[String] = self.output().asScala.toVector
  }
}
