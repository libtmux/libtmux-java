# Ox and structured concurrency

The `libtmux-scala-ox` module layers Ox 1.x structured concurrency and cold
`Flow` streams on top of `libtmux-scala` handles (with no separate handle
types). Managed control, live views, and observations require tmux 3.7+ and a
carrier-owned pinned socket; ordinary subprocess operations keep the 3.3a floor.

## Package layout

`libtmux-scala-ox` lives under `io.github.libtmux.scaladsl.oxdirect` (and
`libtmux-scala-cats` under `io.github.libtmux.scaladsl.catseffect`), so neither
package shadows root `ox` or `cats`. Plain `import ox.supervised` and
`import cats.effect.IO` work without `_root_.` even alongside
`import io.github.libtmux.scaladsl.*`.

## Scoped lifecycles

Every helper in `io.github.libtmux.scaladsl.oxdirect` registers its closeable with
`useCloseableInScope`, so leaving the `supervised` block (normally or via
cancellation/error) releases it in LIFO order:

- `openInScope(config)` — owns a client without killing tmux.
- `startInScope(launch = ServerLaunch())` — owns a private tmux server and
  removes its directory on exit.
- `adoptInScope(javaServer)` — takes ownership of an existing Java `Server`.
- `liveViewInScope(session, ...)` — owns a `LiveView`.
- `controlInScope(session, ...)` / `controlInScope(server, session, ...)` —
  owns a fenced `ControlClient`.
- `controlUnfencedInScope(config, sessionId, ...)` — lazy unfenced control
  client (prefer `controlInScope`).
- `outputInScope(control, capacity, ...)` and `eventsInScope(control, capacity)`
  — own a direct-style `Observation`.

<!-- snippet: scala-sync: ox-guide-open-session -->
```scala
import io.github.libtmux.scaladsl.oxdirect.openInScope
import ox.supervised

supervised {
  val server = openInScope(config)
  val sessions = server.sessions()
  assert(sessions.nonEmpty)
}
```

## Cold `Flow` streams

`Flows.output`, `Flows.events`, and `Flows.liveView` defer both subscribing
and reading until collection starts. `Flows.observation` and
`Flows.subscription` defer reading, over a subscription already created eagerly:

- `Flows.liveView(view)` and `Flows.liveViewAfter(view, epoch)` emit the
  current or strictly newer views, coalescing intermediate updates.
- `Flows.output(control, capacity)` (and `maxBytes` overload) and
  `Flows.events(control, capacity)` open a fresh subscription per collection and
  close it when collection ends or the collecting fork is cancelled.
- `Flows.observation(obs)` adapts a Scala `Observation[T]`, draining any
  prefetched delivery first and closing the observation on exit.
- `Flows.subscription(sub)` is the low-level escape hatch over a raw Java
  `EventSubscription[T]`.

Import `io.github.libtmux.scaladsl.oxdirect.{decodeUtf8, failOnGap, values}` (or
`io.github.libtmux.scaladsl.oxdirect.*`) to incrementally decode UTF-8 per pane
with `.decodeUtf8()`, drop gaps with `.values`, or raise
`ObservationGapException` with `.failOnGap`:

<!-- snippet: scala-sync-control: ox-guide-live-view-after -->
```scala
import io.github.libtmux.scaladsl.oxdirect.{
  Flows,
  liveViewInScope,
  openInScope
}
import java.util.concurrent.{CountDownLatch, TimeUnit}
import ox.{fork, supervised}

supervised {
  val server = openInScope(config)
  val session = server.sessions().head
  val live = liveViewInScope(session)
  val initial = live.current
  val listening = new CountDownLatch(1)
  val seen = fork {
    listening.countDown()
    Flows
      .liveViewAfter(live, initial.epoch)
      .filter(_.snapshot.windows.size > initial.snapshot.windows.size)
      .take(1)
      .runToList()
  }
  assert(listening.await(10, TimeUnit.SECONDS))
  session.newWindow("ox-guide")
  assert(seen.join().head.epoch > initial.epoch)
}
```

`Flows.liveView` / `Flows.liveViewAfter` emit lightweight `View` snapshots
(call `live.currentCapture` for authenticated handles), end when the view
closes, and throw `live.cause` if the anchor or server disappears. A second
concurrent collection of the same `Observation` or `EventSubscription` fails
fast with `IllegalStateException`.

## Handling output gaps and unfenced control

Use `controlInScope(session)` with `outputInScope` and
`Flows.observation(obs).failOnGap` when dropped output must fail loudly so you
can re-snapshot the server state instead of continuing with a partial stream:

<!-- snippet: scala-sync-control: ox-guide-output-gap -->
```scala
import io.github.libtmux.scaladsl.oxdirect.{
  Flows,
  ObservationGapException,
  controlInScope,
  failOnGap,
  openInScope,
  outputInScope
}
import ox.supervised

supervised {
  val server = openInScope(config)
  val session = server.sessions().head
  val pane = session.windows.head.panes.head
  val control = controlInScope(session)
  val output = outputInScope(control, 64)
  try {
    pane.sendLine("echo ox-gap-ok")
    val seen = Flows
      .observation(output)
      .failOnGap
      .map(_.data)
      .scan("")(_ + _)
      .filter(_.contains("ox-gap-ok"))
      .take(1)
      .runToList()
    assert(seen.nonEmpty)
  } catch {
    case _: ObservationGapException =>
      val _ = server.snapshot()
  }
}
```

Use `controlUnfencedInScope(config, sessionId)` only when no captured `Session`
handle exists: because it lacks incarnation fencing, it attaches lazily to
whatever tmux daemon currently answers that socket.

`oxdirect` reuses `libtmux-scala` handles directly, so the core programs under
[`examples/api/scala-direct/`](../../../examples/api/scala-direct/) apply as
written. For a complete runnable Ox program, see
[`WatchWithOx.scala`](../../../examples/src/main/scala/io/github/libtmux/scaladsl/examples/WatchWithOx.scala).
