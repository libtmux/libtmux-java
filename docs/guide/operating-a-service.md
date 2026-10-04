# Failures, telemetry, and pane input

This guide is for a service that drives tmux on behalf of something else: it has
to decide whether a failed command may be sent again, see what every command
cost, and keep two threads from typing into the same pane.

## Whether a failed command may run again

A command that throws `DispatchException` says how far it got, and
`safeToRetry()` turns that into the one decision a caller needs. It is true when
tmux never started (`NOT_DISPATCHED`), since nothing changed, and when every
command in the request only reads, since reading twice changes nothing either.
Otherwise tmux may already have applied it; read the state back before deciding,
and never send a mutation again blindly:

```java
import io.github.libtmux.exception.DispatchException;

// Given: Server server
try {
    server.globalOptions().set("@deployed", "yes");
} catch (DispatchException failure) {
    if (failure.safeToRetry()) {
        server.globalOptions().set("@deployed", "yes");
    } else {
        server.globalOptions().get("@deployed");
    }
}
```

The library never retries on its own. `safeToRetry()` is the predicate to give
the retry library you already use, such as Resilience4j or Failsafe. A caller
holding an outcome without an exception, from a report or a batch, asks
`DispatchOutcome.canRetryVerbatim(idempotence)` the same question, with
`CommandRequest.idempotence()` saying whether a request only reads.

A timeout is the same exception with the same answer. A group of commands
reports each one separately, through `OperationOutcome` on its batch result:
tmux stops a group at the first failure, so the commands after it did not run.

## One report per command

An `OperationObserver` on the configuration hears about every command after it
ends, on the thread that ran it:

```java
import io.github.libtmux.Server;
import io.github.libtmux.transport.OperationReport;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

// Given: ServerConfig config
List<OperationReport> reports = new CopyOnWriteArrayList<>();
ServerConfig watched = config.toBuilder().observer(reports::add).build();
try (Server observed = Server.open(watched)) {
    observed.cmd("display-message", "-p", "hi");
}
OperationReport last = reports.get(reports.size() - 1);

last.verbs();                                     // → [if-shell, display-message]
last.certainty();                                 // → COMPLETE
last.exitCode();                                  // → OptionalInt[0]
```

A report carries the command verbs, not their arguments, since arguments hold
session names, socket paths, and whatever a caller typed. It also carries how
long the call waited for a free slot (`queued`), how long it ran (`elapsed`),
line counts, and at most 240 characters of stderr in `boundedError`, which
`toString` leaves out. An observer that throws is logged at `WARNING` with its
stack trace and otherwise ignored; the command's own result is unaffected, and
nothing is retried.

The version check emits its own `run-shell` probe report. The probe fires none
of a user's `after-*` or `command-error` hooks, so checking a call's daemon has
no effect a hook could see. The request's report includes the `if-shell` version
guard before the requested command.

A report's `id` counts calls on one transport, so two reports can be told
apart; it is not a request id for tracing. None is needed: the observer runs on
the thread that made the call, so whatever that thread carries - a logging MDC,
an OpenTelemetry context, a thread local - is there to read:

```java
// Given: ServerConfig config
ThreadLocal<String> request = new ThreadLocal<>();
Map<String, String> seen = new ConcurrentHashMap<>();
ServerConfig traced = config.toBuilder()
        .observer(report -> seen.put(report.verbs().getLast(), request.get()))
        .build();
try (Server server = Server.open(traced)) {
    request.set("req-42");
    server.cmd("display-message", "-p", "hi");
}

seen.get("display-message");                      // → req-42
```

This is also where a canceled call shows up. A Scala Cats caller that cancels a
command after it reached tmux gets a plain cancellation; the report for that
command says `UNKNOWN`.

## One writer per pane

Keys, a paste, and a shell run share one screen. `sendKeys`, `paste`, and `run`
each take the pane for the length of the call, and a second thread trying at the
same time gets an `IllegalStateException` instead of interleaved input. To keep
the pane across several calls, hold it:

```java
import io.github.libtmux.PaneInput;
import java.util.List;

// Given: Pane pane
try (PaneInput.Lease held = PaneInput.hold(pane)) {
    pane.sendKeys(List.of("echo", "Space", "one", "Enter"));
    pane.sendKeys(List.of("echo", "Space", "two", "Enter"));
}
```

The same thread may hold a pane it already holds; the pane is free when the
outermost lease closes. `holdInterruptible` is the hold for a long-running
command that something else may need to stop: another thread calls
`enterInterrupt` to send the stop without taking the pane. The lease is
per JVM. Two processes driving one tmux server do not see each other's holds.

A lease that nothing closes keeps its pane until the JVM exits. `PaneInput.held()`
lists every pane held right now, with when the hold began and the name of the
thread holding it, so a test fixture or a service's health check can find one:

```java
// Given: Pane pane
try (PaneInput.Lease held = PaneInput.hold(pane)) {
    PaneInput.heldSince(pane).isPresent();        // → true
}
PaneInput.heldSince(pane).isPresent();            // → false
```

## Where a control client starts

A custom `TmuxTransport` decides where tmux runs: a container, another user, a
remote host. Commands go through `execute`, and a control client, which stays
attached and so cannot borrow a command's slot, is started by the transport's
`ControlCarrier`. `Server.control` uses that carrier, so the attachment lands in
the same place as the commands. A transport that offers none makes
`Server.control` throw rather than attach to whatever this machine calls tmux.

## Nested commands

The feature guards read the commands a call carries, not a tmux command string
nested inside one: an `if-shell` body, a `run-shell -C` argument, a hook, a brace
block or a sourced file. A service that builds those strings from input can send
a command the library would have refused, and on some releases that ends the
server. [Batching and chaining](batching-and-chaining.md#what-the-guards-do-not-read)
lists the commands, the releases and the failures. On exact tmux 3.7, name
every nested or key-bound `break-pane`, or upgrade to 3.7a.
