package io.github.libtmux.scaladsl.catseffect

import cats.{Eq, Eval, Hash, Monad, Order, Show, Traverse}
import cats.syntax.all.*
import io.github.libtmux.scaladsl.{
  Delivery,
  Dimensions,
  ExitBehavior,
  OptionKey,
  PaneId,
  PaneSize,
  PaneStart,
  SessionId,
  TmuxVersion,
  WindowId,
  WindowIndex
}
import munit.FunSuite

/** Deterministic Cats Laws checks for `catseffect.Instances`. */
final class InstancesLawsSuite extends FunSuite {

  import Instances.given

  private val deliveries: Vector[Delivery[Int]] = Vector(
    Delivery.Event(0),
    Delivery.Event(3),
    Delivery.Event(-7),
    Delivery.Gap(0L),
    Delivery.Gap(5L)
  )

  test("Monad[Delivery] satisfies identity, associativity, and tailRecM laws") {
    val M = Monad[Delivery]
    val f: Int => Delivery[Int] =
      n => if (n % 2 == 0) Delivery.Event(n + 1) else Delivery.Gap(n.abs.toLong)
    val g: Int => Delivery[String] =
      n => if (n >= 0) Delivery.Event(s"v$n") else Delivery.Gap(9L)

    // Left and right identity
    for (a <- Vector(-3, 0, 1, 2, 7)) {
      assertEquals(M.flatMap(M.pure(a))(f), f(a))
    }
    for (fa <- deliveries) {
      assertEquals(M.flatMap(fa)(M.pure), fa)
      // Associativity
      assertEquals(
        M.flatMap(M.flatMap(fa)(f))(g),
        M.flatMap(fa)(a => M.flatMap(f(a))(g))
      )
      // map/flatMap consistency
      assertEquals(M.map(fa)(_ * 2), M.flatMap(fa)(a => M.pure(a * 2)))
      // ap/flatMap consistency
      val ffs: Vector[Delivery[Int => Int]] =
        Vector(Delivery.Event(_ + 1), Delivery.Gap(4L))
      for (ff <- ffs) {
        assertEquals(M.ap(ff)(fa), M.flatMap(ff)(fn => M.map(fa)(fn)))
      }
    }

    // tailRecM stack safety and gap short-circuiting
    assertEquals(
      M.tailRecM(0)(n =>
        if (n < 5000) Delivery.Event(Left(n + 1)) else Delivery.Event(Right(n))
      ),
      Delivery.Event(5000)
    )
    assertEquals(
      M.tailRecM(0)(n =>
        if (n == 3) Delivery.Gap(7L) else Delivery.Event(Left(n + 1))
      ),
      Delivery.Gap(7L)
    )
  }

  test("Traverse[Delivery] satisfies identity, composition, and fold laws") {
    val T = Traverse[Delivery]
    val f: Int => Option[Int] = n => if (n >= 0) Some(n + 1) else None
    val g: Int => Either[String, String] =
      n => if (n % 2 == 0) Right(s"e$n") else Left(s"odd$n")

    for (fa <- deliveries) {
      // Identity
      assertEquals(T.traverse(fa)(cats.Id(_)), fa)
      // traverse/map consistency
      assertEquals(T.traverse(fa)(a => cats.Id(a + 10)), T.map(fa)(_ + 10))
      // Sequential composition: Option[Either[String, *]]
      val lhs = T.traverse(fa)(a => f(a).map(g)).map(_.sequence)
      val rhs = T.traverse(fa)(f).map(x => T.traverse(x)(g))
      assertEquals(lhs, rhs)
      // foldLeft / foldRight consistency
      val fl = T.foldLeft(fa, Vector.empty[Int])((acc, a) => acc :+ a)
      val fr =
        T.foldRight(fa, Eval.now(Vector.empty[Int]))((a, acc) =>
          acc.map(a +: _)
        ).value
      assertEquals(fl, fr)
      // foldMap consistency
      assertEquals(T.foldMap(fa)(_.toString), fl.map(_.toString).mkString)
    }
  }

  private def checkOrderLaws[A: Order](label: String, xs: Vector[A]): Unit = {
    val O = Order[A]
    for (x <- xs) {
      assertEquals(O.compare(x, x), 0, s"$label reflexivity failed for $x")
      assert(O.eqv(x, x), s"$label eqv reflexivity failed for $x")
    }
    for (x <- xs; y <- xs) {
      val cxy = O.compare(x, y)
      val cyx = O.compare(y, x)
      assertEquals(
        math.signum(cxy),
        -math.signum(cyx),
        s"$label antisymmetry failed for ($x, $y)"
      )
      assertEquals(
        O.eqv(x, y),
        cxy == 0,
        s"$label eqv/compare mismatch for ($x, $y)"
      )
      for (z <- xs) {
        if (cxy <= 0 && O.compare(y, z) <= 0) {
          assert(
            O.compare(x, z) <= 0,
            s"$label transitivity failed for ($x, $y, $z)"
          )
        }
      }
    }
  }

  test("Order[WindowIndex] and Order[TmuxVersion] satisfy total order laws") {
    val indices = Vector(0, 1, 2, 10).map(WindowIndex(_))
    checkOrderLaws("WindowIndex", indices)

    val versions = Vector(
      TmuxVersion(3, 3, "a"),
      TmuxVersion(3, 4, ""),
      TmuxVersion(3, 7, "", true, "rc1"),
      TmuxVersion(3, 7, ""),
      TmuxVersion(3, 8, "")
    )
    checkOrderLaws("TmuxVersion", versions)
    assert(Order[TmuxVersion].lt(TmuxVersion(3, 3, "a"), TmuxVersion(3, 8, "")))
  }

  private def checkHashEqLaws[A: Hash](
      label: String,
      pairs: Vector[(A, A)]
  ): Unit = {
    val H = Hash[A]
    val E = Eq[A]
    for ((a, b) <- pairs) {
      assert(E.eqv(a, a), s"$label eqv reflexivity failed for $a")
      assert(E.eqv(b, b), s"$label eqv reflexivity failed for $b")
      assertEquals(
        E.eqv(a, b),
        E.eqv(b, a),
        s"$label eqv symmetry failed for ($a, $b)"
      )
      if (E.eqv(a, b)) {
        assertEquals(
          H.hash(a),
          H.hash(b),
          s"$label hash consistency failed for ($a, $b)"
        )
      }
    }
  }

  test("Hash and Eq instances satisfy reflexivity, symmetry, and hash laws") {
    checkHashEqLaws(
      "PaneId",
      Vector(PaneId("%1") -> PaneId("%1"), PaneId("%1") -> PaneId("%2"))
    )
    checkHashEqLaws(
      "SessionId",
      Vector(
        SessionId("$1") -> SessionId("$1"),
        SessionId("$1") -> SessionId("$2")
      )
    )
    checkHashEqLaws(
      "WindowId",
      Vector(WindowId("@1") -> WindowId("@1"), WindowId("@1") -> WindowId("@2"))
    )
    checkHashEqLaws(
      "Dimensions",
      Vector(
        Dimensions(80, 24) -> Dimensions(80, 24),
        Dimensions(80, 24) -> Dimensions(100, 30)
      )
    )
    checkHashEqLaws(
      "ExitBehavior",
      Vector(
        ExitBehavior.Close -> ExitBehavior.Close,
        ExitBehavior.Keep(Some("bye")) -> ExitBehavior.Keep(Some("bye"))
      )
    )
    checkHashEqLaws(
      "PaneSize",
      Vector(
        PaneSize.cells(10) -> PaneSize.cells(10),
        PaneSize.percent(50) -> PaneSize.cells(10)
      )
    )
    checkHashEqLaws(
      "PaneStart",
      Vector(
        PaneStart.Shell -> PaneStart.Shell,
        PaneStart.command("cat") -> PaneStart.Empty
      )
    )
    checkHashEqLaws(
      "OptionKey[Boolean]",
      Vector(
        OptionKey.Mouse -> OptionKey.Mouse,
        OptionKey.Mouse -> OptionKey.boolean("other")
      )
    )
    checkHashEqLaws(
      "OptionKey[Int]",
      Vector(
        OptionKey.EscapeTime -> OptionKey.EscapeTime,
        OptionKey.EscapeTime -> OptionKey.int("other-int")
      )
    )
    checkHashEqLaws(
      "Delivery",
      Vector(
        Delivery.Event(1) -> Delivery.Event(1),
        Delivery.Gap(2L) -> Delivery.Event(1)
      )
    )
    checkHashEqLaws(
      "TmuxVersion",
      Vector(
        TmuxVersion(3, 8, "") -> TmuxVersion(3, 8, ""),
        TmuxVersion(3, 4, "") -> TmuxVersion(3, 8, "")
      )
    )
  }

  test("Delivery Eq, Hash, and Show resolve independently") {
    final case class EqOnly(value: Int)
    given Eq[EqOnly] = Eq.by(_.value)
    final case class ShowOnly(value: String)
    given Show[ShowOnly] = Show.show(_.value)
    final case class HashOnly(value: Int)
    given Hash[HashOnly] = Hash.by(_.value)

    assert(
      Eq[Delivery[EqOnly]]
        .eqv(Delivery.Event(EqOnly(1)), Delivery.Event(EqOnly(1)))
    )
    assert(
      !Eq[Delivery[EqOnly]]
        .eqv(Delivery.Event(EqOnly(1)), Delivery.Event(EqOnly(2)))
    )
    assert(Eq[Delivery[EqOnly]].eqv(Delivery.Gap(4L), Delivery.Gap(4L)))
    assert(
      !Eq[Delivery[EqOnly]].eqv(Delivery.Gap(4L), Delivery.Event(EqOnly(4)))
    )

    assertEquals(
      Show[Delivery[ShowOnly]].show(Delivery.Event(ShowOnly("hi"))),
      "Event(hi)"
    )
    assertEquals(Show[Delivery[ShowOnly]].show(Delivery.Gap(3L)), "Gap(3)")

    assertEquals(
      Hash[Delivery[HashOnly]].hash(Delivery.Event(HashOnly(9))),
      Hash[Delivery[HashOnly]].hash(Delivery.Event(HashOnly(9)))
    )
    assert(Hash[Delivery[HashOnly]].eqv(Delivery.Gap(2L), Delivery.Gap(2L)))

    assert(Hash[Delivery[Int]].eqv(Delivery.Event(7), Delivery.Event(7)))
    assertEquals(Show[Delivery[Int]].show(Delivery.Event(7)), "Event(7)")
  }
}
