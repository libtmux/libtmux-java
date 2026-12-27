---
title: "Java workspace internals"
description: "Architecture and development interfaces of the Java workspace builder."
port: java
product: workspace
sidebar:
  label: Overview
  group: Internals
  order: 0
tableOfContents: true
---

Build and inspect tmux sessions from application code with the workspace
library. To load files from a terminal, start with the
[native CLI walkthrough](../guides/installation/).

## Builder pipeline

The public `WorkspaceBuilder` facade reads or parses YAML into immutable
configuration records, then builds through a supplied core `Server`.
Parsing and applying use separate package-private helpers. The caller owns
command-line handling, attachment, and the server connection.

## Read the implementation

- [Guides](./guides/) show builder setup and application code.
- [Topics](./topics/) explain configuration, behavior, and failures.
- [Examples](./examples/) exercise the builder through the language API.
- [API](../reference/) links the configuration and construction interfaces.

## Implementation scope

`libtmux-workspace` builds a new tmux session from a YAML description. It uses
libtmux's Java API and returns the session after capturing the completed
window and pane structure.

The module accepts session names, windows, layouts, panes and ordered shell
commands. It rejects
unknown configuration fields instead of accepting a larger file with missing
behavior.

## Package and runtime

Use the [`io.github.libtmux:libtmux-workspace`](https://central.sonatype.com/artifact/io.github.libtmux/libtmux-workspace) artifact with the libtmux BOM.
The module targets Java 25 and requires tmux 3.3a or newer on the host to build
a workspace. Parsing YAML does not create a session.

[Module documentation](https://github.com/libtmux/libtmux-java/blob/4ad7f36f896f7af0b1c262bde64ab4f0af181fd3/libtmux-workspace/README.md)
