package io.github.libtmux.scaladsl.live

import io.github.libtmux.scaladsl.{CapturedServer, ServerSnapshot, Session}
import io.github.libtmux.snapshot.ServerMirror as JavaServerMirror
import java.time.Duration as JavaDuration
import scala.concurrent.duration.FiniteDuration
import scala.jdk.DurationConverters.*
import scala.jdk.OptionConverters.*

/** A live view of one tmux server's sessions, windows, panes and clients,
  * opaque over Java's [[io.github.libtmux.snapshot.ServerMirror ServerMirror]].
  */
opaque type LiveView <: AutoCloseable = JavaServerMirror

object LiveView {

  /** One published view of a live server mirror. */
  final case class View(epoch: Long, snapshot: ServerSnapshot) derives CanEqual

  /** One published authenticated capture of a live server mirror. */
  final case class Capture(epoch: Long, capture: CapturedServer)
      derives CanEqual

  given CanEqual[LiveView, LiveView] = CanEqual.derived

  private[scaladsl] def wrapView(java: JavaServerMirror.View): View =
    View(java.epoch(), ServerSnapshot.wrap(java.snapshot()))

  private[scaladsl] def wrapCapture(java: JavaServerMirror.Capture): Capture =
    Capture(java.epoch(), CapturedServer.wrap(java.capture()))

  // awaitNewer unmounts virtual threads and wakes on publication or close;
  // 24 hours is only an upper bound per loop iteration, never a polling delay.
  private[live] val AwaitBudget: JavaDuration = JavaDuration.ofHours(24)

  @annotation.tailrec
  private def following(
      self: JavaServerMirror,
      epoch: Long
  ): Option[(View, Long)] =
    self.awaitNewer(epoch, AwaitBudget).toScala match {
      case Some(next) =>
        val wrapped = wrapView(next)
        Some((wrapped, wrapped.epoch))
      case None if self.isEnded() =>
        self.cause().toScala.foreach(cause => throw cause)
        None
      case None => following(self, epoch)
    }

  /** Listens through a control client attached to `anchor`, rebuilding on every
    * announcement.
    *
    * @throws io.github.libtmux.exception.UnsupportedFeatureException
    *   if the server does not support managed control mode (tmux 3.7+)
    * @throws io.github.libtmux.exception.TargetGoneException
    *   if `anchor` or its server is gone
    * @throws io.github.libtmux.exception.LibTmuxException
    *   if control attach fails or times out
    */
  def attach(anchor: Session): LiveView = JavaServerMirror.open(anchor.asJava)

  /** As [[attach(anchor:io\.github\.libtmux\.scaladsl\.Session)* attach]], also
    * rebuilding when nothing has been announced for `refreshEvery`.
    */
  def attach(anchor: Session, refreshEvery: FiniteDuration): LiveView =
    JavaServerMirror.open(anchor.asJava, refreshEvery.toJava)

  /** As
    * [[attach(anchor:io\.github\.libtmux\.scaladsl\.Session,refreshEvery:scala\.concurrent\.duration\.FiniteDuration)* attach]],
    * bounding each control-client attach attempt by `attachTimeout`.
    */
  def attach(
      anchor: Session,
      attachTimeout: FiniteDuration,
      refreshEvery: FiniteDuration
  ): LiveView =
    JavaServerMirror.open(
      anchor.asJava,
      attachTimeout.toJava,
      refreshEvery.toJava
    )

  extension (self: LiveView) {

    /** The underlying Java mirror. Opaque wrapping is free, so this never
      * copies scope or state.
      */
    def asJava: JavaServerMirror = self

    /** The latest published view. Never blocks. */
    def current: View = wrapView(self.current())

    /** The latest published epoch paired with its authenticated capture. Never
      * blocks.
      */
    def currentCapture: Capture = wrapCapture(self.currentCapture())

    /** Waits for a view newer than `epoch`, or empty when `timeout` passed
      * first or this mirror ended; [[isEnded]] and [[cause]] tell those apart.
      *
      * @throws java.lang.InterruptedException
      *   if the calling thread is interrupted while waiting
      */
    def awaitNewer(epoch: Long, timeout: FiniteDuration): Option[View] =
      self.awaitNewer(epoch, timeout.toJava).toScala.map(wrapView)

    /** Whether this mirror has stopped publishing, because it was closed or its
      * anchor has gone.
      */
    def isEnded: Boolean = self.isEnded()

    /** Why this mirror ended, when something other than
      * [[java.lang.AutoCloseable#close close]] ended it.
      */
    def cause: Option[Throwable] = self.cause().toScala

    /** The current view, then the latest newer view available at each read,
      * blocking between them. Intermediate views may coalesce. Ends when this
      * view is closed, and throws [[cause]] when its anchor or server has gone.
      */
    def snapshots: Iterator[View] = {
      val now = wrapView(self.current())
      Iterator.single(now) ++ snapshotsAfter(now.epoch)
    }

    /** The latest view newer than `epoch`, then the latest newer view at each
      * read, blocking between them. Intermediate views may coalesce. Ends and
      * throws as [[snapshots]] does.
      */
    def snapshotsAfter(epoch: Long): Iterator[View] =
      Iterator.unfold(epoch)(previous => LiveView.following(self, previous))
  }
}
