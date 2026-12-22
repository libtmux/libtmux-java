# Changelog

Notable changes to `libtmux-scala-cats`.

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

- **Parity renames, companion extensions, and opaque mirror aliases.** Renames
  `Control` to `ControlClient` (reusing direct `ControlReply`), `LiveServer`
  to `LiveView`, and `catseffect` package away from root `cats`; moves
  re-exports and explicit `type` + singleton `val` opaque mirror aliases into
  `catseffect/Reexports.scala` (preserving cross-module companion extensions);
  drops the conflicting direct `LiveView.Capture` re-export; and drops empty
  `()` from lazy `F[...]` calls.
- **`LiveView[F]` class-level `Async[F]`.** Captures
  `Async[F]` on `LiveView[F]` (matching `ControlClient[F]` and
  `Observation[F, A]`) so `isEnded`, `cause`, and `currentCapture` require no
  extra `Functor`/`Sync` givens.

### Added

- **Streaming UTF-8 decoding and `LiveView` parity.** Adds lazy
  `decodeUtf8(maxTrackedPanes = 64)` uniformly on
  `Stream[F, Delivery[PaneOutput]]` and `Observation[F, PaneOutput]` (via
  `A =:= PaneOutput`), `LiveView[F].updatesAfter(epoch)`,
  `LiveView[F].current`/`cause`, and `LiveView.attach(direct.Session, ...)`
  overloads including `(anchor, refreshEvery, maxConcurrentCalls)`.
- **Generated varargs convenience overloads.** Emits co-located varargs
  overloads for trailing `List<String>` operations (`Server[F].variables`,
  `Server[F].paneFields`, `Pane[F].variables`, `Keys[F].bind`, and 2+-word
  `Hooks[F].set`/`append`) delegating to `Seq[String]` without changing JVM
  signatures.
- **`Server[F].cmd`, `Delivery` `Monad & Traverse`, and typed IDs.**
  Handwrites all four `Server[F].cmd` overloads matching `Server[F].run`, adds
  `Window[F].moveTo(session, WindowIndex | Int)` and
  `ControlClient[F].watch(name, PaneId | WindowId | SessionId, format)`, adds
  `Monad[Delivery] & Traverse[Delivery]` (with `@tailrec` `tailRecM`), splits
  `Delivery[A]` `Eq`/`Hash`/`Show` into independent givens, and provides
  `Hash`/`Show` for `ExitBehavior`, `PaneOutputDecoder`, and
  `direct.live.LiveView.Capture` in `Instances`.

### Changed

- **Scala 3.9.0 LTS baseline and strict compiler checks.** Targets Scala 3.9.0
  LTS (cross-tested on 3.10.1) with `-Yexplicit-nulls`, `-Wnonunit-statement`,
  `-Wvalue-discard`, `-Wsafe-init`, `-Wunused:all`, and `-Werror`; suspends
  throwing `CAPTURED` operations (`Pane[F].currentPath`) in `Execution.delay`.
- **Effectful docs and `@throws` coverage.** Documents
  `@throws io.github.libtmux.exception.ServerClosedException` (`raised in F`)
  on generated Cats `READ`/`MUTATION` operations matching handwritten ops, and
  notes direct `QueryTarget` parameterization on `catseffect/Reexports.scala`.

### Fixed

- **Post-close `ControlClient[F]` diagnostics and lazy FS2 `decodeUtf8`.**
  Keeps `ControlClient[F].isAlive`, `standardError`, and
  `standardErrorTruncated` readable after resource finalization (matching Java
  and direct `ControlClient`), validates `require(maxTrackedPanes > 0)` inside
  `Stream.suspend` without an intermediate `Vector` on EOF flush, and fixes
  `catsForwards` to pass `generated` to `varargsConvenienceOverload`.
- **Closed-scope fast-fail and permit safety.** Checks scope closure before
  capacity in `Execution.waiting` and before empty-`argv` checks in
  `Server[F].cmd`/`run` (via `Execution.delayIfOpen`) so closed servers raise
  `ServerClosedException` (`NOT_DISPATCHED`), snapshots `argv` eagerly via
  `toVector` in `Server[F].cmd`/`run` and `ControlClient[F].send`, validates
  non-empty `argv` before acquiring permits,
  checks `requireOpen()` before acquiring permits on `send`/`watch`/`unwatch`,
  and reuses `Execution`'s `Async[F]` in `Server[F].control` and
  `ControlClient.attach(Session[F], ...)`.
- **Pure `Batch[F].length`, `IterableOnce` matching, and cleanup.** Computes
  `Batch[F].length` purely without invoking `create()`, validates non-empty
  `argv` in `Batch[F].add` and `CommandChain[F].step`, widens `matching` to
  `IterableOnce`, shares `Execution.validateCapacity`, and documents
  `@throws IllegalArgumentException` on `Server.{resource,start,borrow,adopt}`,
  `ControlClient.send`, and all `LiveView.attach` overloads.

## 0.1.4 — 2026-12-20

No entries for `libtmux-scala-cats`.

## 0.1.3 — 2026-12-19

### Added

- **`Server.start[F]` is a `Resource` over a private tmux server.** Releasing it
  stops tmux and removes its directory. (#142)

- **`CommandChain.arrange` accepts `Layout` and `WindowLayout` values.** Matches
  the typed Java overloads alongside `arrange(String)`. (#304)

- **`Control.output(capacity, maxBytes)` adds the byte limit overload.**
  Forwards to Java `ControlClient.subscribeOutput(int, long)`. (#323)

- **`Observation.termination` exposes `EventSubscription.Termination`.**
  Reports the first end classification recorded by Java.

### Changed

- **`Observation.UnknownCause` carries `EventSubscription.EndReason`.** Reads
  `underlying.termination()` instead of claiming Java exposes no cause.

### Fixed

- **`Control.output` Scaladoc describes `PaneOutput.bytes()` and
  `PaneOutputDecoder`.** Replaces the stale note claiming Java does not
  preserve terminal bytes or character boundaries. (#323)

## 0.1.2 — 2026-11-01

No entries for `libtmux-scala-cats`.

## 0.1.1 — 2026-11-01

No entries for `libtmux-scala-cats`.

## 0.1.0 — 2026-10-25

No entries for `libtmux-scala-cats`.

## 0.0.1-alpha.19 — 2026-10-24

No entries for `libtmux-scala-cats`.

## 0.0.1-alpha.18 — 2026-10-19

No entries for `libtmux-scala-cats`.

## 0.0.1-alpha.17 — 2026-09-26

No entries for `libtmux-scala-cats`.

## 0.0.1-alpha.16 — 2026-09-26

### Changed

- **`libtmux-scala-cats`'s subsystem accessors answer `F[_]` wrapper classes,
  not the raw Java handle.** `Server.hooks`, `Pane.options`, `Server.shell`,
  `Server.commands`, `Server.buffers`, `Session.environment`,
  `Server.messageLog`, `Server.prompt`, and `Server.keys` used to answer the
  raw Java type, so their operations ran outside `Execution`'s admission bound
  and cancellation. Their reads and mutations now run through `F`, the same as
  every other Cats operation. The direct-style `libtmux-scala` facade is
  unchanged: these accessors still answer the raw Java handle there, since
  direct style is blocking by design. (#23)

## 0.0.1-alpha.15 — 2026-09-26

### Added

- **Scala Cats calls cancel.** Every Cats call, `Batch`, `CommandChain` and
  `Channel` included, can be interrupted; a canceled call ends in
  `Outcome.Canceled`, and fs2 streams wait without a blocking pool. Handles
  have `Eq`, `Hash` and `Show` instances, and `TmuxVersion` an `Order`.
  (#23)

## 0.0.1-alpha.14 — 2026-09-20

No entries for `libtmux-scala-cats`.

## 0.0.1-alpha.13 — 2026-09-20

No entries for `libtmux-scala-cats`.
