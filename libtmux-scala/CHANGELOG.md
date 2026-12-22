# Changelog

Notable changes to `libtmux-scala`.

Releases are numbered `0.1.N`, and each release increments `N`. The API is not
settled: any release may change or remove exported identifiers, and the
changelog marks each break. Pin an exact version to avoid one. Only the newest
release is supported, and there are no backports.

The modules are released together at one version, so every release since this
module first shipped has a section here. Changes that span modules, such as
documentation, CI and release tooling, are in the [main
changelog](../CHANGELOG.md).

## Unreleased

## 0.1.5 — 2026-12-22

### Breaking

- **Companion-scoped extensions and zero-cost opaque value mirrors.** Moves
  generated operations and `*Fields` exports into handle companion objects so
  named imports work without wildcards, replaces raw Java value/spec/enum types
  in public signatures with opaque mirrors and Scala 3 `enum`s/`sealed trait`s
  (with `CanEqual` and `fromJava`/`asJava`), and drops `Delivery.valueOption`
  in favor of `Delivery.toOption`.
- **ADT and spec factory refinements.** Replaces `SplitSpec`'s coupled
  `(keepOnExit, exitMessage)` pair and flat `withKeepOnExit`/`withExitMessage`/
  `withoutExitMessage` helpers with `enum ExitBehavior { case Close,
  Keep(message: Option[String]) }` (`exitBehavior`/`withExitBehavior`), converts `PaneStart` to a `sealed trait`
  that rejects empty `argv` eagerly, renames `SessionSpec.withoutSize` to
  `isWithoutSize`, aligns `ServerConfig`/`ServerLaunch` `apply`/`copy` to
  unwrapped types, and types `WindowSpec.index`/`withIndex` and `Window.moveTo`
  with `WindowIndex`.
- **Immutable plans, `IterableOnce` matching, and strict parameter types.**
  Makes `Batch` and `CommandChain` immutable plans with pure `length` and eager
  non-empty `argv` validation, widens `matching` to `IterableOnce`, maps
  `java.util.List` parameters to `Seq` and `java.util.Map` parameters to
  immutable `Map` (returning insertion-order `VectorMap`), and requires at
  least one argument on `TextField.in` varargs.

### Added

- **Streaming helpers and `Observation.asJava`.** Adds `.values`, `.failOnGap`,
  and `.decodeUtf8(maxTrackedPanes = 64)` on direct
  `Iterator[Delivery[PaneOutput]]` (exported from `scaladsl.streaming`),
  `Observation.asJava`, `Observation.RawStream`, and
  `PaneOutputDecoder.finish()` returning `VectorMap[PaneId, String]`.
- **Generated varargs convenience overloads.** Emits co-located varargs
  overloads for trailing `List<String>` operations (`Server.variables`,
  `Server.paneFields`, `Pane.variables`, `Keys.bind`, and 2+-word
  `Hooks.set`/`append`) delegating to `Seq[String]` without changing JVM
  signatures.
- **`Server.cmd`, typed watch/query ops, and `Delivery` helpers.** Handwrites
  all four `Server.cmd` overloads matching `Server.run`, adds typed
  `PaneId | WindowId | SessionId` overloads on `ControlClient.watch`, widens
  `Fields.IdField.is`/`isNot` to `ID | String` and `IndexField` operators to
  `IDX | Int` (matching `in` and `Window.moveTo`), adds
  `Delivery.{isEvent, isGap, toEither, flatMap}`, and re-exports `QueryTarget`.
- **Spec `copy`, `with*`, and `without*` helpers.** Exposes public `copy` on
  `SessionSpec`, `WindowSpec`, `SplitSpec`, `ServerConfig`, and `ServerLaunch`;
  varargs `withCommand(first, rest*)` on `SessionSpec` and `WindowSpec`; and
  `without*` clearers across optional spec fields.

### Changed

- **Scala 3.9.0 LTS baseline and named-tuple extractors.** Targets Scala 3.9.0
  LTS (cross-tested on 3.10.1) with `-Yexplicit-nulls`, `-Wnonunit-statement`,
  `-Wvalue-discard`, `-Wsafe-init`, `-Wunused:all`, and `-Werror`; upgrades 28
  multi-field `unapply` extractors (22 across `Values.scala`, `Snapshots.scala`,
  and `ControlValues.scala`, plus all 6 spec/config/report extractors across
  `Specs.scala` and `ServerConfig.scala`) to named tuples (keeping
  `PaneOutput.unapply` as a zero-copy positional `AnyVal` extractor); and splits
  `Values.scala` into `Values.scala`, `Enums.scala`, `Snapshots.scala`, and
  `ControlValues.scala`, and `Specs.scala` into `Specs.scala` and
  `ServerConfig.scala`.
- **Streamlined docs and Scaladoc.** Simplifies `Server` and `CardinalityError`
  Scaladoc, documents `@throws IllegalArgumentException` on
  `Options.setIfAbsent(JavaOptionKey)`, and keeps `Subsystems` `asJava`
  contracts documented.

### Fixed

- **Per-call `ServerConfig` env defaults and observer equality.** Evaluates
  `ServerEndpoint.fromEnvironment()` per `ServerConfig()` call so explicit
  endpoints ignore malformed `LIBTMUX_SOCKET`/`LIBTMUX_SOCKET_PATH`, wraps
  observers in equality-preserving `JavaObserverAdapter` (preserving identity
  on `copy` and unwrapping back to the original Scala function), and routes
  `with*`/`without*` through `copy`.
- **Safe close/emission error handling in `Observation.forEachStep`.** Clears
  `reading` in an outermost `finally`, preserves primary emission and
  `closeRaw()` failures while attaching secondary `closeRaw()`/`close()` errors
  via `addSuppressed`, and throws `NoSuchElementException` explicitly in
  `Iterator.decodeUtf8` when exhausted.
- **Exhaustive `PaneId.formatWatchTarget` and codegen typing.** Drops the
  unused `String` branch from `PaneId.formatWatchTarget`, unboxes Java wrapper
  lists (`Integer`..`Double`) explicitly in codegen, and removes the
  `asInstanceOf` cast from `Fields.IdField.in`.

## 0.1.4 — 2026-12-20

No entries for `libtmux-scala`.

## 0.1.3 — 2026-12-19

### Added

- **`Server.start` starts a private tmux server for `Using.resource`.** Closing
  it stops tmux and removes its directory. (#142)

- **`Observation.isClosed` and `Observation.termination` expose subscription
  closure state.** Reports `EventSubscription.Termination` without re-polling.

### Fixed

- **`Observation.read` scopes iterators to the call and preserves prefetched
  deliveries.** An iterator used after `read` returns throws
  `IllegalStateException`, and calling `hasNext` without `next` no longer drops
  the next delivery. Also clarifies that a `pollTimeout` expiry ends `read`
  without closing the subscription, and fixes the `Delivery.Gap` Scaladoc
  reference. (#304)

## 0.1.2 — 2026-11-01

No entries for `libtmux-scala`.

## 0.1.1 — 2026-11-01

No entries for `libtmux-scala`.

## 0.1.0 — 2026-10-25

No entries for `libtmux-scala`.

## 0.0.1-alpha.19 — 2026-10-24

No entries for `libtmux-scala`.

## 0.0.1-alpha.18 — 2026-10-19

No entries for `libtmux-scala`.

## 0.0.1-alpha.17 — 2026-09-26

No entries for `libtmux-scala`.

## 0.0.1-alpha.16 — 2026-09-26

No entries for `libtmux-scala`.

## 0.0.1-alpha.15 — 2026-09-26

No entries for `libtmux-scala`.

## 0.0.1-alpha.14 — 2026-09-20

### Fixed

- **`ObserveChanges` counts loss across every notification.** The runnable
  Scala example verifies deliberate overflow and reconciles current state
  without assuming every notification is a window rename. (#21)

## 0.0.1-alpha.13 — 2026-09-20

No entries for `libtmux-scala`.
