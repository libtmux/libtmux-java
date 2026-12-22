package io.github.libtmux.scaladsl.oxdirect

import io.github.libtmux.scaladsl as direct
import io.github.libtmux.scaladsl.live as directLive

export io.github.libtmux.scaladsl.{
  Batch,
  CaptureEnd,
  CaptureStart,
  CommandChain,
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
type Buffers = direct.Buffers
val Buffers: direct.Buffers.type = direct.Buffers
type CaptureSpec = direct.CaptureSpec
val CaptureSpec: direct.CaptureSpec.type = direct.CaptureSpec
type CapturedServer = direct.CapturedServer
val CapturedServer: direct.CapturedServer.type = direct.CapturedServer
type Channel = direct.Channel
val Channel: direct.Channel.type = direct.Channel
type Client = direct.Client
val Client: direct.Client.type = direct.Client
type ClientAttachment = direct.ClientAttachment
val ClientAttachment: direct.ClientAttachment.type = direct.ClientAttachment
type ClientState = direct.ClientState
val ClientState: direct.ClientState.type = direct.ClientState
type CommandResult = direct.CommandResult
val CommandResult: direct.CommandResult.type = direct.CommandResult
type Commands = direct.Commands
val Commands: direct.Commands.type = direct.Commands
type ControlClient = direct.ControlClient
val ControlClient: direct.ControlClient.type = direct.ControlClient
type ControlEvent = direct.ControlEvent
val ControlEvent: direct.ControlEvent.type = direct.ControlEvent
type ControlReply = direct.ControlReply
val ControlReply: direct.ControlReply.type = direct.ControlReply
type Dimensions = direct.Dimensions
val Dimensions: direct.Dimensions.type = direct.Dimensions
type Environment = direct.Environment
val Environment: direct.Environment.type = direct.Environment
type Hooks = direct.Hooks
val Hooks: direct.Hooks.type = direct.Hooks
type Keys = direct.Keys
val Keys: direct.Keys.type = direct.Keys
type LiveView = directLive.LiveView
val LiveView: directLive.LiveView.type = directLive.LiveView
type MessageLog = direct.MessageLog
val MessageLog: direct.MessageLog.type = direct.MessageLog
type OperationReport = direct.OperationReport
val OperationReport: direct.OperationReport.type = direct.OperationReport
type OperationResult = direct.OperationResult
val OperationResult: direct.OperationResult.type = direct.OperationResult
type Options = direct.Options
val Options: direct.Options.type = direct.Options
type Pane = direct.Pane
val Pane: direct.Pane.type = direct.Pane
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
type Prompt = direct.Prompt
val Prompt: direct.Prompt.type = direct.Prompt
type Server = direct.Server
val Server: direct.Server.type = direct.Server
type ServerConfig = direct.ServerConfig
val ServerConfig: direct.ServerConfig.type = direct.ServerConfig
type ServerIdentity = direct.ServerIdentity
val ServerIdentity: direct.ServerIdentity.type = direct.ServerIdentity
type ServerLaunch = direct.ServerLaunch
val ServerLaunch: direct.ServerLaunch.type = direct.ServerLaunch
type ServerSnapshot = direct.ServerSnapshot
val ServerSnapshot: direct.ServerSnapshot.type = direct.ServerSnapshot
type Session = direct.Session
val Session: direct.Session.type = direct.Session
type SessionId = direct.SessionId
val SessionId: direct.SessionId.type = direct.SessionId
type SessionSpec = direct.SessionSpec
val SessionSpec: direct.SessionSpec.type = direct.SessionSpec
type SessionState = direct.SessionState
val SessionState: direct.SessionState.type = direct.SessionState
type Shell = direct.Shell
val Shell: direct.Shell.type = direct.Shell
type SplitSpec = direct.SplitSpec
val SplitSpec: direct.SplitSpec.type = direct.SplitSpec
type Termination = direct.Termination
val Termination: direct.Termination.type = direct.Termination
type TextWait = direct.TextWait
val TextWait: direct.TextWait.type = direct.TextWait
type TmuxVersion = direct.TmuxVersion
val TmuxVersion: direct.TmuxVersion.type = direct.TmuxVersion
type Window = direct.Window
val Window: direct.Window.type = direct.Window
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

export io.github.libtmux.scaladsl.live.LiveView.{Capture, View}
// `scaladsl.streaming.{values, failOnGap, decodeUtf8}` are intentionally not
// re-exported here because `Flows.{values, failOnGap, decodeUtf8}` occupy those
// names for Ox `Flow[Delivery[...]]`. Use `Flows.observation(obs)` or import
// `io.github.libtmux.scaladsl.streaming.*` directly for `Iterator` extensions.
export io.github.libtmux.scaladsl.streaming.Observation
export io.github.libtmux.scaladsl.query.{
  CardinalityError,
  Expr,
  QueryTarget,
  atMostOne,
  exactlyOne
}
