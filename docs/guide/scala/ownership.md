# Ownership

Opening a Scala server owns a Java client. Closing that client releases its
transport and local workers; it does not kill the tmux daemon. `killServer` is
an explicit, separate operation. A borrowed facade leaves the original Java
client under its existing owner's control.

`Server.start()` is the exception: it starts a private tmux server, and closing
it ends that server and removes its directory, so
`Using.resource(Server.start()) { server => ... }` leaves nothing behind.
`catseffect.Server.start` does the same as a `Resource`.

## Direct-style scopes

[`Server.open`][server] returns an opaque `Server`, bounded by `AutoCloseable`,
for `scala.util.Using.resource` or an explicit `try`/`finally` scope — the
bound is the type's own, so `close()` needs no forwarding of its own. Its
`close` is idempotent. `Server.borrow(java)(server => ...)` runs a callback
against a Java client without taking ownership, so the Java client stays open
under its original owner when the callback returns; it passes a borrowed
`Server` into the callback rather than returning one, and the callback body
should not call `server.close()` on it. `Server.adopt` transfers ownership, so
closing the facade closes the Java client too.

An opaque handle carries no Scala-side scope state of its own — no
owned/closed/parent bookkeeping to keep in sync with Java's. Whether a call
through it fails after the owning `Server` closes is exactly Java's own
use-after-close contract (`ServerClosedException`), not a second policy this
facade adds.

## Effect scopes

[`catseffect.Server.resource`][cats-server] acquires the client when its `Resource`
runs. `catseffect.Server.borrow` also returns a `Resource` without closing the
Java client on release; `catseffect.Server.adopt` closes the Java client on
release. Both
scope the operations submitted through the returned facade.
Release rejects new work, cancels queued and running operations (without
blocking teardown on non-interruptible child processes), and then closes the
owned client if there is one.

Returning a handle or an unevaluated effect from the resource body does not
extend its lifetime. The handle's captured data remains available; executing
its effect after release fails. Release cancels operations still running; an
operation can finish before that cancellation reaches it. A caller that masks
cancellation can receive a scope-closed failure instead of waiting indefinitely
for a canceled child operation.

Partial acquisition failure and failure in the resource body still release
what the resource acquired. Cancellation also waits for cleanup. Borrowing
changes which client is closed, not the requirement to release the facade's
own work. If an external owner closes a borrowed transport while a request is
dispatched, that request can fail with Java's `UNKNOWN` dispatch outcome. The
facade preserves that failure; it does not turn owner closure into a successful
empty result or an automatic retry.

Here `config` selects an existing server with a session. The outer resource
owns Java. The inner Scala scope borrows it, and the original client still
answers after that scope ends:

<!-- snippet: scala-io: ownership-borrowed-client -->
```scala
import cats.effect.{IO, Resource}
import io.github.libtmux.Server as JavaServer
import io.github.libtmux.scaladsl.catseffect.Server as ScalaServer

Resource
  .make(IO.blocking(JavaServer.open(config.asJava)))(java =>
    IO.blocking(java.close())
  )
  .use { java =>
    ScalaServer.borrow[IO](java).use { server =>
      server.sessions.flatMap(values => IO(assert(values.nonEmpty)))
    }.flatMap(_ => IO.blocking(assert(java.isAlive())))
  }
```

## Java identity and one escape hatch

Every direct-style handle is opaque over its Java one — the same object, not a
copy — so equality and hash code are Java's own. A pane's identity is
physical; a window's identity includes its captured session and window
index. Borrowing does not replace that identity by reacquiring the same
textual ID. Refresh follows the Java contract and can return a pane through a
different window occurrence.

`.asJava` is the one escape hatch on every wrapped handle and subsystem
(`Server`, `Session`, `Window`, `Pane`, `Client`, `Channel`, `ControlClient`,
and all nine subsystems), always public: opaque wrapping is free, so it is a
zero-cost coercion, never a copy and never a second, more "unsafe" name to reach
for. Code using the raw Java handle must
still follow its ownership and threading contract. Reaching `.asJava` from an
owned scope does not keep that client open past the Scala facade's own
`close()`; reaching it from a borrowed scope does not make the Scala facade
its owner.

## Control attachments

[`ControlClient.attach`][control] on a captured session owns a separate
process attachment to that capture's process, started by the session's
transport. Both forms require tmux 3.7+ and a carrier-owned pinned socket before
control initialization. `ControlClient.attachUnfenced` selects the daemon
answering at call time; it does not require a previously captured incarnation.
Releasing either stops its admitted requests before closing the attachment and
preserves the daemon.

Acquire an output or event subscription inside the attachment's resource and
before starting its producer. Release the subscription before the attachment.
An [observation][observation] allows one active stream consumer; canceled
consumption releases that slot. Releasing the observation closes its Java
subscription and discards buffered events. Keep command and observation
attachments separate when canceling a command must not end observation.

See [execution](execution.md) for admission bounds, cancellation uncertainty,
and the difference between a control acknowledgement and command completion.

[server]:
  ../../../libtmux-scala/src/main/scala/io/github/libtmux/scaladsl/Server.scala
[cats-server]:
  ../../../libtmux-scala-cats/src/main/scala/io/github/libtmux/scaladsl/catseffect/Server.scala
[control]:
  ../../../libtmux-scala-cats/src/main/scala/io/github/libtmux/scaladsl/catseffect/ControlClient.scala
[observation]:
  ../../../libtmux-scala-cats/src/main/scala/io/github/libtmux/scaladsl/catseffect/Observation.scala
