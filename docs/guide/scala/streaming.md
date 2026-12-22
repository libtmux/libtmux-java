# Streaming

The Cats module adapts Java control subscriptions to FS2. Managed control
requires tmux 3.7+ and a carrier-owned pinned socket. Acquire an attachment,
then an observation, then start the producer. An observation has one active
stream consumer; use FS2's explicit broadcast operations if several consumers
need the same values. Starting another reader on the same observation fails.

## Observe a state change

Here `config` selects an existing server with a session. The subscription is
registered before the rename. Evaluating the returned `IO` performs the work;
constructing it alone does not.

<!-- snippet: scala-io-control: streaming-session-rename -->
```scala
import cats.effect.IO
import io.github.libtmux.scaladsl.catseffect.{ControlClient, Notification, Server}
import scala.concurrent.duration.*

Server.resource[IO](config).use { server =>
  server.sessions.flatMap { sessions =>
    val session = sessions.head
    ControlClient.attach[IO](session).use { control =>
      control.subscribeEvents(8).use { observation =>
        for {
          received <- observation.values
            .map(_.notification)
            .collect { case value: Notification.SessionRenamed => value }
            .filter(_.name == "scala-streamed")
            .take(1)
            .compile.lastOrError
            .start
          renamed <- session.rename("scala-streamed")
          event <- received.joinWithNever.timeout(5.seconds)
          drops <- observation.droppedCount
          _ <- IO {
            assert(event.session == renamed.id)
            assert(drops == 0L)
          }
        } yield ()
      }
    }
  }
}
```

`subscribeEvents` yields `ControlEvent` values carrying Scala's typed
`Notification` enum (including its `Unknown` variant). `subscribeOutput` yields
pane-attributed `PaneOutput` values; `subscribeOutput(capacity, maxBytes)` adds
a byte limit alongside the event capacity (default 16 MiB). `PaneOutput.data` is
decoded per pane, while `PaneOutput.bytes` preserves the raw wire bytes (and
`PaneOutputDecoder` decodes `PaneOutput` values incrementally across chunks).
On direct `Iterator[Delivery[PaneOutput]]` (from
`io.github.libtmux.scaladsl.streaming.*`), FS2 `Stream` / `Observation[F,
PaneOutput]`, and Ox `Flow`, `.decodeUtf8()` (or `.decodeUtf8(maxTrackedPanes)`)
wires `decode`, `reset()` on gaps, and `finish()` at end. A marker may span
several values; retain the necessary suffix while matching it.

## Loss and state reconciliation

Each subscription has a bounded queue. Overflow drops the oldest buffered
value. The stream then emits a `Delivery.Gap` ahead of what survived.
`observation.values` (or `.values` on any `Stream[F, Delivery[A]]`) drops
that gap, so a pipeline that keeps only values cannot see where the loss sat.
`observation.failOnGap` (or `.failOnGap` on any `Stream[F, Delivery[A]]`)
raises `ObservationGapException` in `F` on the first gap instead. For individual
steps, `delivery.toOption` and `delivery.kept` remain available.
`droppedCount` is the cumulative total.
Closing a subscription discards queued values without counting them as
overflow.

FS2 demand does not make tmux obey backpressure, and the facade never mutes
pane output to imitate it. Read the counter when completeness matters. If it
increases, reacquire a snapshot before making decisions about current object
state. A snapshot cannot reconstruct the dropped terminal output. The
[ObserveChanges example](../../../examples/src/main/scala/io/github/libtmux/scaladsl/examples/ObserveChanges.scala)
demonstrates `LiveView.updatesAfter` observing a real rename.

## Cancellation and closure

The Cats stream suspends the *fiber*, not a platform thread, while idle: it
polls first — nothing suspends when a step is already buffered — and only
arms the subscription's one-shot readiness callback (`onReady`) when nothing
is, disarming it (`clearReady`) if the fiber is cancelled first. No
`ExecutionContext` sized for blocking stream reads is needed, and no thread is
parked per subscription. Canceling a reader releases its consumer slot.
Releasing the observation closes its subscription and disarms any pending
wakeup.

Deliberate Scala observation or attachment closure ends the stream. If the
control client ends the subscription, the stream fails with that cause.
`Observation.UnknownCause` is only the remaining case: the subscription
ended without a deliberate Scala close or recorded cause; its `reason` carries
Scala's `EndReason` enum (for example `EndReason.Unknown` on bare EOF). Do not
label every unexpected end as a timeout or a server crash.

The direct-style module reads the same subscription through its own
`Observation`, blocking in Java's `sub.next(pollTimeout)` per read and guarding
against a second, overlapping `read` on the same instance with a scoped CAS —
the direct-style analogue of the Cats module's stream ownership.

Raw `ControlClient.send` calls use bounded, supervised admission. Their timeout
begins after Scala admission. Canceling one call interrupts only that caller; a
dispatched request stays with the writer until its reply or deadline. A deadline
after dispatch, or releasing the control resource, can end the attachment and
affect queued requests and observations. Use a separate attachment when those
lifetimes must be independent. An accepted reply is an acknowledgement, not
proof that deferred tmux work finished. See [execution](execution.md) for
completion signals and uncertainty.

## Ox flows and structured concurrency

In `libtmux-scala-ox`, `Flows.output`, `Flows.events`, `Flows.observation`, and
`Flows.subscription` are cold `Flow`s that subscribe or read lazily when
collection starts and close the underlying subscription when collection ends or
the collecting fork is cancelled. `Flows.liveView` is also cold — it starts
reading snapshots only when collected — but stopping or cancelling collection
does **not** close the shared `LiveView`; own it with `liveViewInScope` or
`Using.resource`. Use `outputInScope` and `eventsInScope` with
`Flows.observation` when you must guarantee the subscription exists before
triggering a mutation on the calling thread; `Flows.subscription` is the
low-level escape hatch over a raw Java `EventSubscription`.
`import io.github.libtmux.scaladsl.oxdirect.*` brings in `openInScope`,
`startInScope`, `liveViewInScope`, `controlInScope`, `outputInScope`,
`eventsInScope`, `ObservationGapException`, and the `.decodeUtf8()` /
`.values` / `.failOnGap` extensions on `Flow[Delivery[...]]`.

On Cats Effect, prefer `live.updates` over `live.signal.discrete` when you want
the stream to terminate or fail promptly if the background mirror dies.

The [ControlClient source][control] and [Observation source][observation]
specify the resource and stream boundaries.

[control]: ../../../libtmux-scala-cats/src/main/scala/io/github/libtmux/scaladsl/catseffect/ControlClient.scala
[observation]:
  ../../../libtmux-scala-cats/src/main/scala/io/github/libtmux/scaladsl/catseffect/Observation.scala
