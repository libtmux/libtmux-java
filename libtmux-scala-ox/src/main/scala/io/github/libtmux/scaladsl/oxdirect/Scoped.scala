package io.github.libtmux.scaladsl.oxdirect

import io.github.libtmux.Server as JavaServer
import ox.{Ox, useCloseableInScope}
import scala.concurrent.duration.*

/** Opens a client for `config` and closes it when the enclosing `Ox` scope
  * ends.
  *
  * @throws java.lang.IllegalArgumentException
  *   if `config` is invalid
  */
def openInScope(config: ServerConfig)(using Ox): Server =
  useCloseableInScope(Server.open(config))

/** Starts a private tmux server and stops it (removing its directory) when the
  * enclosing `Ox` scope ends.
  *
  * @throws io.github.libtmux.exception.LibTmuxException
  *   if tmux cannot be started or fails to become ready
  */
def startInScope(launch: ServerLaunch = ServerLaunch())(using Ox): Server =
  useCloseableInScope(Server.start(launch))

/** Adopts a Java server and closes it when the enclosing `Ox` scope ends. */
def adoptInScope(server: JavaServer)(using Ox): Server =
  useCloseableInScope(Server.adopt(server))

/** Attaches a live view to `anchor` and closes it when the enclosing `Ox` scope
  * ends.
  *
  * @throws io.github.libtmux.exception.UnsupportedFeatureException
  *   if tmux does not support managed control mode (3.7+)
  * @throws io.github.libtmux.exception.TargetGoneException
  *   if `anchor` or its server is gone
  * @throws io.github.libtmux.exception.LibTmuxException
  *   if control attach fails or times out
  */
def liveViewInScope(anchor: Session)(using Ox): LiveView =
  useCloseableInScope(LiveView.attach(anchor))

/** Attaches a live view to `anchor` with periodic refresh `refreshEvery`,
  * closing it when the enclosing `Ox` scope ends.
  *
  * @throws io.github.libtmux.exception.UnsupportedFeatureException
  *   if tmux does not support managed control mode (3.7+)
  * @throws io.github.libtmux.exception.TargetGoneException
  *   if `anchor` or its server is gone
  * @throws io.github.libtmux.exception.LibTmuxException
  *   if control attach fails or times out
  */
def liveViewInScope(anchor: Session, refreshEvery: FiniteDuration)(using
    Ox
): LiveView =
  useCloseableInScope(LiveView.attach(anchor, refreshEvery))

/** Attaches a live view to `anchor` with `attachTimeout` and `refreshEvery`,
  * closing it when the enclosing `Ox` scope ends.
  *
  * @throws io.github.libtmux.exception.UnsupportedFeatureException
  *   if tmux does not support managed control mode (3.7+)
  * @throws io.github.libtmux.exception.TargetGoneException
  *   if `anchor` or its server is gone
  * @throws io.github.libtmux.exception.LibTmuxException
  *   if control attach fails or times out
  */
def liveViewInScope(
    anchor: Session,
    attachTimeout: FiniteDuration,
    refreshEvery: FiniteDuration
)(using Ox): LiveView =
  useCloseableInScope(LiveView.attach(anchor, attachTimeout, refreshEvery))

/** Attaches a fenced control client to `session` through `session.server` and
  * closes it when the enclosing `Ox` scope ends.
  *
  * @throws io.github.libtmux.exception.UnsupportedFeatureException
  *   if tmux does not support managed control mode (3.7+)
  * @throws io.github.libtmux.exception.TargetGoneException
  *   if `session` or its server is gone
  * @throws io.github.libtmux.exception.LibTmuxException
  *   if control attach fails or times out
  */
def controlInScope(session: Session)(using Ox): ControlClient =
  useCloseableInScope(ControlClient.attach(session))

/** Attaches a fenced control client to `session` with `timeout` through
  * `session.server` and closes it when the enclosing `Ox` scope ends.
  *
  * @throws io.github.libtmux.exception.UnsupportedFeatureException
  *   if tmux does not support managed control mode (3.7+)
  * @throws io.github.libtmux.exception.TargetGoneException
  *   if `session` or its server is gone
  * @throws io.github.libtmux.exception.LibTmuxException
  *   if control attach fails or times out
  */
def controlInScope(session: Session, timeout: FiniteDuration)(using
    Ox
): ControlClient =
  useCloseableInScope(ControlClient.attach(session, timeout))

/** Attaches a control client to `session` through `server` and closes it when
  * the enclosing `Ox` scope ends.
  *
  * @throws io.github.libtmux.exception.UnsupportedFeatureException
  *   if tmux does not support managed control mode (3.7+)
  * @throws io.github.libtmux.exception.TargetGoneException
  *   if `session` or the captured daemon is gone
  * @throws io.github.libtmux.exception.LibTmuxException
  *   if control attach fails or times out
  */
def controlInScope(server: Server, session: Session)(using Ox): ControlClient =
  useCloseableInScope(server.control(session))

/** Attaches a control client to `session` with `timeout` through `server` and
  * closes it when the enclosing `Ox` scope ends.
  *
  * @throws io.github.libtmux.exception.UnsupportedFeatureException
  *   if tmux does not support managed control mode (3.7+)
  * @throws io.github.libtmux.exception.TargetGoneException
  *   if `session` or the captured daemon is gone
  * @throws io.github.libtmux.exception.LibTmuxException
  *   if control attach fails or times out
  */
def controlInScope(
    server: Server,
    session: Session,
    timeout: FiniteDuration
)(using Ox): ControlClient =
  useCloseableInScope(server.control(session, timeout))

/** Attaches a control client lazily without an incarnation guard and closes it
  * when the enclosing `Ox` scope ends. Prefer [[controlInScope]] when a
  * captured `Session` handle is available.
  *
  * @throws io.github.libtmux.exception.UnsupportedFeatureException
  *   if tmux does not support managed control mode (3.7+)
  * @throws io.github.libtmux.exception.LibTmuxException
  *   if control attach fails or times out
  */
def controlUnfencedInScope(
    config: ServerConfig,
    session: SessionId,
    timeout: FiniteDuration = 30.seconds
)(using Ox): ControlClient =
  useCloseableInScope(ControlClient.attachUnfenced(config, session, timeout))

/** Subscribes to pane output on `control` and closes the observation when the
  * enclosing `Ox` scope ends.
  *
  * @throws java.lang.IllegalArgumentException
  *   if `capacity <= 0`
  */
def outputInScope(control: ControlClient, capacity: Int)(using
    Ox
): Observation[PaneOutput] =
  useCloseableInScope(control.subscribeOutput(capacity))

/** As
  * [[outputInScope(control:io\.github\.libtmux\.scaladsl\.ControlClient,capacity:Int)* outputInScope]],
  * also bounding queued payload at `maxBytes` bytes.
  *
  * @throws java.lang.IllegalArgumentException
  *   if `capacity <= 0` or `maxBytes <= 0`
  */
def outputInScope(
    control: ControlClient,
    capacity: Int,
    maxBytes: Long
)(using Ox): Observation[PaneOutput] =
  useCloseableInScope(control.subscribeOutput(capacity, maxBytes))

/** Subscribes to control notifications on `control` and closes the observation
  * when the enclosing `Ox` scope ends.
  *
  * @throws java.lang.IllegalArgumentException
  *   if `capacity <= 0`
  */
def eventsInScope(control: ControlClient, capacity: Int)(using
    Ox
): Observation[ControlEvent] =
  useCloseableInScope(control.subscribeEvents(capacity))
