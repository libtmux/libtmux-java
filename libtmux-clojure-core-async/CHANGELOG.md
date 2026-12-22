# Changelog

Notable changes to `libtmux-clojure-core-async`.

Releases are numbered `0.1.N`, and each release increments `N`. The API is not
settled: any release may change or remove exported identifiers, and the
changelog marks each break. Pin an exact version to avoid one. Only the newest
release is supported, and there are no backports.

Changes that span modules, such as documentation, CI, and release tooling, are
in the [main changelog](../CHANGELOG.md).

## Unreleased

## 0.1.5 — 2026-12-22

No entries for `libtmux-clojure-core-async`.

## 0.1.4 — 2026-12-20

### Changed

- **`libtmux.core-async/observe!` compiles reflection-free inside
  `with-open`.** Callers no longer need an explicit type hint when closing an
  observation resource. (#339)

### Fixed

- **`:adapter/events` accurately counts events discarded when `stop!` or
  `close!` interrupts delivery.** (#339)

## 0.1.3 — 2026-12-19

First release.

### Added

- **`libtmux-clojure-core-async` adapts control output to core.async.**
  `libtmux.core-async/observe!` starts a closeable virtual worker over a
  borrowed connection, validates `:encoding`, `:max-bytes`, and
  `:decoder-capacity` before subscribing, publishes output and terminal outcomes
  through channels with separate `:adapter/events` loss, preserves a recorded
  clean outcome with `:cleanup/cause` if closing fails, and leaves the
  borrowed connection usable. The core package does not require core.async.
  (#20)
