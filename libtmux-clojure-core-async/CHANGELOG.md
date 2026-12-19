# Changelog

Notable changes to `libtmux-clojure-core-async`.

Releases are numbered `0.1.N`, and each release increments `N`. The API is not
settled: any release may change or remove exported identifiers, and the
changelog marks each break. Pin an exact version to avoid one. Only the newest
release is supported, and there are no backports.

Changes that span modules, such as documentation, CI, and release tooling, are
in the [main changelog](../CHANGELOG.md).

## Unreleased

## 0.1.3 — 2026-12-19

### Added

- **`observe!` forwards `:max-bytes` and `:decoder-capacity`.** Validates both
  bounds and `:encoding` before subscribing, then passes `:max-bytes` and
  `:decoder-capacity` to `libtmux.control/subscribe!` when supplied.

### Fixed

- **`:cleanup-failure` terminal outcomes include `:loss`.** Matches the
  `:adapter-failure` outcome map shape by setting `:loss {:adapter/events 0}`.
  When close fails after a clean terminal outcome is already recorded, keeps
  that outcome and attaches `:cleanup/cause`.

## 0.1.3-alpha.4 — 2026-12-19

No entries for `libtmux-clojure-core-async`.

## 0.1.3-alpha.3 — 2026-12-19

No entries for `libtmux-clojure-core-async`.

## 0.1.3-alpha.2 — 2026-12-19

### Added

- **`libtmux-clojure-core-async` adapts control output to core.async.**
  Closeable owners publish output and terminal outcomes through channels,
  stop stalled subscriptions, and leave borrowed connections usable. The core
  package does not require core.async. (#20)
