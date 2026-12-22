<!-- libtmux-logo -->
<div align="center">
  <picture>
    <source srcset="assets/logo.svg" type="image/svg+xml">
    <img src="assets/logo.png" width="128" height="128" alt="libtmux for Scala">
  </picture>
</div>
<!-- /libtmux-logo -->

<div align="center">

# libtmux-scala-ox

**An Ox `Flow` over libtmux subscriptions and live views, for structured
concurrency on virtual threads.**

[![libtmux.org](https://img.shields.io/badge/docs-libtmux.org-0b7285)](https://libtmux.org/en/scala/)
[![libtmux-scala-ox_3](https://img.shields.io/maven-central/v/io.github.libtmux/libtmux-scala-ox_3?label=libtmux-scala-ox_3)](https://central.sonatype.com/artifact/io.github.libtmux/libtmux-scala-ox_3)

</div>

[`Flows.liveView`][flows], [`Flows.output`][flows], [`Flows.events`][flows],
[`Flows.observation`][flows], and [`Flows.subscription`][flows] turn pushed
events into a cold `Flow`: a live view of a server, or a control client's
subscription. Acquiring either requires tmux 3.7+ and a carrier-owned pinned
socket; ordinary direct-style operations keep the core 3.3a minimum. Scoped
helpers (`openInScope`, `startInScope`, `adoptInScope`, `liveViewInScope`,
`controlInScope`, `controlUnfencedInScope`, `outputInScope`, `eventsInScope`)
bind resources directly to an Ox `supervised` scope.

`io.github.libtmux:libtmux-scala-ox_3` — on Maven Central, released with the
Java artifacts.
API reference: [`Flows`][flows] on libtmux.org for the current trunk,
[javadoc.io][javadoc] for a released version.

> Releases are numbered `0.1.N`, and each release increments `N`. The API is
> not settled: any release may change or remove exported identifiers, and the
> changelog marks each break. Pin an exact version to avoid one.

**Contents** — [Quick start](#quick-start) · [What it leaves
out](#what-it-leaves-out) · [Support](#support-and-status) ·
[Documentation](#documentation)

## Package layout

This module lives in `io.github.libtmux.scaladsl.oxdirect`, so it does not
shadow root `ox`. Plain `import ox.supervised` works directly even alongside
`import io.github.libtmux.scaladsl.*`.

## Quick start

<!-- snippet: scala-build: ox-readme-install -->
```sbt
libraryDependencies += "io.github.libtmux" %% "libtmux-scala-ox" % "0.1.5"
```

From Gradle or Maven the coordinate is `io.github.libtmux:libtmux-scala-ox_3`.

<a id="flowsliveview-the-current-view-then-every-newer-one"></a>

### [`Flows.liveView`][flows]: the current view, then newer views

It emits the current view when collection starts, then the latest newer view
available at each read. Several publications can coalesce while the consumer
is busy; this is a live state view, not a history of every change. Here
`config` selects an existing tmux server:

<!-- snippet: scala-sync-control: ox-readme-live-view -->
```scala
import ox.supervised
import io.github.libtmux.scaladsl.oxdirect.{Flows, liveViewInScope, openInScope}

supervised {
  val server = openInScope(config)
  val live = liveViewInScope(server.sessions().head)
  val first = Flows.liveView(live).take(1).runToList()
  assert(first.head.snapshot.sessions.size == 1)
}
```

`Flows.output`, `Flows.events`, and `Flows.liveView` are cold: nothing
subscribes or reads until collection starts. `Flows.observation` and
`Flows.subscription` defer reading, over a subscription created ahead of time.
`import io.github.libtmux.scaladsl.oxdirect.*` brings in the scoped helpers,
the direct handle/subsystem/mirror re-exports (including `Server`, `Session`,
`Window`, `Pane`, `ControlClient`, `LiveView`, `Observation`, and value types),
plus `.values` (drops gaps), `.failOnGap` (throws on overflow), and
`.decodeUtf8()` (incremental UTF-8 decoding) on `Flow[Delivery[A]]`.

[`WatchWithOx`][example] is a runnable program: a supervised fork collects a
live view's flow while the main body adds a window.

### [`Flows.observation`][flows] and [`Flows.subscription`][flows]: step by step

`Flows.observation` adapts a Scala `Observation[T]` (such as one acquired via
`outputInScope` or `eventsInScope`); `Flows.subscription` is the low-level
escape hatch over a raw Java [`EventSubscription`][subscription]. Each emits
one element per step: an event it kept, or a gap naming how many were lost.

- Collecting it takes the subscription for good and closes it when the
  collection ends.
- A second collection is refused as it starts. Otherwise two readers would
  split one sequence, gaps included, or the second would close the subscription
  under the first.

## What it leaves out

- **A handle type.** The facade's opaque handles work unchanged here.
- **Hot flows.** Nothing is read until the flow runs.
- **Sharing a subscription.** A second collection of one is refused.

## Support and status

- **Scala 3.9+ LTS (cross-tested on 3.10) on virtual threads**, with the same
  JDK and tmux range as [`libtmux-scala`](../libtmux-scala/README.md).
- **Releases.** Releases are numbered `0.1.N`, and each release increments
  `N`. The API is not settled: any release may change or remove exported
  identifiers, and the changelog marks each break. Pin an exact version to
  avoid one.

## Documentation

- The [Scala guides](../docs/guide/scala/getting-started.md) cover installation
  and the facades' contracts.
- [Streaming](../docs/guide/scala/streaming.md) covers subscriptions, loss and
  cancellation.
- [Ox guide](../docs/guide/scala/ox.md) covers scoped helpers, cold flows, and
  package layout.
- Source: [`Flows`][flows-source] and [`Scoped`][scoped-source].
- [Changelog](CHANGELOG.md) — what each release of this module changed

[example]:
  ../examples/src/main/scala/io/github/libtmux/scaladsl/examples/WatchWithOx.scala
[flows]: https://libtmux.org/en/scala/latest/reference/io-github-libtmux-scaladsl-oxdirect-flows/
[flows-source]:
  src/main/scala/io/github/libtmux/scaladsl/oxdirect/Flows.scala
[scoped-source]:
  src/main/scala/io/github/libtmux/scaladsl/oxdirect/Scoped.scala
[javadoc]: https://javadoc.io/doc/io.github.libtmux/libtmux-scala-ox_3
[subscription]: https://libtmux.org/en/java/latest/reference/io-github-libtmux-control-eventsubscription-eventsubscription/
