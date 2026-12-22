package io.github.libtmux.scaladsl

import io.github.libtmux.Client as JavaClient
import io.github.libtmux.scaladsl.query.Expr

/** A captured attached client, opaque over the Java handle. Every operation
  * beyond equality is an extension method on [[Client]].
  *
  * **Captured state.** Whereas `Session`, `Window`, and `Pane` also bundle
  * their fields in `.info`, `Client` exposes its captured fields directly as
  * [[Client.name]], [[Client.session]], [[Client.attachment]], and
  * [[Client.server]], issuing no tmux command.
  *
  * **Switching and detaching.** [[Client.switchTo]] moves this client to
  * another session, [[Client.redraw]] asks tmux to redraw it, [[Client.detach]]
  * disconnects this client while leaving sessions running, and
  * [[Client.detachOthers]] disconnects every other client.
  *
  * **Refreshing.** [[Client.fetchAttachment]] takes a new capture and returns
  * what this client is currently viewing, and [[Client.refresh]] returns a
  * replacement `Client` capture.
  */
opaque type Client = JavaClient

object Client extends generated.ClientOps {

  private[scaladsl] def wrap(java: JavaClient): Client = java

  given CanEqual[Client, Client] = CanEqual.derived

  // Generated from field-catalog.tsv: see Pane.scala's own export for why this is a re-export of
  // a separate generated object rather than a same-file companion.
  export io.github.libtmux.scaladsl.generated.ClientFields.*

  // Nested, not top-level: see Pane.scala's own asJava for why.
  extension (self: Client) {

    /** The underlying Java client. Opaque wrapping is free, so this never
      * copies scope or state.
      */
    def asJava: JavaClient = self

    /** Evaluates `expr` against this captured client with no tmux I/O. */
    def matches(expr: Expr[Client]): Boolean = Expr.testJava(expr, self.asJava)
  }

  extension (clients: IterableOnce[Client]) {

    /** The captured clients `expr` matches: a local filter over what is already
      * held.
      */
    def matching(expr: Expr[Client]): Vector[Client] =
      clients.iterator
        .filter(client => Expr.testJava(expr, client.asJava))
        .toVector
  }
}
