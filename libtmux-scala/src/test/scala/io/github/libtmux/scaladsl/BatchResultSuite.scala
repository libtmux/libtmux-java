package io.github.libtmux.scaladsl

import io.github.libtmux.batch.{
  BatchResult as JavaBatchResult,
  OperationOutcome as JavaOperationOutcome,
  OperationResult as JavaOperationResult
}
import java.util.List
import munit.FunSuite

/** Exercises the Scala opaque mirrors [[BatchResult]] and [[OperationResult]]
  * over real Java records.
  */
final class BatchResultSuite extends FunSuite {
  test("opaque mirrors retain raw attribution and failure lookup") {
    val rejected = OperationResult.wrap(
      new JavaOperationResult(
        List.of("display-message", "-p", "first"),
        JavaOperationOutcome.FAILED,
        List.of("", "partial", ""),
        List.of("unknown command: later", "")
      )
    )
    val unknown = OperationResult.wrap(
      new JavaOperationResult(
        List.of("display-message", "-p", "later"),
        JavaOperationOutcome.UNKNOWN,
        List.of("after"),
        List.of()
      )
    )
    val result = BatchResult.wrap(
      new JavaBatchResult(List.of(rejected.asJava, unknown.asJava))
    )
    assertEquals(result.operations, Vector(rejected, unknown))
    assertEquals(
      result.operations.head.argv,
      Vector("display-message", "-p", "first")
    )
    assertEquals(result.operations.head.stdout, Vector("", "partial", ""))
    assertEquals(
      result.operations.head.stderr,
      Vector("unknown command: later", "")
    )
    assertEquals(
      result.operations.map(_.outcome),
      Vector(OperationOutcome.Failed, OperationOutcome.Unknown)
    )
    assertEquals(result.failure, Some(rejected))
    assert(!result.succeeded)
    val empty = BatchResult.wrap(new JavaBatchResult(List.of()))
    assert(empty.operations.isEmpty)
    assertEquals(empty.failure, None)
    assert(empty.succeeded)
  }

  test("unapply extracts OperationResult and BatchResult fields") {
    val op = OperationResult.wrap(
      new JavaOperationResult(
        List.of("list-sessions"),
        JavaOperationOutcome.COMPLETE,
        List.of("main"),
        List.of()
      )
    )
    op match {
      case OperationResult(argv, outcome, stdout, stderr) =>
        assertEquals(argv, Vector("list-sessions"))
        assertEquals(outcome, OperationOutcome.Complete)
        assertEquals(stdout, Vector("main"))
        assertEquals(stderr, Vector.empty)
    }
    val batch = BatchResult.wrap(new JavaBatchResult(List.of(op.asJava)))
    batch match {
      case BatchResult(ops, succeeded, failure) =>
        assertEquals(ops, Vector(op))
        assert(succeeded)
        assertEquals(failure, None)
    }
  }
}
