# examples

**Whole runnable programs. Not published.**

The README and the guides carry snippets. These are the other thing: complete
programs with a `main`, short enough to read in one go and real enough to run.

| example | shows |
| --- | --- |
| [`BuildAWorkspace`](src/main/java/io/github/libtmux/examples/BuildAWorkspace.java) | making a session, a window, a split, and choosing a layout |
| [`DebugPython`](#inspect-a-paused-python-program) | evaluating a value in pdb and checking the result after resuming Python |
| [`FindPanesRunning`](src/main/java/io/github/libtmux/examples/FindPanesRunning.java) | typed filters over a capture, without asking tmux twice |
| [`WatchPaneOutput`](src/main/java/io/github/libtmux/examples/WatchPaneOutput.java) | control mode: reading `%output` as tmux pushes it |
| [`WatchWhatChanges`](src/main/java/io/github/libtmux/examples/WatchWhatChanges.java) | control mode: typed notifications as the server changes |
| [`RunACommand`](src/main/java/io/github/libtmux/examples/RunACommand.java) | running a command to its exit status, not reading the screen |
| [`ServeTmuxOverMcp`](src/main/java/io/github/libtmux/examples/ServeTmuxOverMcp.java) | serving this tmux to a model over MCP |
| [`WatchWithFlow`](src/main/kotlin/io/github/libtmux/examples/WatchWithFlow.kt) | Kotlin: pushed output as a `Flow`, and cancelling a wait |
| [`BlockingWorkspace`](src/main/scala/io/github/libtmux/scaladsl/examples/BlockingWorkspace.scala) | Scala: opaque handles, a layout, and the typed field query (`exactlyOne`) |
| [`CaptureConcurrently`](src/main/scala/io/github/libtmux/scaladsl/examples/CaptureConcurrently.scala) | Scala, Cats: three panes captured at once, each keeping its pane's identity |
| [`ObserveChanges`](src/main/scala/io/github/libtmux/scaladsl/examples/ObserveChanges.scala) | Scala, Cats: live state as a `Signal`, reconciled against a window rename |
| [`ResourceBoundaries`](src/main/scala/io/github/libtmux/scaladsl/examples/ResourceBoundaries.scala) | Scala, Cats: borrowing a Java client, and cancelling one dispatched wait |
| [`WatchWithOx`](src/main/scala/io/github/libtmux/scaladsl/examples/WatchWithOx.scala) | Scala, Ox: a live view as a `Flow` in a supervised fork, watching a window appear |

Control and live-view examples require tmux 3.7+ and a carrier-owned
pinned socket. Other examples retain the core 3.3a minimum.

## Run one

The [common API programs](api/README.md) provide separate complete Java,
Kotlin, Scala Direct, and Scala Cats examples for construction, listings,
creation, queries, and pane input and capture. Each starts its own private
server with `Server.start`; their consumer build files are included alongside
the source-owned manifest.

```console
$ ./gradlew :examples:test
```

Or against a tmux server of your own:

```console
$ ./gradlew :examples:compileJava
```

```console
$ java -cp examples/build/classes/java/main:libtmux/build/classes/java/main \
    io.github.libtmux.examples.FindPanesRunning /tmp/libtmux-java-dev/demo/s nvim
```

The Scala programs take the tmux executable, socket path and configuration file
as their arguments. The Cats programs run their `IO` in `main`.

## Inspect a paused Python program

[`DebugPython.java`](src/main/java/io/github/libtmux/examples/DebugPython.java)
runs Python's standard-library debugger on a private tmux server. Run from the
checkout with JDK 25 or newer, tmux, and `python3` on `PATH`.

```console
$ ./gradlew :examples:compileJava
```

```console
$ java -cp examples/build/classes/java/main:libtmux/build/classes/java/main \
    io.github.libtmux.examples.DebugPython
```

pdb prints `result: 42` from a Python expression. The program checks that
complete screen line, sends `continue`, then reads the file Python wrote after
resuming. The Java program prints `Debugger printed 42` and `Program wrote 42`.

Pass `43` after the class name to see the check reject it and report the screen.
Both runs close the private server and remove the temporary debuggee files.

## Next

- [`libtmux`](../libtmux/) · [Getting started](../docs/guide/getting-started.md)
