# Queries

Acquire once, then use Scala collections. A handle's captured fields (`.info`
on `Pane`, `Window`, and `Session`, returning the zero-cost opaque
`PaneState`/`WindowState`/`SessionState` mirror with `Option` accessors, and
`.name`/`.session` directly on `Client`) describe state as of that capture. A
`filter`, `find`, `collect`, sort or comprehension over a `Vector` of handles
does not acquire another snapshot. A custom predicate can still perform whatever
work its author puts inside it.

## Native predicates

`config` identifies the server. Keep the capture while deriving several views
of the same data. A view defers local computation; it does not refresh tmux.

<!-- snippet: scala-sync: query-native -->
```scala
import io.github.libtmux.scaladsl.Server
import scala.util.Using

Using.resource(Server.open(config)) { server =>
  val panes = server.panes()
  val named = panes.filter(_.title.nonEmpty)
  val paths = panes.collect {
    case pane if pane.pid.isDefined => pane.currentPathText
  }
  val firstActive = panes.find(_.active)
  val deferred = panes.view.filter(_.title.nonEmpty)
  assert(deferred.toVector == named)
  assert(paths.size <= panes.size)
  assert(firstActive.forall(_.active))
}
```

Missing metadata answers as `Option` (for example `pane.pid: Option[Long]` and
`pane.floating: Option[Boolean]`): a missing PID is `None`, distinct from
`Some(0L)`, and unavailable floating-pane metadata is `None`, distinct from
`Some(false)`.

## The typed field DSL and strict cardinality

Fields hang on the handle type's own companion (`Pane.command`, `Pane.active`,
`Pane.id`, ...). `.matching` filters a captured `Vector` locally; `&&`, `||`,
and `!` compose expressions, alongside `.and`, `.or`, and `.not`.

Lookups by exact name (`server.session(name)`) return `Option[Session]`. When
you match by a query expression, `server.session(expr)` throws
`CardinalityException.MultipleMatches` if several sessions match; on a captured
`Vector`, `.exactlyOne` and `.atMostOne` return `Either[CardinalityError, ...]`
so ambiguous matches stay typed data.

<!-- snippet: scala-sync: query-cardinality -->
```scala
import io.github.libtmux.scaladsl.query.*

assert(Vector.empty[Int].atMostOne == Right(None))
assert(Vector("selected").exactlyOne == Right("selected"))
val ambiguous = Vector(1, 2).atMostOne
assert(ambiguous == Left(CardinalityError.MultipleMatches(2)))
```

## Symbolic and named operators

<!-- snippet: scala-sync: query-java-expression -->
```scala
import io.github.libtmux.scaladsl.{Pane, Server}
import io.github.libtmux.scaladsl.query.*
import scala.util.Using

Using.resource(Server.open(config)) { server =>
  val panes = server.panes()
  val expression =
    Pane.command.is("cat") && Pane.width.atLeast(1) && Pane.id.matches("^%[0-9]+$".r)
  val selected = panes.matching(expression)
  val native = panes.filter(p => p.currentCommand == "cat" && p.size.width >= 1)
  assert(selected == native)
}
```

The Cats module exports the same fields and `.matching` directly on its handle
companions and captured vectors, inside `map`:

<!-- snippet: scala-io: query-cats-as-java -->
```scala
import cats.effect.IO
import io.github.libtmux.scaladsl.catseffect.{Pane, Server}

Server.resource[IO](config).use { server =>
  val expression = Pane.width.atLeast(1)
  server.panes.map { panes =>
    val matched = panes.matching(expression)
    assert(matched.nonEmpty)
    assert(matched.forall(_.size.width >= 1))
  }
}
```

This is still local evaluation over a captured vector; it does not run a tmux
command. Note that expressions built from Cats companion fields carry the
direct-style handle type (`Expr[io.github.libtmux.scaladsl.Pane]`, not
`Expr[catseffect.Pane]`).

An invalid field/operator combination must fail at compilation:

<!-- snippet: scala-reject: query-invalid-op | contains is not a member -->
```scala
import io.github.libtmux.scaladsl.Pane
Pane.active.contains("yes")
```

## Relationships and identity

Java's `Session_`, `Window_`, `Pane_` and `Client_` expose the canonical
fields; the Scala field companions are one-line forwards to them, never a
second, hand-copied metamodel. Use their existing `any`, `all`, `none` and
to-one `is` relations, exposed through `Fields.ToManyRef`/`Fields.ToOneRef`.
`all` over an empty relation is true. Applying `any` to a conjunction requires
one related object satisfying both conditions; conjoining two separate `any`
expressions allows two different related objects.

Window equality includes its session and index placement. Pane equality is
physical, while traversal retains each occurrence's window context. A vector
can therefore contain equal pane handles reached through different links.
Deduplicate only when that is the intended question, retaining server identity
when mixing endpoints. See [ownership](ownership.md).

## Serialization and regular expressions

Opted-in serialization uses the separate Java `libtmux-jackson` artifact and
its `libtmux.filter/1` schema, over the raw Java `FilterExpr` an `Expr[T]`
wraps (`.asJava`). Keep the canonical Java field and relation objects;
rebuilding an accessor with the same name does not establish model authority.
Unknown schemas, fields, operators and relations remain errors. Arbitrary
Scala closures are not serialized.

Regex matching accepts either a `java.util.regex.Pattern` or a Scala
`scala.util.matching.Regex` (using substring search via `Matcher.find`).
Neither the expression adapter nor serialization implies tmux `-f` compilation
or an MCP query parameter.
