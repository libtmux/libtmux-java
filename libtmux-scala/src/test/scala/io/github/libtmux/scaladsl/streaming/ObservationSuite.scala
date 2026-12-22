package io.github.libtmux.scaladsl.streaming

import io.github.libtmux.control.{ControlClient, PaneOutput}
import io.github.libtmux.scaladsl.Delivery
import munit.FunSuite
import scala.concurrent.duration.*

final class ObservationSuite extends FunSuite {

  private def withFakeEvents(body: ControlClient => Unit): Unit =
    FakeControlEvents.withFakeEvents("libtmux-scala-obs")(body)

  private def data(delivery: Delivery[PaneOutput]): String = delivery match {
    case Delivery.Event(output) => output.data()
    case Delivery.Gap(missed)   =>
      throw new AssertionError("unexpected gap: " + missed)
  }

  test("an escaped iterator cannot consume events after read returns") {
    withFakeEvents { client =>
      val observation = Observation(client.subscribeOutput(8))
      try {
        client.send("ping")
        val escaped = observation.read(2.seconds)(identity)
        intercept[IllegalStateException] {
          escaped.hasNext
        }
        val first = observation.read(2.seconds)(_.take(1).toList)
        assertEquals(first.map(data), List("one"))
      } finally observation.close()
    }
  }

  test(
    "stopping a read early preserves the next event for the following read"
  ) {
    withFakeEvents { client =>
      val observation = Observation(client.subscribeOutput(8))
      try {
        client.send("ping")
        val first = observation.read(2.seconds)(_.take(1).toList)
        assertEquals(first.map(data), List("one"))
        // Even calling hasNext without next must not lose the second event.
        val peeked = observation.read(2.seconds)(_.hasNext)
        assert(peeked)
        val second = observation.read(2.seconds)(_.take(1).toList)
        assertEquals(second.map(data), List("two"))
      } finally observation.close()
    }
  }

  test("close discards a prefetched delivery") {
    withFakeEvents { client =>
      val observation = Observation(client.subscribeOutput(8))
      try {
        client.send("ping")
        assert(observation.read(2.seconds)(_.hasNext))
        observation.close()
        assertEquals(
          observation.read(2.seconds)(_.take(1).toList),
          Nil
        )
      } finally observation.close()
    }
  }

  test("in-read close after hasNext still yields the promised element") {
    withFakeEvents { client =>
      val observation = Observation(client.subscribeOutput(8))
      try {
        client.send("ping")
        val item = observation.read(2.seconds) { it =>
          assert(it.hasNext)
          observation.close()
          it.next()
        }
        assertEquals(data(item), "one")
      } finally observation.close()
    }
  }

  test("poll timeout ends read without closing the subscription") {
    withFakeEvents { client =>
      val observation = Observation(client.subscribeOutput(8))
      try {
        assertEquals(
          observation.read(50.millis)(_.toList),
          Nil
        )
        assert(!observation.isClosed)
        assertEquals(observation.droppedBytes, 0L)
        assertEquals(observation.retainedBytes, 0L)
        assertEquals(observation.termination, None)
        observation.close()
        assert(observation.isClosed)
        assertEquals(
          observation.termination.map(_.reason),
          Some(io.github.libtmux.scaladsl.EndReason.Closed)
        )
      } finally observation.close()
    }
  }

  test(
    "forEachStep skips a prefetched delivery after close()"
  ) {
    withFakeEvents { client =>
      val observation = Observation(client.subscribeOutput(8))
      try {
        client.send("ping")
        assert(observation.read(2.seconds)(_.hasNext))
        observation.close()
        val seen =
          scala.collection.mutable.ListBuffer.empty[Delivery[PaneOutput]]
        observation.forEachStep(item => seen += item)
        assertEquals(seen.toList, Nil)
      } finally observation.close()
    }
  }

  test(
    "forEachStep skips a delivery prefetched during a read that closes itself"
  ) {
    withFakeEvents { client =>
      val observation = Observation(client.subscribeOutput(8))
      try {
        client.send("ping")
        observation.read(2.seconds) { it =>
          assert(it.hasNext)
          observation.close()
        }
        val seen =
          scala.collection.mutable.ListBuffer.empty[Delivery[PaneOutput]]
        observation.forEachStep(item => seen += item)
        assertEquals(seen.toList, Nil)
      } finally observation.close()
    }
  }

  test(
    "forEachStep leaves observation open when raw stream is already claimed"
  ) {
    withFakeEvents { client =>
      val sub = client.subscribeOutput(8)
      val observation = Observation(sub)
      val external = sub.stream()
      try {
        client.send("ping")
        intercept[IllegalStateException] {
          observation.forEachStep(_ => ())
        }
        assert(!observation.isClosed)
        val first = external.findFirst().orElseThrow()
        assertEquals(data(Delivery.wrap(first)), "one")
      } finally {
        external.close()
        observation.close()
      }
    }
  }

  test("Delivery.toOption and getOrElse handle Event and Gap lazily") {
    val event: Delivery[String] = Delivery.Event("ok")
    val gap: Delivery[String] = Delivery.Gap(3L)
    assertEquals(event.toOption, Some("ok"))
    assertEquals(gap.toOption, None)
    assertEquals(
      event.getOrElse(throw new AssertionError("must stay lazy")),
      "ok"
    )
    assertEquals(gap.getOrElse("fallback"), "fallback")
  }

  test("forEachStep clears reading even if raw stream close throws") {
    withFakeEvents { client =>
      val sub = client.subscribeOutput(8)
      val observation = Observation.withRawStream(
        sub,
        () => throw new RuntimeException("close boom")
      )
      try {
        val thrown = intercept[RuntimeException] {
          observation.forEachStep(_ => ())
        }
        assertEquals(thrown.getMessage, "close boom")
        assert(observation.isClosed)
        // Must not throw IllegalStateException("already has an active consumer").
        observation.forEachStep(_ => ())
      } finally observation.close()
    }
  }

  test("forEachStep attaches secondary close() failure as suppressed") {
    withFakeEvents { client =>
      val sub = client.subscribeOutput(8)
      val rawErr = new RuntimeException("raw close boom")
      val subErr = new RuntimeException("sub close boom")
      val observation = Observation.withRawStream(
        sub,
        () => throw rawErr,
        () => {
          sub.close()
          throw subErr
        }
      )
      val thrown = intercept[RuntimeException] {
        observation.forEachStep(_ => ())
      }
      assert(thrown eq rawErr)
      assertEquals(thrown.getSuppressed.toList, List(subErr))
      assert(observation.isClosed)
      // Reading guard must still be cleared.
      observation.forEachStep(_ => ())
    }
  }

  test(
    "Iterator decodeUtf8, values, and failOnGap handle split UTF-8, gaps, and EOF"
  ) {
    import io.github.libtmux.scaladsl.{
      ObservationGapException,
      PaneId,
      PaneOutput as ScalaPaneOutput
    }
    import java.nio.ByteBuffer
    import java.nio.charset.StandardCharsets

    val pid = PaneId("%1")
    def chunk(bytes: Array[Byte]): Delivery[ScalaPaneOutput] =
      Delivery.Event(
        ScalaPaneOutput.fromJava(
          new PaneOutput(pid.asJava, "", ByteBuffer.wrap(bytes))
        )
      )
    val euro = Array[Byte](0xe2.toByte, 0x82.toByte, 0xac.toByte)
    val ok = "ok".getBytes(StandardCharsets.UTF_8)

    val steps = Vector(
      chunk(euro.take(2)),
      chunk(euro.drop(2)),
      chunk(euro.take(1)),
      Delivery.Gap(3L),
      chunk(ok),
      chunk(euro.take(1))
    )
    assertEquals(
      steps.iterator.decodeUtf8().toVector,
      Vector(
        Delivery.Event((pid, "€")),
        Delivery.Gap(3L),
        Delivery.Event((pid, "ok")),
        Delivery.Event((pid, "\\xe2"))
      )
    )
    assertEquals(
      steps.iterator.decodeUtf8().values.toVector,
      Vector((pid, "€"), (pid, "ok"), (pid, "\\xe2"))
    )
    val gapErr = intercept[ObservationGapException] {
      steps.iterator.decodeUtf8().failOnGap.toVector
    }
    assertEquals(gapErr.missed, 3L)
    intercept[IllegalArgumentException] {
      val _ = steps.iterator.decodeUtf8(0)
    }
  }

  test("Observation.asJava returns underlying EventSubscription") {
    withFakeEvents { client =>
      val sub = client.subscribeOutput(8)
      val obs = Observation(sub)
      try assert(obs.asJava eq sub)
      finally obs.close()
    }
  }

  test("forEachStep preserves emission failure with close errors suppressed") {
    withFakeEvents { client =>
      val sub = client.subscribeOutput(8)
      val emitErr = new RuntimeException("emit boom")
      val rawErr = new RuntimeException("raw close boom")
      val subErr = new RuntimeException("sub close boom")
      val obs = Observation.withRawStream(
        sub,
        () => throw rawErr,
        () => {
          sub.close()
          throw subErr
        },
        _ => throw emitErr
      )
      val thrown = intercept[RuntimeException] {
        obs.forEachStep(_ => ())
      }
      assert(thrown eq emitErr)
      assertEquals(thrown.getSuppressed.toList, List(rawErr, subErr))
      assert(obs.isClosed)
      // Reading guard must still be cleared.
      obs.forEachStep(_ => ())
    }
  }
}
