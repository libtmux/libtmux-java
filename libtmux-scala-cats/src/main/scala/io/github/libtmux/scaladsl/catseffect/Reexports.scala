package io.github.libtmux.scaladsl.catseffect

import io.github.libtmux.scaladsl as direct

export io.github.libtmux.scaladsl.{
  CaptureEnd,
  CaptureStart,
  Delivery,
  Direction,
  DispatchOutcome,
  EndReason,
  ExitBehavior,
  Idempotence,
  Layout,
  Notification,
  ObservationGapException,
  OperationOutcome,
  OptionKey,
  PaneMode,
  PaneSize,
  PaneStart,
  ServerEndpoint,
  SessionSizing,
  SplitDirection,
  TextOutcome,
  TrailingSpace,
  WakeReason,
  WindowCollision,
  WindowLayout,
  WindowPlacement
}

// Explicit type + singleton val aliases for top-level opaque types. In Scala
// 3.9/3.10, `export` on a top-level `opaque type` drops companion extension
// lookup across modules (even for single-type files). Explicit `type` +
// singleton `val` aliases preserve companion extensions and `CanEqual` givens.
type BatchResult = direct.BatchResult
val BatchResult: direct.BatchResult.type = direct.BatchResult
type BufferInfo = direct.BufferInfo
val BufferInfo: direct.BufferInfo.type = direct.BufferInfo
type CaptureSpec = direct.CaptureSpec
val CaptureSpec: direct.CaptureSpec.type = direct.CaptureSpec
type ClientState = direct.ClientState
val ClientState: direct.ClientState.type = direct.ClientState
type CommandResult = direct.CommandResult
val CommandResult: direct.CommandResult.type = direct.CommandResult
type ControlEvent = direct.ControlEvent
val ControlEvent: direct.ControlEvent.type = direct.ControlEvent
type ControlReply = direct.ControlReply
val ControlReply: direct.ControlReply.type = direct.ControlReply
type Dimensions = direct.Dimensions
val Dimensions: direct.Dimensions.type = direct.Dimensions
type OperationReport = direct.OperationReport
val OperationReport: direct.OperationReport.type = direct.OperationReport
type OperationResult = direct.OperationResult
val OperationResult: direct.OperationResult.type = direct.OperationResult
type PaneEdges = direct.PaneEdges
val PaneEdges: direct.PaneEdges.type = direct.PaneEdges
type PaneId = direct.PaneId
val PaneId: direct.PaneId.type = direct.PaneId
type PaneOutput = direct.PaneOutput
val PaneOutput: direct.PaneOutput.type = direct.PaneOutput
type PaneOutputDecoder = direct.PaneOutputDecoder
val PaneOutputDecoder: direct.PaneOutputDecoder.type = direct.PaneOutputDecoder
type PanePosition = direct.PanePosition
val PanePosition: direct.PanePosition.type = direct.PanePosition
type PaneRun = direct.PaneRun
val PaneRun: direct.PaneRun.type = direct.PaneRun
type PaneState = direct.PaneState
val PaneState: direct.PaneState.type = direct.PaneState
type ServerConfig = direct.ServerConfig
val ServerConfig: direct.ServerConfig.type = direct.ServerConfig
type ServerIdentity = direct.ServerIdentity
val ServerIdentity: direct.ServerIdentity.type = direct.ServerIdentity
type ServerLaunch = direct.ServerLaunch
val ServerLaunch: direct.ServerLaunch.type = direct.ServerLaunch
type ServerSnapshot = direct.ServerSnapshot
val ServerSnapshot: direct.ServerSnapshot.type = direct.ServerSnapshot
type SessionId = direct.SessionId
val SessionId: direct.SessionId.type = direct.SessionId
type SessionSpec = direct.SessionSpec
val SessionSpec: direct.SessionSpec.type = direct.SessionSpec
type SessionState = direct.SessionState
val SessionState: direct.SessionState.type = direct.SessionState
type SplitSpec = direct.SplitSpec
val SplitSpec: direct.SplitSpec.type = direct.SplitSpec
type Termination = direct.Termination
val Termination: direct.Termination.type = direct.Termination
type TextWait = direct.TextWait
val TextWait: direct.TextWait.type = direct.TextWait
type TmuxVersion = direct.TmuxVersion
val TmuxVersion: direct.TmuxVersion.type = direct.TmuxVersion
type WindowContext = direct.WindowContext
val WindowContext: direct.WindowContext.type = direct.WindowContext
type WindowId = direct.WindowId
val WindowId: direct.WindowId.type = direct.WindowId
type WindowIndex = direct.WindowIndex
val WindowIndex: direct.WindowIndex.type = direct.WindowIndex
type WindowSpec = direct.WindowSpec
val WindowSpec: direct.WindowSpec.type = direct.WindowSpec
type WindowState = direct.WindowState
val WindowState: direct.WindowState.type = direct.WindowState

// `Capture` is intentionally NOT re-exported here because
// `catseffect.LiveView.Capture[F]` is the effectful capture returned by
// `LiveView[F].currentCapture`.
export io.github.libtmux.scaladsl.live.LiveView.View
// `Expr` and `QueryTarget` parameterize over direct handle types
// (`direct.Pane`, `direct.Session`, `direct.Window`, `direct.Client`) because
// Cats companion fields (`catseffect.Pane.title`, etc.) produce
// `Expr[direct.Pane]` for server-side pushdown.
export io.github.libtmux.scaladsl.query.{
  CardinalityError,
  Expr,
  QueryTarget,
  atMostOne,
  exactlyOne
}
