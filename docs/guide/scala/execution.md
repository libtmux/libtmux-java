# Execution

The direct-style facade runs operations immediately. The Cats facade
constructs lazy effects: creating a read or mutation effect performs no tmux
I/O, and evaluating it again repeats the operation. Both delegate commands and
transport behavior to Java. Choose the [direct-style server][server] for
ordinary synchronous code or the [Cats server][cats-server] inside a managed
effect scope.

Here `config` is a `ServerConfig` for an existing tmux server. The same
read effect observes the value present at each evaluation:

<!-- snippet: scala-io: execution-repeats-a-read -->
```scala
import cats.effect.IO
import io.github.libtmux.scaladsl.catseffect.Server

Server.resource[IO](config).use { server =>
  val name = "scala-guide-session"
  val read = server.hasSession(name)
  for {
    before <- read
    _ <- server.newSession(name)
    after <- read
    _ <- IO {
      assert(!before)
      assert(after)
    }
  } yield ()
}
```

Captured `info`, session windows, window panes, and client attachments are pure
reads with no parentheses in either facade. Subsystem accessors —
`Server.hooks`, `Pane.options`, `Server.shell`, and the rest — also touch no
tmux state and return wrapped Scala handles on both facades (`cats` wraps their
reads and mutations in `F`; direct style blocks). Filtering their immutable
collections does not refresh them. Nullary Cats reads and mutations omit empty
`()` (`server.panes`, `window.refresh`). `Pane[F].currentPath` also returns `F[java.nio.file.Path]` via `F.delay`
because decoding can throw `UnencodableTextException` (direct-style
`Pane.currentPath` is likewise parenless and throws the same exception), while
`currentPathText` stays pure. Direct-style
methods that reach tmux keep `()` (`server.panes()`, `window.refresh()`), while
metadata/plan readers (`Server.admissionBound`/`config`/`identity`,
`Batch.size`/`length`, `CommandChain.size`, `Channel.name`) and handwritten
local-state readers (`ControlClient.isAlive`/`standardError`/
`standardErrorTruncated`, `LiveView.current`/`isEnded`/`cause`,
`Observation.droppedCount`/`droppedBytes`/`retainedBytes`/`isClosed`/
`termination`) omit `()`.
`Pane.awaitText` polls captured text.

## Admission and blocking work

Cats operations run through an [interruptible blocking boundary][execution],
including a server or control client's own acquisition step and every
subsystem operation reached through `Server.hooks`, `Pane.options`, and the
rest. Both owned and borrowed servers accept any positive `maxConcurrentCalls`
(default four); on a borrowed server, that bound covers only calls through that
facade, so its owner must account for other users and the underlying transport's
capacity.

`Pane.awaitText`, `Pane.watchText`, `Pane.await`, `Channel.await`,
`Channel.drain`, `batchReservingCapacity`, and `chainReservingCapacity` reserve
one facade call for work that can release the wait (`Execution.waiting`), and
require capacity of at least two. `Pane.run` and `Pane.runHere` use ordinary
admission (`Execution.apply`), so they work with `maxConcurrentCalls = 1`;
their private completion channel is normally signalled by the pane's shell.

Use `server.within(timeout)` to derive a `Server` sharing the same transport
and execution bound with a different per-command timeout. Use `Server.borrow`
to leave a Java client open on release, or `Server.adopt` to close it on
release.

This bounds admitted calls; it does not make Java I/O thread-free. Waiting
operations occupy blocking workers, and process transport uses its own workers
to service child processes. The limit does not bound the number of fibers a
caller may queue. Use bounded effect traversal when submitting a large
collection. Ordered traversal preserves result order, while concurrent tmux
mutations can still reach the daemon in a different order.

Prompt cancellation depends on a borrowed transport honoring interruption and
completing its cleanup.

Command timeouts start when Java receives the operation, after Scala admission.
An effect timeout can bound admission and execution together, but cancellation
still waits for the operation's cleanup. A timeout is not a promise that a
dispatched mutation had no effect.

## Failures and cancellation

Ordinary failures preserve Java's exception and dispatch certainty: the sealed
`LibTmuxException` tree matches directly from Scala, and
`DispatchException#safeToRetry` answers whether retrying is safe without a
lookup table. A `NOT_DISPATCHED` transport failure differs from `UNKNOWN`: the
latter may have changed tmux. Raw `Server.cmd` returns the opaque
`io.github.libtmux.scaladsl.CommandResult`, so a nonzero exit remains data with
`stdout` and `stderr` as `Vector[String]`.

Cats cancellation interrupts local work, waits for owned cleanup, and ends in
`Outcome.Canceled` whether or not the command reached tmux. Cancellation carries
no error, so the facade does not turn it into one. To learn whether a canceled
command was dispatched, set an `observer` on `ServerConfig` (for example
`ServerConfig(observer = Some(report => ...))` or
`config.withObserver(report => ...)`):
the process transport reports `UNKNOWN` for a command it interrupted after
starting. Treat a canceled mutation as possibly dispatched; the facade does not
retry it, roll it back, or switch transports. A daemon-side shell job can
continue after its requesting client is canceled. Closing a borrowed transport
from its owner can instead produce an ordinary Java `UNKNOWN` failure.

## Control replies

`ControlClient.send` reports a [protocol reply][control] (`ControlReply`).
`succeeded` means a successful reply frame arrived; deferred tmux work can
still be running. Use a separate completion signal for that work. Canceling one
call interrupts only that caller; a dispatched request remains with the writer
until its reply or deadline. A deadline after dispatch, or releasing the control
resource, can end the attachment and its queued requests and observations. Use
separate attachments when their lifetimes must be independent.

`ControlClient.isAlive` reports whether that process is still running.
`ControlClient.standardError` is the text that process wrote to its error
stream, at most 4096 bytes. `standardErrorTruncated` says the stream continued
past that bound. `ControlClient.watch` asks tmux to push a format when its value
changes, and `unwatch` removes that name. A target that is not a pane or
window id watches the attached session.

[server]:
  ../../../libtmux-scala/src/main/scala/io/github/libtmux/scaladsl/Server.scala
[cats-server]:
  ../../../libtmux-scala-cats/src/main/scala/io/github/libtmux/scaladsl/catseffect/Server.scala
[execution]:
  ../../../libtmux-scala-cats/src/main/scala/io/github/libtmux/scaladsl/catseffect/Execution.scala
[control]:
  ../../../libtmux-scala-cats/src/main/scala/io/github/libtmux/scaladsl/catseffect/ControlClient.scala
