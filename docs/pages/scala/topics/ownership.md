---
port: "scala"
route: "topics/ownership"
title: "Client and effect lifetimes"
description: "Choose an owner for Java handles and keep work inside the effect resource."
sidebar: {"label": "Client and effect lifetimes", "group": "Topics", "order": 2}
tableOfContents: true
---

Opening a Scala server owns a Java client. Closing it releases transport and
local workers. Killing the tmux daemon is a separate operation and requires a
separate ownership decision. `Server.start()` is the exception: it starts a
private tmux server, and closing it stops that server and removes its directory.

## Direct and effect scopes differ

| Facade | Lifetime |
| --- | --- |
| Direct `Server.open` | Use `Using.resource` or an explicit cleanup scope. |
| Direct `Server.start` | Owns a private tmux server; closing it stops tmux and removes its directory. |
| Direct `Server.borrow` | Passes a Scala `Server` over the Java client to a callback and leaves the client open; do not close it there. |
| Direct `Server.adopt` | Wraps the same Java client; closing the facade also closes that client. |
| Cats `Server.resource` | Acquires and closes its owned client within a `Resource`. |
| Cats `Server.start` | Does the same as direct `Server.start` within a `Resource`. |
| Cats `Server.borrow` | Scopes facade work while leaving the borrowed Java client with its existing owner. |
| Cats `Server.adopt` | Scopes facade work and closes the Java client on release. |

Borrow when another part of the program owns the Java client. Adopt when nothing
else will close it.
The [ownership guide](../../guides/ownership/) specifies both contracts.

## Captured data outlives an operation

Direct handles are opaque over their Java objects. They do not make another
copy of entity identity. `asJava` exposes the same handle, with the same ownership
and threading obligations.

Captured fields remain observations you can inspect locally. Keeping a handle or
an unevaluated effect after a resource body returns does not extend the resource's
lifetime. Executing work through the released effect facade fails.

Cats release rejects new work and cancels queued and running operations. It
interrupts a running call and waits for that call's own cleanup, not for the tmux
command to finish. It then closes an owned client. Borrowing changes who closes
the Java client; it does not remove cleanup of the facade's own work.

## Attachments and observations have their own scopes

An attached control client owns a separate process attachment. Acquire an
observation inside that attachment and release it first. Use separate attachments
when command cancellation must not end an observation.

A raw Java handle obtained inside an owned scope cannot keep that scope alive.
If an external owner closes a borrowed transport while a request is running,
preserve the resulting dispatch uncertainty. Do not convert it to a successful
empty result or replay the operation automatically.

Run the [transport examples](../../concepts/transports/) and read the
[ownership guide](../../guides/ownership/) for the native resource boundaries.
