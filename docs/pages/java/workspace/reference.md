---
title: "Java workspace builder API"
description: "Internal reference for the Java workspace builder and configuration APIs."
port: java
product: workspace
sidebar:
  group: Internals
  label: API
  order: 4
tableOfContents: true
---

The [`io.github.libtmux.workspace`](https://github.com/libtmux/libtmux-java/tree/4ad7f36f896f7af0b1c262bde64ab4f0af181fd3/libtmux-workspace/src/main/java/io/github/libtmux/workspace) package exposes the builder facade and
configuration records. Applications can parse YAML or construct the records
before building through a core `Server`.

## Builder facade

[`WorkspaceBuilder`](./io-github-libtmux-workspace-workspacebuilder-workspacebuilder/)
provides three static entry points:

- `read(Path)` reads a YAML file and wraps I/O errors in `UncheckedIOException`.
- `parse(String)` reads YAML text and rejects invalid descriptions.
- `build(Server, Workspace)` creates the session and returns a refreshed handle.

Parsing and reading do not contact tmux. Before it creates anything, `build`
checks that the target tmux supports each named or JSON layout, that each
layout description has a cell for every pane, and, on tmux 3.7 itself, that no
window name holds `.` or `:`. The
[builder topic](../internals/topics/#supported-configuration) lists these checks.

## Configuration records

[`Workspace`](./io-github-libtmux-workspace-workspace-workspace/)
holds the session name and ordered windows.
[`WindowSpec`](./io-github-libtmux-workspace-windowspec-windowspec/)
holds the name, optional layout, and panes.
[`PaneSpec`](./io-github-libtmux-workspace-panespec-panespec/)
holds the ordered shell commands.

These records copy their lists so later changes to an input list do not alter
a description already constructed.

## Errors and lifetime

Invalid configuration raises `IllegalArgumentException`, as does a layout
abbreviation that names no single layout on the target tmux. An exact built-in
layout name or a JSON layout that the target tmux predates raises
`UnsupportedFeatureException`. A window that ends with a different number of
panes than its configuration lists raises `IllegalStateException`. Build
failures keep the original exception and attach cleanup failures as suppressed
exceptions. The caller retains ownership of the supplied server and the
successful session. Use the core session API for later inspection or removal.

[Public builder contract](https://github.com/libtmux/libtmux-java/blob/4ad7f36f896f7af0b1c262bde64ab4f0af181fd3/libtmux-workspace/src/main/java/io/github/libtmux/workspace/WorkspaceBuilder.java)
