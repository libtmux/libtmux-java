---
title: "Java workspace builder behavior"
description: "Internal configuration, application, and failure contracts of the Java workspace builder."
port: java
product: workspace
sidebar:
  group: Internals
  label: Topics
  order: 1
tableOfContents: true
---

A `Workspace` is an immutable description of a session. `read` and `parse`
create that description. `build` is the operation that changes tmux.

## Supported configuration

The root accepts `session_name` and `windows`. Windows carry names, layouts,
and panes. A pane can be a command string, a list of commands, or a mapping
with `shell_command`. An omitted pane list still produces tmux's initial pane.

Unknown keys and unsupported value shapes are rejected. Layout names and
layout descriptions are checked before construction. Support for a named or
JSON layout is checked against the target tmux version before creating
objects, and JSON layouts need tmux 3.8. A layout description must have a cell
for each of the window's panes.
Session names containing `.` or `:` are rejected because those characters
conflict with tmux target syntax. A window name with either character is
rejected before construction only on tmux 3.7 itself, which refuses such
names; earlier releases, and 3.7a and later, keep window names as given.

## Construction and commands

The builder creates a uniquely named staging session and renames that exact
session to the requested name. It does not take over an existing session with
the same name. All windows and panes are created before pane commands are
sent, and layouts are applied before those commands run. The builder applies
the tiled layout after each split, then the window's own `layout` when it has
one, so a window of several panes without a `layout` ends tiled. A window that
ends up with a different number of panes than its configuration lists fails
the build before any pane command is sent.

Completion returns a refreshed `Session`. It establishes that the builder's
tmux operations completed; it does not establish that a server launched by a
pane command is ready to serve requests.

## Failure cleanup

When construction fails, the builder attempts to kill the exact session it
created. If the initial creation did not produce a usable handle, it targets
the unique staging name. This keeps cleanup scoped to the new workspace.

Cleanup can also fail. The builder preserves that failure as a suppressed
exception on the original exception. Inspect suppressed exceptions before
assuming the partial session was removed. Removing tmux objects cannot undo
external effects already produced by shell commands.

[Construction and cleanup](https://github.com/libtmux/libtmux-java/blob/4ad7f36f896f7af0b1c262bde64ab4f0af181fd3/libtmux-workspace/src/main/java/io/github/libtmux/workspace/WorkspaceApplier.java); [YAML validation](https://github.com/libtmux/libtmux-java/blob/4ad7f36f896f7af0b1c262bde64ab4f0af181fd3/libtmux-workspace/src/main/java/io/github/libtmux/workspace/WorkspaceParser.java).
