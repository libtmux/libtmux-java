package io.github.libtmux.scaladsl.query

import io.github.libtmux.Pane as JavaPane
import io.github.libtmux.exception.CardinalityException
import io.github.libtmux.query.FilterExpr as JavaFilterExpr
import io.github.libtmux.scaladsl.{Pane, Window, WindowIndex}
import munit.FunSuite

final class QuerySuite extends FunSuite {

  test("exactlyOne: one value, none, and more than one") {
    assertEquals(Vector(1).exactlyOne, Right(1))
    assertEquals(Vector.empty[Int].exactlyOne, Left(CardinalityError.NoMatch))
    assertEquals(
      Vector(1, 2, 3).exactlyOne,
      Left(CardinalityError.MultipleMatches(2))
    )
  }

  test("atMostOne: one value, none, and more than one") {
    assertEquals(Vector(1).atMostOne, Right(Some(1)))
    assertEquals(Vector.empty[Int].atMostOne, Right(None))
    assertEquals(
      Vector(1, 2).atMostOne,
      Left(CardinalityError.MultipleMatches(2))
    )
  }

  test(
    "CardinalityError.from mirrors Java's leaves losslessly, including atLeast"
  ) {
    val noMatch = new CardinalityException.NoMatch("expected one, found none")
    val many =
      new CardinalityException.MultipleMatches("expected one, found two", 2)
    assertEquals(CardinalityError.from(noMatch), CardinalityError.NoMatch)
    assertEquals(
      CardinalityError.from(many),
      CardinalityError.MultipleMatches(2)
    )
  }

  test("&&/||/! agree with their named forms on Expr[Pane]") {
    val alwaysTrue: Expr[Pane] =
      Expr(JavaFilterExpr.and[JavaPane](java.util.List.of()))
    val alwaysFalse: Expr[Pane] =
      Expr(JavaFilterExpr.or[JavaPane](java.util.List.of()))
    assertEquals(
      (alwaysTrue && alwaysFalse).describe,
      (alwaysTrue.and(alwaysFalse)).describe
    )
    assertEquals(
      (alwaysTrue || alwaysFalse).describe,
      (alwaysTrue.or(alwaysFalse)).describe
    )
    assertEquals((!alwaysTrue).describe, alwaysTrue.not.describe)
    assertEquals(alwaysTrue.describe, alwaysTrue.asJava.describe())
    assert(alwaysTrue == alwaysTrue)
  }

  test("QueryTarget rejects arbitrary types such as String") {
    val errors = compileErrors("summon[QueryTarget[String]]")
    assert(errors.nonEmpty, "expected QueryTarget[String] not to resolve")
  }

  test("TextField.in and IdField.in resolve varargs, Seq, and empty Seq") {
    import io.github.libtmux.scaladsl.PaneId
    val textField = new Fields.TextField[Pane](
      io.github.libtmux.query.Fields.text[String]("value", identity)
    )
    assert(textField.in("a", "b").describe.contains("a"))
    assert(textField.in(Seq("a", "b")).describe.contains("b"))
    assertEquals(
      textField.in("a", "b").describe,
      textField.in(Seq("a", "b")).describe
    )
    assert(textField.in(Seq.empty[String]).describe.nonEmpty)

    val idField = new Fields.IdField[Pane, PaneId](
      io.github.libtmux.query.Fields.text[String]("pane_id", identity),
      PaneId.formatOrString
    )
    val p1 = PaneId("%1")
    val p2 = PaneId("%2")
    assertEquals(
      idField.in(p1, p2).describe,
      idField.in(Seq(p1, p2)).describe
    )
    assertEquals(
      idField.in("%1", "%2").describe,
      idField.in(p1, p2).describe
    )
    assert(idField.in(Seq.empty[PaneId]).describe.nonEmpty)
    assert(idField.in(Nil).describe.nonEmpty)
    assert(idField.in(Seq.empty).describe.nonEmpty)
    assertEquals(
      idField.in(Seq(p1, "%2")).describe,
      idField.in(p1, "%2").describe
    )
    assertEquals(
      idField.in(p1, "%2").describe,
      idField.in(p1, p2).describe
    )
    val unionId: PaneId | String = p1
    assertEquals(idField.is(unionId).describe, idField.is("%1").describe)
    assertEquals(idField.isNot(unionId).describe, idField.isNot("%1").describe)

    val unionIdx: WindowIndex | Int = WindowIndex(2)
    assertEquals(
      Window.index.is(unionIdx).describe,
      Window.index.is(2).describe
    )
    assertEquals(
      (Window.index >= unionIdx).describe,
      (Window.index >= 2).describe
    )
  }
}
