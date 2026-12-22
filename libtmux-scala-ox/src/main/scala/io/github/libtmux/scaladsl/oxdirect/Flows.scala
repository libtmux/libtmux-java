package io.github.libtmux.scaladsl.oxdirect

import io.github.libtmux.control.EventSubscription
import io.github.libtmux.scaladsl.{
  ControlClient,
  ControlEvent,
  Delivery,
  PaneId,
  PaneOutput,
  PaneOutputDecoder
}
import io.github.libtmux.scaladsl.live.LiveView
import io.github.libtmux.scaladsl.streaming.Observation
import ox.flow.Flow

/** An Ox `Flow` over a subscription, a control client, or a live view, for a
  * supervised scope.
  */
object Flows {

  /** One `Flow` element per step from a Scala
    * [[io.github.libtmux.scaladsl.streaming.Observation Observation]], closing
    * the underlying subscription stream when collection ends or the fork is
    * cancelled. A second concurrent collection throws `IllegalStateException`.
    */
  def observation[T](obs: Observation[T]): Flow[Delivery[T]] =
    Flow.usingEmit { emit =>
      obs.forEachStep(emit.apply)
    }

  /** Low-level escape hatch over a raw Java
    * [[io.github.libtmux.control.EventSubscription EventSubscription]]. Prefer
    * [[observation]], [[output]], or [[events]] for Scala-wrapped deliveries.
    * Collecting the flow takes the subscription for good and closes it when
    * collection ends or the fork is cancelled. A second concurrent collection
    * throws `IllegalStateException`.
    */
  def subscription[T](sub: EventSubscription[T]): Flow[Delivery[T]] =
    Flow.usingEmit { emit =>
      val steps = sub.stream()
      runWithClose(steps.forEach(step => emit(Delivery.wrap(step))))(
        steps.close()
      )
    }

  /** Pane output pushed through `control`, subscribing lazily when collected
    * and closing the subscription when collection finishes or the fork is
    * cancelled. Callers needing cumulative drop or byte-pressure counters
    * (`droppedCount`, `droppedBytes`, `retainedBytes`) should acquire an
    * `Observation` via `outputInScope` and stream it with `Flows.observation`.
    */
  def output(
      control: ControlClient,
      capacity: Int
  ): Flow[Delivery[PaneOutput]] =
    mappedSubscription(
      () => control.asJava.subscribeOutput(capacity),
      PaneOutput.wrap
    )

  /** As
    * [[output(control:io\.github\.libtmux\.scaladsl\.ControlClient,capacity:Int)* output]],
    * also bounding queued payload at `maxBytes` bytes. Callers needing
    * cumulative drop or byte-pressure counters (`droppedCount`, `droppedBytes`,
    * `retainedBytes`) should acquire an `Observation` via `outputInScope` and
    * stream it with `Flows.observation`.
    */
  def output(
      control: ControlClient,
      capacity: Int,
      maxBytes: Long
  ): Flow[Delivery[PaneOutput]] =
    mappedSubscription(
      () => control.asJava.subscribeOutput(capacity, maxBytes),
      PaneOutput.wrap
    )

  /** Typed control notifications pushed through `control`, subscribing lazily
    * when collected and closing the subscription when collection finishes or
    * the fork is cancelled. Callers needing cumulative drop counters
    * (`droppedCount`) should acquire an `Observation` via `eventsInScope` and
    * stream it with `Flows.observation`.
    */
  def events(
      control: ControlClient,
      capacity: Int
  ): Flow[Delivery[ControlEvent]] =
    mappedSubscription(
      () => control.asJava.subscribeEvents(capacity),
      ControlEvent.wrap
    )

  /** The current view when collection starts, then the latest newer view
    * available at each read. Intermediate views may coalesce. Ending or
    * cancelling collection does not close the shared `LiveView`. Streams emit
    * lightweight `View` snapshots; call `currentCapture` when authenticated
    * handles are needed.
    */
  def liveView(view: LiveView): Flow[LiveView.View] =
    Flow.usingEmit { emit =>
      view.snapshots.foreach(emit.apply)
    }

  /** Views strictly newer than `epoch`, coalescing intermediate updates. Ending
    * or cancelling collection does not close the shared `LiveView`. Streams
    * emit lightweight `View` snapshots; call `currentCapture` when
    * authenticated handles are needed.
    */
  def liveViewAfter(view: LiveView, epoch: Long): Flow[LiveView.View] =
    Flow.usingEmit { emit =>
      view.snapshotsAfter(epoch).foreach(emit.apply)
    }

  extension [A](flow: Flow[Delivery[A]]) {

    /** Drops gap markers and emits only retained events. */
    def values: Flow[A] =
      flow.collect { case Delivery.Event(value) => value }

    /** Emits retained events and fails with
      * [[io.github.libtmux.scaladsl.ObservationGapException ObservationGapException]]
      * on the first gap.
      */
    def failOnGap: Flow[A] =
      flow.map(_.kept)
  }

  extension (flow: Flow[Delivery[PaneOutput]]) {

    /** Incrementally decodes UTF-8 bytes per pane across chunk boundaries using
      * a fresh [[PaneOutputDecoder]] per collection, emitting
      * `(PaneId, String)` pairs for non-empty decoded chunks, calling `reset()`
      * on each [[Delivery.Gap]] (and forwarding the gap), and flushing any
      * remaining partial bytes via `finish()` when the flow ends normally.
      *
      * @param maxTrackedPanes
      *   maximum number of panes with buffered partial UTF-8 bytes
      * @throws java.lang.IllegalArgumentException
      *   when the flow is collected, if `maxTrackedPanes <= 0`
      */
    def decodeUtf8(
        maxTrackedPanes: Int = 64
    ): Flow[Delivery[(PaneId, String)]] =
      Flow.usingEmit { emit =>
        require(maxTrackedPanes > 0, "maxTrackedPanes must be positive")
        val decoder = PaneOutputDecoder(maxTrackedPanes)
        flow.runForeach {
          case Delivery.Gap(missed) =>
            decoder.reset()
            emit(Delivery.Gap(missed))
          case Delivery.Event(chunk) =>
            val text = decoder.decode(chunk)
            if (text.nonEmpty) emit(Delivery.Event((chunk.pane, text)))
        }
        decoder.finish().foreach { pair =>
          emit(Delivery.Event(pair))
        }
      }
  }

  private def mappedSubscription[J, A](
      open: () => EventSubscription[J],
      wrap: J => A
  ): Flow[Delivery[A]] =
    Flow.usingEmit { emit =>
      val sub = open()
      val steps = acquireStream(() => sub.stream(), () => sub.close())
      runWithClose(
        steps.forEach { step =>
          emit(Delivery.wrapMapped(step, wrap))
        }
      )(steps.close())
    }

  private[oxdirect] def runWithClose[A](body: => A)(close: => Unit): A = {
    var primary: Option[Throwable] = None
    try body
    catch {
      case t: Throwable =>
        primary = Some(t)
        throw t
    } finally {
      try close
      catch {
        case c: Throwable =>
          primary match {
            case Some(err) => err.addSuppressed(c)
            case None      => throw c
          }
      }
    }
  }

  private[oxdirect] def acquireStream[S](
      stream: () => S,
      close: () => Unit
  ): S =
    try stream()
    catch {
      case t: Throwable =>
        try close()
        catch {
          case c: Throwable => t.addSuppressed(c)
        }
        throw t
    }
}

export Flows.{decodeUtf8, failOnGap, values}
