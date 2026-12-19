# Changelog

Notable changes to `libtmux-clojure`.

Releases are numbered `0.1.N`, and each release increments `N`. The API is not
settled: any release may change or remove exported identifiers, and the
changelog marks each break. Pin an exact version to avoid one. Only the newest
release is supported, and there are no backports.

Changes that span modules, such as documentation, CI, and release tooling, are
in the [main changelog](../CHANGELOG.md).

## Unreleased

## 0.1.3 — 2026-12-19

Promotes 0.1.3-alpha.1 through 0.1.3-alpha.4 with no additional changes.

## 0.1.3-alpha.4 — 2026-12-19

No entries for `libtmux-clojure`.

## 0.1.3-alpha.3 — 2026-12-19

### Fixed

- **`await-text!` maps `PANE_GONE` to `:pane-gone`.** Prevents an
  unmatched-clause exception when the target pane disappears during a wait.
  (#225)
- **`new-session!`, `new-window!`, `split-pane!`, and `rename!` project
  handles directly using `serverIdentity()`.** Avoids a redundant
  `captureServer()` while preserving `:tmux/pid`, `:session/windows`, and
  `:window/panes`. (#306)

## 0.1.3-alpha.2 — 2026-12-19

### Changed

- **The facade uses Clojure 1.12.7.** The runtime rejects Java serialization
  and deserialization of Clojure functions by default.

### Added

- **`libtmux-clojure` adds Clojure APIs over the Java engine.** Use captured
  maps and vectors, native collection queries, explicit tmux operations, and
  owned tasks and streams. Error data preserves dispatch certainty and
  possible partial effects. (#20)
- **`libtmux.core/start!` starts a private tmux server for `with-open`.** Closing
  it stops tmux and removes its directory. (#142)
