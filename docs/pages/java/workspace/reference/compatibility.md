---
title: Runtime and configuration support
description: Runtime requirements and configuration boundaries for the Java workspace command.
port: java
product: workspace
sidebar:
  label: Runtime and configuration support
  group: "Reference"
  order: 30
tableOfContents: true
---

`tmux-workspace` is the Java command for loading and capturing tmux
workspaces. The [installation guide](../../guides/installation/) builds the
command from its release tag and runs a session on a private socket. The
walkthroughs require tmux 3.3a or newer. A daemon older than 3.3a is refused before any effect; see [tmux support](../../../../tmux/guides/tmux-support/).

## Runtime and execution

Use JDK 25 or newer. Keep the generated application distribution together;
its launcher depends on the adjacent libraries. Native services handle loading,
capture, discovery, search, conversion, import and editing.

Plugins, custom builders and `shell` need the optional tmuxp 1.74.0 environment
selected by `TMUX_WORKSPACE_PYTHON`. The environment also needs a Python libtmux
that is [not released yet](../../cli/shell/#runtime-requirement). Extension
append refuses a document containing `before_script` to preserve its borrowed
session on failure.

The CLI validates execution fields before changing tmux. Use the separate
workspace library reference when constructing sessions from Java code.

## Configuration and failure handling

Read [configuration](../../configuration/) for the CLI's fields. Unsupported
execution fields fail visibly; generic [conversion](../../cli/convert/)
preserves document values without proving that they can be executed.

Use [machine output](../output/) for automation and check both the process
status and any retained effects. Capture reads live tmux state; it cannot
recover original command arguments, scripts, comments or application state.

[Examples](../../examples/gallery/) provide complete starter documents. Their
pane commands can need additional applications and directories when adapted.
Use [library internals](../../internals/) for the programmatic builder.

[CLI source](https://github.com/libtmux/libtmux-java/blob/4ad7f36f896f7af0b1c262bde64ab4f0af181fd3/libtmux-workspace-cli/README.md).
