# Changelog

Notable changes to `libtmux-clojure`.

Releases are numbered `0.1.N`, and each release increments `N`. The API is not
settled: any release may change or remove exported identifiers, and the
changelog marks each break. Pin an exact version to avoid one. Only the newest
release is supported, and there are no backports.

Changes that span modules, such as documentation, CI, and release tooling, are
in the [main changelog](../CHANGELOG.md).

## Unreleased

## 0.1.5 — 2026-12-22

No entries for `libtmux-clojure`.

## 0.1.4 — 2026-12-20

### Added

- **`libtmux.core` adds everyday tmux operations for commands, panes, windows,
  and layouts.** Run commands with exit status via `run-in-pane!`, and manage
  layouts, piping, history, copy mode, titles, swapping, respawning, window
  navigation, and global options without dropping to Java interop. (#339)

- **`libtmux.control/watch!` observes a live tmux server with automatic
  snapshot updates.** Pair it with pure `libtmux.data/diff` to detect session,
  window, pane, and server-replacement changes. (#339)

- **`libtmux.data` supports `Datafiable` handles, and `libtmux.spec` adds
  optional validation.** Inspect Java handles in data-oriented tooling and opt
  into zero-dependency `clojure.spec.alpha` option and function checks with
  `instrument` and `unstrument`. (#339)

### Changed

- **`libtmux.control/subscribe-events!` returns Clojure event maps via
  `next!`, `terminal`, and `close!`.** Backed by
  `libtmux.data/from-control-event` (covering all sealed `Notification`
  subtypes) and `Datafiable` on `ControlEvent`. (#344)

- **Effect functions accept captured snapshot maps alongside Java handles.**
  Passing an unedited map validates its carried identity before running and
  rejects edited or detached maps with structured, secret-safe error data;
  vanished targets on a live server now report `:tmux/not-found`. (#339)

- **`libtmux.async` and `libtmux.core` standardize timeouts, overload errors,
  and namespaced keys.** `libtmux.async` now requires positive `Duration`
  values (`:timeout`, `:close-timeout`), throws `:tmux/busy` on overload, and
  uses `:tmux/*` error keys; `raw!` and `environment!` return `:command/*` and
  `:environment/*` keys. See [MIGRATION.md](../MIGRATION.md) for upgrade
  steps. (#339)

### Fixed

- **`:source-file` and `:run-shell` report `:tmux/dispatch :unknown` and
  `:tmux/effects :possible` on rejection or `NOT_DISPATCHED` closes, and
  `rename!` / `send-literal!` reject NUL bytes before dispatch.**
  Extracts `end-reason-keyword` so `control_test.clj` tests production code
  directly, tightens `:event/value` to `(s/nilable string?)`, notes
  `libtmux.control`'s `:tmux/transport` fallback in `docs/guide/clojure.md`,
  and links `clojure-core-async-api.md` in `llms.txt`. (#354)

- **Multi-step verbs `:break-pane`, `:retitle`, and `:paste` report
  `:tmux/dispatch :unknown` and `:tmux/effects :possible` on rejection or
  `NOT_DISPATCHED` closes.** Tightens `:tmux/window`,
  `:tmux/session`, and `:tmux/client` in `libtmux.spec`, aligns
  `tm/error-summary` in `docs/guide/clojure.md`, and links
  `clojure-reference.md` and `clojure-api.md` in `llms.txt`. (#352)

- **`libtmux.spec` matches real `ControlEvent` `:event/fields` vectors and
  `:event/value`, validates `:window/linked?` and `:client/*` fields, and
  `:run-in-pane` keeps conservative rejection outcomes.** The Clojure guides
  also document `:tmux/invalid-task-kind`, `:tmux/failure`, and
  `:event/fields` accurately. (#350)

- **`libtmux.core/run-in-pane!` preserves `ServerClosedException` and its
  dispatch outcome instead of misreporting it as `:tmux/validation`.**
  Tightens `:decoder/reset` and `:stream/event` in `libtmux.spec`, fixes
  `:window-added` / `:layout-changed` and the Failure reference in
  `docs/guide/clojure.md`, and adds an executable `subscribe-events!`
  snippet. (#348)

- **`Client` maps now validate `:tmux/identity`, `run-in-pane!` translates
  pre-dispatch `IllegalStateException` to `:tmux/validation`, and
  `async/runtime!` rejects overflowing capacities.** Aligns `libtmux.spec`,
  `libtmux-clojure/README.md`, and the Clojure guides with the current
  contracts. (#346)

- **`libtmux.async/submit!` no longer strands timed-out tasks or leaks
  admission permits under concurrent deadlines.** (#339)

## 0.1.3 — 2026-12-19

First release.

### Added

- **`libtmux-clojure` adds Clojure APIs over the Java engine.** Use captured
  maps and vectors, native collection queries, explicit tmux operations, and
  owned tasks and streams. Runs on Clojure 1.12.7 with reflection warnings
  enabled and Java function serialization rejected by default. Error data
  preserves dispatch certainty and possible partial effects. (#20)

- **`libtmux.core/start!` starts a private tmux server for `with-open`.**
  Closing it stops tmux and removes its directory. (#142)
