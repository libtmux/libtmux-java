package io.github.libtmux.scaladsl.catseffect

import cats.effect.{Async, Resource}
import cats.syntax.all.*
import fs2.{Chunk, Pull, RaiseThrowable, Stream}
import io.github.libtmux.control.EventSubscription
import io.github.libtmux.scaladsl.{
  Delivery,
  EndReason,
  ObservationGapException,
  PaneId,
  PaneOutput,
  PaneOutputDecoder,
  Termination
}
import java.util.concurrent.atomic.AtomicBoolean
import scala.jdk.OptionConverters.*

/** Pulls a bounded Java subscription with one active stream consumer. A full
  * buffer yields a `Delivery.Gap` in this stream before the events that remain.
  * FS2 demand does not provide tmux backpressure. A subscription does not
  * reconnect: attach again and read a snapshot.
  */
final class Observation[F[_], A] private[catseffect] (
    private[catseffect] val underlying: EventSubscription[?],
    private val ownerClosed: AtomicBoolean,
    private val pollOne: () => Option[Delivery[A]]
)(using F: Async[F]) {

  /** The underlying Java event subscription: the one escape hatch. */
  def asJava: EventSubscription[?] = underlying
  private val closed = new AtomicBoolean(false)
  private val reading = new AtomicBoolean(false)

  private val ready: F[Unit] = F.async[Unit] { wake =>
    F.delay {
      underlying.onReady(() => wake(Right(())))
      Some(F.delay(underlying.clearReady()))
    }
  }

  private def pull: F[Option[Delivery[A]]] =
    F.delay {
      pollOne() match {
        case some @ Some(_)                 => Right(some)
        case None if !underlying.isClosed() => Left(())
        case None                           =>
          // Non-destructive ends leave a final event/gap readable after isClosed flips true.
          pollOne() match {
            case some @ Some(_) => Right(some)
            case None           => Right(None)
          }
      }
    }.flatMap {
      case Right(some @ Some(_)) => F.pure(some)
      case Left(())              => ready >> pull
      case Right(None)           => terminalOutcome
    }

  private def terminalOutcome: F[Option[Delivery[A]]] =
    F.delay {
      (
        underlying.termination().toScala,
        closed.get() || ownerClosed.get(),
        underlying.cause().toScala
      )
    }.flatMap {
      case (Some(term), deliberatelyClosed, _) =>
        term.cause().toScala match {
          case Some(cause)                => F.raiseError(cause)
          case None if deliberatelyClosed => F.pure(None)
          case None                       =>
            val reason = EndReason.wrap(term.reason())
            if (reason == EndReason.Closed || reason == EndReason.Completed)
              F.pure(None)
            else F.raiseError(new Observation.UnknownCause(reason))
        }
      case (None, true, _)            => F.pure(None)
      case (None, false, Some(cause)) => F.raiseError(cause)
      case (None, false, None) => F.raiseError(new Observation.UnknownCause())
    }

  private def pullChunk: F[Option[Chunk[Delivery[A]]]] =
    pull.flatMap {
      case None        => F.pure(None)
      case Some(first) =>
        F.delay {
          @annotation.tailrec
          def drain(
              acc: scala.collection.mutable.ArrayBuffer[Delivery[A]]
          ): Chunk[Delivery[A]] =
            if (acc.size >= 256) Chunk.from(acc)
            else
              pollOne() match {
                case Some(item) => drain(acc += item)
                case None       => Chunk.from(acc)
              }
          Some(drain(scala.collection.mutable.ArrayBuffer(first)))
        }
    }

  /** Reads on `F`'s own fiber scheduler, batching immediately available
    * deliveries into FS2 chunks before suspending.
    */
  def stream: Stream[F, Delivery[A]] =
    Stream
      .bracket(F.delay {
        if (!reading.compareAndSet(false, true))
          throw new IllegalStateException(
            "an observation already has an active consumer"
          )
      })(_ => F.delay(reading.set(false)))
      .flatMap(_ => Stream.repeatEval(pullChunk).unNoneTerminate.unchunks)

  /** Reads retained events on `F`'s fiber scheduler, dropping any
    * `Delivery.Gap` markers.
    */
  def values: Stream[F, A] = Observation.values(stream)

  /** Reads retained events on `F`'s fiber scheduler, raising
    * [[io.github.libtmux.scaladsl.ObservationGapException ObservationGapException]]
    * in `F` on the first `Delivery.Gap`.
    */
  def failOnGap: Stream[F, A] = Observation.failOnGap(stream)

  /** Reads retained pane output chunks on `F`'s fiber scheduler, decoding UTF-8
    * incrementally per pane across chunk boundaries, calling `reset()` on gaps
    * (and forwarding them), and flushing partial bytes via `finish()` at stream
    * end.
    *
    * @param maxTrackedPanes
    *   maximum number of panes with buffered partial UTF-8 bytes
    * @throws java.lang.IllegalArgumentException
    *   raised when the stream is evaluated, if `maxTrackedPanes <= 0`
    */
  def decodeUtf8(maxTrackedPanes: Int = 64)(using
      ev: A =:= PaneOutput
  ): Stream[F, Delivery[(PaneId, String)]] =
    Observation.decodeUtf8(stream.map(_.map(ev)))(maxTrackedPanes)

  /** The cumulative overflow count. */
  def droppedCount: F[Long] = F.delay(underlying.droppedCount())

  /** The cumulative unescaped payload bytes discarded due to overflow. */
  def droppedBytes: F[Long] = F.delay(underlying.droppedBytes())

  /** The unescaped payload bytes currently retained in the queue. */
  def retainedBytes: F[Long] = F.delay(underlying.retainedBytes())

  /** Reports subscription closure, including after resource finalization. */
  def isClosed: F[Boolean] = F.delay(underlying.isClosed())

  /** The first recorded terminal classification, or `None` while still open. */
  def termination: F[Option[Termination]] =
    F.delay(underlying.termination().toScala.map(Termination.wrap))

  private[catseffect] def close: F[Unit] =
    F.delay(closed.set(true)) *> F.blocking(underlying.close())
}

object Observation {

  /** Strict equality for observations (reference identity). */
  given [F[_], A]: CanEqual[Observation[F, A], Observation[F, A]] =
    CanEqual.derived

  extension [F[_], A](stream: Stream[F, Delivery[A]]) {

    /** Drops gap markers and emits only retained events. */
    def values: Stream[F, A] =
      stream.collect { case Delivery.Event(value) => value }

    /** Emits retained events and raises
      * [[io.github.libtmux.scaladsl.ObservationGapException ObservationGapException]]
      * in `F` on the first gap.
      */
    def failOnGap(using RaiseThrowable[F]): Stream[F, A] = {
      def loop(
          s: Stream[F, Delivery[A]]
      ): Pull[F, A, Unit] =
        s.pull.uncons.flatMap {
          case None             => Pull.done
          case Some((hd, tail)) =>
            hd.iterator.zipWithIndex.collectFirst {
              case (Delivery.Gap(missed), idx) => (idx, missed)
            } match {
              case Some((gapIdx, missed)) =>
                val prefix = hd.take(gapIdx).collect {
                  case Delivery.Event(value) => value
                }
                val emitPrefix =
                  if (prefix.isEmpty) Pull.done else Pull.output(prefix)
                emitPrefix >> Pull.raiseError[F](
                  new ObservationGapException(missed)
                )
              case None =>
                val prefix = hd.collect { case Delivery.Event(value) => value }
                val emitPrefix =
                  if (prefix.isEmpty) Pull.done else Pull.output(prefix)
                emitPrefix >> loop(tail)
            }
        }
      loop(stream).stream
    }
  }

  extension [F[_]](stream: Stream[F, Delivery[PaneOutput]]) {

    /** Incrementally decodes UTF-8 bytes per pane across chunk boundaries using
      * a fresh [[PaneOutputDecoder]] per stream evaluation, emitting
      * `(PaneId, String)` pairs for non-empty decoded chunks, calling `reset()`
      * on each [[Delivery.Gap]] (and forwarding the gap), and flushing any
      * remaining partial bytes via `finish()` when the stream terminates
      * normally.
      *
      * @param maxTrackedPanes
      *   maximum number of panes with buffered partial UTF-8 bytes
      * @throws java.lang.IllegalArgumentException
      *   raised when the stream is evaluated, if `maxTrackedPanes <= 0`
      */
    def decodeUtf8(
        maxTrackedPanes: Int = 64
    ): Stream[F, Delivery[(PaneId, String)]] =
      Stream.suspend {
        require(maxTrackedPanes > 0, "maxTrackedPanes must be positive")
        val decoder = PaneOutputDecoder(maxTrackedPanes)
        def loop(
            s: Stream[F, Delivery[PaneOutput]]
        ): Pull[F, Delivery[(PaneId, String)], Unit] =
          s.pull.uncons.flatMap {
            case None =>
              val remaining = decoder.finish()
              if (remaining.isEmpty) Pull.done
              else
                Pull.output(
                  Chunk.from(
                    remaining.view.map[Delivery[(PaneId, String)]](
                      Delivery.Event(_)
                    )
                  )
                )
            case Some((hd, tail)) =>
              val out = Vector.newBuilder[Delivery[(PaneId, String)]]
              hd.foreach {
                case Delivery.Gap(missed) =>
                  decoder.reset()
                  out += Delivery.Gap(missed)
                case Delivery.Event(chunk) =>
                  val text = decoder.decode(chunk)
                  if (text.nonEmpty)
                    out += Delivery.Event((chunk.pane, text))
              }
              val emitted = out.result()
              val step =
                if (emitted.isEmpty) Pull.done
                else Pull.output(Chunk.from(emitted))
              step >> loop(tail)
          }
        loop(stream).stream
      }
  }

  /** Java ended the subscription without a deliberate Scala close or cause. */
  final class UnknownCause private[catseffect] (
      val reason: EndReason = EndReason.Unknown
  ) extends IllegalStateException(
        "control observation ended without a deliberate Scala close (reason: " +
          reason + ")"
      )

  private[catseffect] def mapped[F[_]: Async, J, A](
      acquire: => EventSubscription[J],
      ownerClosed: AtomicBoolean,
      wrap: J => A
  ): Resource[F, Observation[F, A]] =
    Resource.make(Async[F].delay {
      val sub = acquire
      new Observation[F, A](
        sub,
        ownerClosed,
        () => sub.poll().toScala.map(Delivery.wrapMapped(_, wrap))
      )
    })(_.close)
}

export Observation.{decodeUtf8, failOnGap, values}
