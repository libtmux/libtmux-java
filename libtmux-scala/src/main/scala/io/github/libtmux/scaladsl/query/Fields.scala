package io.github.libtmux.scaladsl.query

import io.github.libtmux.query as javaquery
import java.util.regex.Pattern
import scala.jdk.CollectionConverters.*
import scala.util.matching.Regex

/** Typed field handles, wrapping Java's `io.github.libtmux.query.Fields` so
  * every operator returns a typed [[Expr]] on Scala handles.
  */
object Fields {

  /** Shared operators for string-valued query fields. */
  sealed abstract class TextFieldBase[T] private[scaladsl] (
      protected val java: javaquery.Fields.TextField[?]
  ) {

    /** Matches values containing `value`. */
    def contains(value: String): Expr[T] = Expr.unsafeWrap(java.contains(value))

    /** Matches values starting with `value`. */
    def startsWith(value: String): Expr[T] =
      Expr.unsafeWrap(java.startsWith(value))

    /** Matches values ending with `value`. */
    def endsWith(value: String): Expr[T] = Expr.unsafeWrap(java.endsWith(value))

    /** Matches values matching the compiled regex `value`. */
    def matches(value: Pattern): Expr[T] = Expr.unsafeWrap(java.matches(value))

    /** Matches values matching the Scala regex `value`. */
    def matches(value: Regex): Expr[T] =
      Expr.unsafeWrap(java.matches(value.pattern))
  }

  /** Query field holding a plain text value. */
  final class TextField[T] private[scaladsl] (
      java: javaquery.Fields.TextField[?]
  ) extends TextFieldBase[T](java) {

    /** Matches values equal to `value`. */
    def is(value: String): Expr[T] = Expr.unsafeWrap(java.is(value))

    /** Matches values not equal to `value`. */
    def isNot(value: String): Expr[T] = Expr.unsafeWrap(java.isNot(value))

    /** Matches values equal to any member of `values`. */
    def in(values: Iterable[String]): Expr[T] =
      Expr.unsafeWrap(java.in(values.asJavaCollection))

    /** Matches values equal to any of the given values. */
    def in(first: String, rest: String*): Expr[T] = in(first +: rest)
  }

  /** Text identifier field supporting both typed Scala IDs (such as `PaneId`)
    * and raw `String` comparisons.
    */
  final class IdField[T, ID] private[scaladsl] (
      java: javaquery.Fields.TextField[?],
      private val format: (ID | String) => String
  ) extends TextFieldBase[T](java) {

    /** Matches identifiers equal to `value` (typed `ID` or raw `String`). */
    def is(value: ID | String): Expr[T] =
      Expr.unsafeWrap(java.is(format(value)))

    /** Matches identifiers not equal to `value` (typed `ID` or raw `String`).
      */
    def isNot(value: ID | String): Expr[T] =
      Expr.unsafeWrap(java.isNot(format(value)))

    /** Matches identifiers equal to any member of `values` (typed `ID`s, raw
      * `String`s, or empty collections such as `Nil` / `Seq.empty`).
      */
    def in(values: Iterable[ID | String]): Expr[T] =
      Expr.unsafeWrap(java.in(values.map(format).asJavaCollection))

    /** Matches identifiers equal to any of the given typed `ID` or raw `String`
      * values.
      */
    def in(first: ID | String, rest: (ID | String)*): Expr[T] =
      in(first +: rest)
  }

  /** Shared base for integer-valued query fields. */
  sealed abstract class NumberFieldBase[T] private[scaladsl] (
      protected val java: javaquery.Fields.NumberField[?]
  )

  /** Query field holding a plain integer value. */
  final class NumberField[T] private[scaladsl] (
      java: javaquery.Fields.NumberField[?]
  ) extends NumberFieldBase[T](java) {

    /** Matches values equal to `value`. */
    def is(value: Int): Expr[T] = Expr.unsafeWrap(java.is(value))

    /** Matches values not equal to `value`. */
    def isNot(value: Int): Expr[T] = Expr.unsafeWrap(java.isNot(value))

    /** Matches values strictly less than `value`. */
    def lessThan(value: Int): Expr[T] = Expr.unsafeWrap(java.lessThan(value))

    /** Matches values less than or equal to `value`. */
    def atMost(value: Int): Expr[T] = Expr.unsafeWrap(java.atMost(value))

    /** Matches values strictly greater than `value`. */
    def greaterThan(value: Int): Expr[T] =
      Expr.unsafeWrap(java.greaterThan(value))

    /** Matches values greater than or equal to `value`. */
    def atLeast(value: Int): Expr[T] = Expr.unsafeWrap(java.atLeast(value))

    /** Symbolic alias for [[lessThan]]. */
    def <(value: Int): Expr[T] = lessThan(value)

    /** Symbolic alias for [[atMost]]. */
    def <=(value: Int): Expr[T] = atMost(value)

    /** Symbolic alias for [[greaterThan]]. */
    def >(value: Int): Expr[T] = greaterThan(value)

    /** Symbolic alias for [[atLeast]]. */
    def >=(value: Int): Expr[T] = atLeast(value)
  }

  /** Numeric index field supporting both typed Scala indices (such as
    * `WindowIndex`) and raw `Int` comparisons, including `IDX | Int` unions.
    */
  final class IndexField[T, IDX] private[scaladsl] (
      java: javaquery.Fields.NumberField[?],
      private val toInt: (IDX | Int) => Int
  ) extends NumberFieldBase[T](java) {

    /** Matches indices equal to `value` (typed `IDX` or raw `Int`). */
    def is(value: IDX | Int): Expr[T] = Expr.unsafeWrap(java.is(toInt(value)))

    /** Matches indices not equal to `value` (typed `IDX` or raw `Int`). */
    def isNot(value: IDX | Int): Expr[T] =
      Expr.unsafeWrap(java.isNot(toInt(value)))

    /** Matches indices strictly less than `value` (typed `IDX` or raw `Int`).
      */
    def lessThan(value: IDX | Int): Expr[T] =
      Expr.unsafeWrap(java.lessThan(toInt(value)))

    /** Matches indices less than or equal to `value` (typed `IDX` or raw
      * `Int`).
      */
    def atMost(value: IDX | Int): Expr[T] =
      Expr.unsafeWrap(java.atMost(toInt(value)))

    /** Matches indices strictly greater than `value` (typed `IDX` or raw
      * `Int`).
      */
    def greaterThan(value: IDX | Int): Expr[T] =
      Expr.unsafeWrap(java.greaterThan(toInt(value)))

    /** Matches indices greater than or equal to `value` (typed `IDX` or raw
      * `Int`).
      */
    def atLeast(value: IDX | Int): Expr[T] =
      Expr.unsafeWrap(java.atLeast(toInt(value)))

    /** Symbolic alias for [[lessThan]]. */
    def <(value: IDX | Int): Expr[T] = lessThan(value)

    /** Symbolic alias for [[atMost]]. */
    def <=(value: IDX | Int): Expr[T] = atMost(value)

    /** Symbolic alias for [[greaterThan]]. */
    def >(value: IDX | Int): Expr[T] = greaterThan(value)

    /** Symbolic alias for [[atLeast]]. */
    def >=(value: IDX | Int): Expr[T] = atLeast(value)
  }

  /** Query field holding a boolean flag. */
  final class FlagField[T] private[scaladsl] (
      private val java: javaquery.Fields.FlagField[?]
  ) {

    /** Matches flags equal to `value`. */
    def is(value: Boolean): Expr[T] = Expr.unsafeWrap(java.is(value))

    /** Matches flags not equal to `value`. */
    def isNot(value: Boolean): Expr[T] = Expr.unsafeWrap(java.isNot(value))

    /** Matches flags that are `true`. */
    def isTrue: Expr[T] = Expr.unsafeWrap(java.isTrue())

    /** Matches flags that are `false`. */
    def isFalse: Expr[T] = Expr.unsafeWrap(java.isFalse())
  }

  /** Query field referencing a single related entity of type `R`. */
  final class ToOneRef[T, R] private[scaladsl] (
      private val java: javaquery.Fields.ToOneRef[?, ?]
  ) {
    private def raw: javaquery.Fields.ToOneRef[Any, Any] =
      java.asInstanceOf[javaquery.Fields.ToOneRef[Any, Any]]

    /** Matches entities whose referenced `R` satisfies `predicate`. */
    def is(predicate: Expr[R]): Expr[T] =
      Expr.unsafeWrap(raw.is(Expr.rawJava(predicate)))
  }

  /** Query field referencing zero or more related entities of type `R`. */
  final class ToManyRef[T, R] private[scaladsl] (
      private val java: javaquery.Fields.ToManyRef[?, ?]
  ) {
    private def raw: javaquery.Fields.ToManyRef[Any, Any] =
      java.asInstanceOf[javaquery.Fields.ToManyRef[Any, Any]]

    /** Matches entities where at least one related `R` satisfies `predicate`.
      */
    def any(predicate: Expr[R]): Expr[T] =
      Expr.unsafeWrap(raw.any(Expr.rawJava(predicate)))

    /** Matches entities where every related `R` satisfies `predicate`. */
    def all(predicate: Expr[R]): Expr[T] =
      Expr.unsafeWrap(raw.all(Expr.rawJava(predicate)))

    /** Matches entities where no related `R` satisfies `predicate`. */
    def none(predicate: Expr[R]): Expr[T] =
      Expr.unsafeWrap(raw.none(Expr.rawJava(predicate)))
  }
}
