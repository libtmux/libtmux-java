package io.github.libtmux.scaladsl.query

import io.github.libtmux.{
  Client as JavaClient,
  Pane as JavaPane,
  Session as JavaSession,
  Window as JavaWindow
}
import io.github.libtmux.query.FilterExpr as JavaFilterExpr
import io.github.libtmux.scaladsl.{Client, Pane, Session, Window}

/** Typeclass bridging a Scala handle type `S` (`Pane`, `Session`, `Window`, or
  * `Client`) to the Java handle type `Java` expected by Java's `FilterExpr`.
  * Closed to the four wrapped handles so queries cannot target arbitrary types.
  */
sealed trait QueryTarget[S] {
  type Java
  def toJava(value: S): Java
}

object QueryTarget {

  /** Refines [[QueryTarget]] with its associated Java handle type `J`. */
  type Aux[S, J] = QueryTarget[S] { type Java = J }

  given Aux[Pane, JavaPane] = new QueryTarget[Pane] {
    type Java = JavaPane
    def toJava(value: Pane): JavaPane = value.asJava
  }

  given Aux[Session, JavaSession] = new QueryTarget[Session] {
    type Java = JavaSession
    def toJava(value: Session): JavaSession = value.asJava
  }

  given Aux[Window, JavaWindow] = new QueryTarget[Window] {
    type Java = JavaWindow
    def toJava(value: Window): JavaWindow = value.asJava
  }

  given Aux[Client, JavaClient] = new QueryTarget[Client] {
    type Java = JavaClient
    def toJava(value: Client): JavaClient = value.asJava
  }
}

/** A filter over a Scala handle `T` (`Pane`, `Session`, `Window`, or `Client`),
  * opaque over Java's `FilterExpr` with zero allocation.
  */
opaque type Expr[T] = JavaFilterExpr[?]

object Expr {

  given [T]: CanEqual[Expr[T], Expr[T]] = CanEqual.derived

  /** Wraps an existing Java expression for the matching Scala handle `T`. */
  def apply[T, J](java: JavaFilterExpr[J])(using
      QueryTarget.Aux[T, J]
  ): Expr[T] = java

  private[scaladsl] def unsafeWrap[T](java: JavaFilterExpr[?]): Expr[T] = java

  private[scaladsl] def testJava[T](e: Expr[T], javaValue: Any): Boolean =
    rawJava(e).test(javaValue)

  private[query] def rawJava[T](e: Expr[T]): JavaFilterExpr[Any] =
    e.asInstanceOf[JavaFilterExpr[Any]]

  // Nested, not top-level: extension-method implicit scope for Expr[X] only reaches Expr's own
  // companion (found regardless of the caller's package), never a plain top-level def in this
  // package — a caller outside io.github.libtmux.scaladsl.query, such as Pane.scala, would
  // otherwise need an explicit import for every one of these.
  extension [T](e: Expr[T]) {

    /** The underlying Java expression, typed for the corresponding Java handle.
      */
    def asJava(using t: QueryTarget[T]): JavaFilterExpr[t.Java] =
      e.asInstanceOf[JavaFilterExpr[t.Java]]

    def &&(other: Expr[T]): Expr[T] =
      rawJava(e).and(rawJava(other))
    def ||(other: Expr[T]): Expr[T] =
      rawJava(e).or(rawJava(other))
    def unary_! : Expr[T] = rawJava(e).negate()

    /** `&&`, spelled out. */
    def and(other: Expr[T]): Expr[T] = e && other

    /** `||`, spelled out. */
    def or(other: Expr[T]): Expr[T] = e || other

    /** `unary_!`, spelled out. */
    def not: Expr[T] = !e

    /** Renders this expression as inspectable text. */
    def describe: String = rawJava(e).describe()

    /** Evaluates this expression against one Scala handle, with no tmux I/O. */
    def matches(value: T)(using t: QueryTarget[T]): Boolean =
      asJava.test(t.toJava(value))
  }
}
