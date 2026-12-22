# Changelog

Notable changes to `libtmux-scala-ox`.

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

### Added

- **Structured-concurrency scope helpers and re-exports.** Adds `openInScope`,
  `startInScope`, `adoptInScope`, `liveViewInScope`, `controlInScope`,
  `controlUnfencedInScope`, `outputInScope`, and `eventsInScope`, and
  re-exports all direct handles, subsystems, `LiveView`, `Observation`,
  `Delivery`, `ExitBehavior`, `QueryTarget`, and opaque mirrors via explicit
  `type` + singleton `val` aliases in `oxdirect/Reexports.scala`.
- **Cold `Flows` and UTF-8 decoding.** Adds `Flows.output`, `Flows.events`,
  `Flows.observation`, `Flows.liveViewAfter`, `.values`, `.failOnGap`, and
  lazy `.decodeUtf8(maxTrackedPanes = 64)` on `Flow[Delivery[PaneOutput]]`
  (validating `maxTrackedPanes > 0` on collection).
- **Dedicated Ox guide and `@throws` coverage.** Adds `docs/guide/scala/ox.md`
  with executable doc snippets and documents `@throws` contracts across all
  `Scoped.scala` helpers.

### Changed

- **Shadow-free `oxdirect` package and facade return types.** Moves the module
  to `io.github.libtmux.scaladsl.oxdirect` so root `ox` is never shadowed;
  emits `Delivery` and `LiveView.View` from `Flows.subscription` and
  `Flows.liveView`; and documents that ending `Flows.liveView`/`liveViewAfter`
  collection does not close the shared `LiveView` and that cold
  `Flows.output`/`events` do not expose drop counters.

### Fixed

- **Suppress secondary close errors and document concurrency.** Attaches
  secondary `sub.close()` / `steps.close()` failures as suppressed exceptions
  when stream emission fails in `Flows.acquireStream`, `Flows.subscription`,
  and `Flows.mappedSubscription` (via `Flows.runWithClose`), keeping primary
  errors intact, and documents that concurrent collection of
  `Flows.observation`/`Flows.subscription` throws `IllegalStateException` and
  that fork cancellation closes the underlying subscription.
- **Deterministic tests and `Scoped` surface scan.** Replaces fixed sleeps in
  `FlowsSuite` and `OxFlowsSuite` with deterministic latches and includes
  `Scoped.scala` top-level helpers in `FacadeSurfaceScan`.

## 0.1.4 — 2026-12-20

No entries for `libtmux-scala-ox`.

## 0.1.3 — 2026-12-19

No entries for `libtmux-scala-ox`.

## 0.1.2 — 2026-11-01

No entries for `libtmux-scala-ox`.

## 0.1.1 — 2026-11-01

No entries for `libtmux-scala-ox`.

## 0.1.0 — 2026-10-25

No entries for `libtmux-scala-ox`.

## 0.0.1-alpha.19 — 2026-10-24

No entries for `libtmux-scala-ox`.

## 0.0.1-alpha.18 — 2026-10-19

No entries for `libtmux-scala-ox`.

## 0.0.1-alpha.17 — 2026-09-26

No entries for `libtmux-scala-ox`.

## 0.0.1-alpha.16 — 2026-09-26

No entries for `libtmux-scala-ox`.

## 0.0.1-alpha.15 — 2026-09-26

No entries for `libtmux-scala-ox`.

## 0.0.1-alpha.14 — 2026-09-20

No entries for `libtmux-scala-ox`.

## 0.0.1-alpha.13 — 2026-09-20

No entries for `libtmux-scala-ox`.
