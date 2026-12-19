# examples

**Whole runnable programs. Not published.**

The README and the guides carry snippets. These are the other thing: complete
programs with a `main`, short enough to read in one go and real enough to run.

| example | shows |
| --- | --- |
| [`BuildAWorkspace`](src/main/java/io/github/libtmux/examples/BuildAWorkspace.java) | making a session, a window, a split, and choosing a layout |
| [`FindPanesRunning`](src/main/java/io/github/libtmux/examples/FindPanesRunning.java) | typed filters over a capture, without asking tmux twice |
| [`RecoverBuildQueue`](#recover-a-build-after-a-crash) | reattaching to a worker and publishing a job once after a coordinator restart |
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

## Recover a build after a crash

[`RecoverBuildQueue.java`](src/main/java/io/github/libtmux/examples/RecoverBuildQueue.java)
starts a private tmux server and runs its coordinators in separate JVMs.
Run from the checkout on JDK 25 or newer with tmux on `PATH` and a local
filesystem that supports hard links.

```console
$ ./gradlew :examples:compileJava
```

```console
$ java -cp examples/build/classes/java/main:libtmux/build/classes/java/main \
    io.github.libtmux.examples.RecoverBuildQueue
```

The first coordinator stops with a worker still in its pane. The second opens
the same socket and shows the same pane ID and process ID. It lets the worker
finish, checks the completed file, and publishes it before stopping in turn.

The third coordinator runs a fresh attempt for the same job. A hard link from
the completed file to the logical job's publication path creates that path only
once. The example prints `Published app-release: 1`.

Pass `--naive` after the class name to replace the commit with an append.
Retrying after a successful append produces `Published app-release: 2`.
The owner closes the private server and removes the example files in both runs.

## Next

- [`libtmux`](../libtmux/) · [Getting started](../docs/guide/getting-started.md)
