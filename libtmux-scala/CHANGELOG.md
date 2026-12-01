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

### Added

- **`Program.start` scopes a terminal application.** Send input through its
  pane and observe the original process's typed exit. (#172)

- **`Server.start` starts a private tmux server for `Using.resource`.** Closing
  it stops tmux and removes its directory. (#142)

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
