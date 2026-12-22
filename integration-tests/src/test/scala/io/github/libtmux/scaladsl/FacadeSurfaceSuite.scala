package io.github.libtmux.scaladsl

import io.github.libtmux.scaladsl.fixture.FacadeSurfaceScan
import munit.FunSuite

final class FacadeSurfaceSuite extends FunSuite {

  test(
    "direct-style and Cats companions expose no raw Java collections or Optionals"
  ) {
    val leaked = FacadeSurfaceScan.leaks
    assertEquals(
      leaked,
      Nil,
      s"raw Java types leaked:\n${leaked.mkString("\n")}"
    )
  }

  test("Cats Server and LiveView match direct-style entry points") {
    val direct =
      FacadeSurfaceScan.memberNames("io.github.libtmux.scaladsl.Server").toSet
    val cats = FacadeSurfaceScan
      .memberNames("io.github.libtmux.scaladsl.catseffect.Server")
      .toSet
    val requiredDirect =
      Set("borrow", "adopt", "within", "control", "open", "start")
    val requiredCats =
      Set("borrow", "adopt", "within", "control", "resource", "start")
    val missingDirect = requiredDirect -- direct
    val missingCats = requiredCats -- cats
    assertEquals(
      missingDirect,
      Set.empty[String],
      s"direct Server missing: $missingDirect"
    )
    assertEquals(
      missingCats,
      Set.empty[String],
      s"cats Server missing: $missingCats"
    )
    val sharedCustomOps = Set("control", "within", "batch", "chain", "channel")
    assertEquals(sharedCustomOps -- direct, Set.empty[String])
    assertEquals(sharedCustomOps -- cats, Set.empty[String])
  }

  test("direct and Cats Pane and Channel expose complete WAIT surface") {
    val requiredPaneWaits =
      Set("awaitText", "watchText", "run", "runHere", "await")
    val directPane =
      FacadeSurfaceScan.memberNames("io.github.libtmux.scaladsl.Pane").toSet
    val catsPane = FacadeSurfaceScan
      .memberNames("io.github.libtmux.scaladsl.catseffect.Pane")
      .toSet
    assertEquals(
      requiredPaneWaits -- directPane,
      Set.empty[String],
      s"direct Pane missing: ${requiredPaneWaits -- directPane}"
    )
    assertEquals(
      requiredPaneWaits -- catsPane,
      Set.empty[String],
      s"cats Pane missing: ${requiredPaneWaits -- catsPane}"
    )

    val directChannel =
      FacadeSurfaceScan.memberNames("io.github.libtmux.scaladsl.Channel").toSet
    val requiredDirectChannel =
      Set("name", "signal", "await", "awaitReservingCapacity", "drain")
    assertEquals(
      requiredDirectChannel -- directChannel,
      Set.empty[String],
      s"direct Channel missing: ${requiredDirectChannel -- directChannel}"
    )

    val catsChannel = FacadeSurfaceScan
      .classMemberNames("io.github.libtmux.scaladsl.catseffect.Channel")
      .toSet
    val requiredCatsChannel = Set("name", "signal", "await", "drain")
    assertEquals(
      requiredCatsChannel -- catsChannel,
      Set.empty[String],
      s"cats Channel missing: ${requiredCatsChannel -- catsChannel}"
    )
  }

  test(
    "catseffect and oxdirect re-export every direct top-level and query name"
  ) {
    val directNames =
      FacadeSurfaceScan.packagePublicNames("io.github.libtmux.scaladsl").toSet
    val catsNames = FacadeSurfaceScan
      .packagePublicNames("io.github.libtmux.scaladsl.catseffect")
      .toSet
    val oxNames = FacadeSurfaceScan
      .packagePublicNames("io.github.libtmux.scaladsl.oxdirect")
      .toSet
    val queryNames =
      Set("CardinalityError", "Expr", "QueryTarget", "atMostOne", "exactlyOne")

    assert(
      directNames.size >= 70,
      s"unexpectedly few direct names: ${directNames.size}"
    )
    assertEquals(
      directNames -- catsNames,
      Set.empty[String],
      s"catseffect missing direct names: ${(directNames -- catsNames).toList.sorted}"
    )
    assertEquals(
      directNames -- oxNames,
      Set.empty[String],
      s"oxdirect missing direct names: ${(directNames -- oxNames).toList.sorted}"
    )
    assertEquals(
      queryNames -- catsNames,
      Set.empty[String],
      s"catseffect missing query names: ${(queryNames -- catsNames).toList.sorted}"
    )
    assertEquals(
      queryNames -- oxNames,
      Set.empty[String],
      s"oxdirect missing query names: ${(queryNames -- oxNames).toList.sorted}"
    )
  }
}
