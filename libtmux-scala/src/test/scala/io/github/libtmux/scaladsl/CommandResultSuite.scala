package io.github.libtmux.scaladsl

import io.github.libtmux.PaneRun as JavaPaneRun
import io.github.libtmux.transport.CommandResult as JavaResult
import java.util.{List, OptionalInt}
import munit.FunSuite

/** Exercises the Scala opaque mirrors [[CommandResult]] and [[PaneRun]] over
  * real Java records.
  */
final class CommandResultSuite extends FunSuite {
  test("opaque mirrors preserve raw failures and output rows") {
    val result = CommandResult.wrap(
      new JavaResult(7, List.of("first", "", ""), List.of("problem", ""))
    )
    assertEquals(result.exitCode, 7)
    assertEquals(result.stdout, Vector("first", "", ""))
    assertEquals(result.stderr, Vector("problem", ""))
    assert(!result.succeeded)
    val run = PaneRun.wrap(
      new JavaPaneRun(
        JavaPaneRun.Outcome.TIMED_OUT,
        OptionalInt.empty(),
        List.of("partial", ""),
        false
      )
    )
    assertEquals(run.outcome, PaneRun.Outcome.TimedOut)
    assertEquals(run.exitStatus, None)
    assertEquals(run.output, Vector("partial", ""))
    assert(!run.exact)
    assert(!run.succeeded)
  }

  test("unapply extracts CommandResult and PaneRun fields") {
    val result = CommandResult.wrap(
      new JavaResult(0, List.of("ok"), List.of())
    )
    result match {
      case CommandResult(exitCode, stdout, stderr) =>
        assertEquals(exitCode, 0)
        assertEquals(stdout, Vector("ok"))
        assertEquals(stderr, Vector.empty)
    }
    val run = PaneRun.wrap(
      new JavaPaneRun(
        JavaPaneRun.Outcome.FINISHED,
        OptionalInt.of(0),
        List.of("done"),
        true
      )
    )
    run match {
      case PaneRun(outcome, exitStatus, output, exact) =>
        assertEquals(outcome, PaneRun.Outcome.Finished)
        assertEquals(exitStatus, Some(0))
        assertEquals(output, Vector("done"))
        assert(exact)
    }
  }
}
