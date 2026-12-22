package io.github.libtmux.scaladsl.oxdirect

import io.github.libtmux.control.{ControlClient, PaneOutput}
import io.github.libtmux.scaladsl.streaming.FakeControlEvents
import munit.FunSuite

final class FlowsSuite extends FunSuite {

  private def withFakeEvents(body: ControlClient => Unit): Unit =
    FakeControlEvents.withFakeEvents("libtmux-scala-ox-flows")(body)

  private def withRepeatedFakeEvents(body: ControlClient => Unit): Unit =
    FakeControlEvents.withFakeEvents(
      "libtmux-scala-ox-flows",
      repeatEvents = true
    )(body)

  private def pingUntilDone[A](client: ControlClient)(run: => A): A = {
    import ox.{fork, supervised}
    import java.util.concurrent.TimeUnit
    import java.util.concurrent.atomic.AtomicBoolean
    supervised {
      val done = new AtomicBoolean(false)
      val f = fork {
        try run
        finally done.set(true)
      }
      val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
      while (!done.get() && System.nanoTime() < deadline) {
        client.send("ping")
        if (!done.get())
          java.util.concurrent.locks.LockSupport.parkNanos(
            TimeUnit.MILLISECONDS.toNanos(20)
          )
      }
      f.join()
    }
  }

  private def data(delivery: Delivery[PaneOutput]): String = delivery match {
    case Delivery.Event(output) => output.data()
    case Delivery.Gap(missed)   =>
      throw new AssertionError("unexpected gap: " + missed)
  }

  // Compiled, never called: wildcard import of scaladsl must NOT shadow root `ox`.
  def noOxShadowing(): Unit = {
    import io.github.libtmux.scaladsl.*
    import ox.supervised
    val _: PaneId = supervised(PaneId("%0"))
    ()
  }

  test("Flows.subscription emits deliveries and closes on early take") {
    withFakeEvents { client =>
      val sub = client.subscribeOutput(8)
      try {
        client.send("ping")
        val first = Flows.subscription(sub).take(1).runToList()
        assertEquals(first.map(data), List("one"))
        // Collection ended early; the underlying subscription must be closed.
        assertEquals(
          sub.termination().map(_.reason()),
          java.util.Optional.of(
            io.github.libtmux.control.EventSubscription.EndReason.CLOSED
          )
        )
      } finally sub.close()
    }
  }

  test("Flows.subscription rejects a second collection") {
    withFakeEvents { client =>
      val sub = client.subscribeOutput(8)
      try {
        client.send("ping")
        val first = Flows.subscription(sub).take(1).runToList()
        assertEquals(first.map(data), List("one"))
        intercept[IllegalStateException] {
          Flows.subscription(sub).take(1).runToList()
        }
      } finally sub.close()
    }
  }

  test("values drops gaps and failOnGap throws on the first gap") {
    import ox.flow.Flow
    val mixed = Flow.fromIterable(
      List(
        Delivery.Event("first"),
        Delivery.Gap(3L),
        Delivery.Event("second")
      )
    )
    assertEquals(mixed.values.runToList(), List("first", "second"))
    val err = intercept[ObservationGapException](mixed.failOnGap.runToList())
    assertEquals(err.missed, 3L)
    assert(err.getMessage.contains("3"), err.getMessage)
  }

  test("Flows.output is cold, repeatable, and exposes IArray bytes") {
    import io.github.libtmux.scaladsl.ControlClient as ScalaControl
    withRepeatedFakeEvents { client =>
      val control = ScalaControl.wrap(client)
      val flow = Flows.output(control, 8)
      // An uncollected second Flow must NOT register a competing subscription
      // or break the first Flow's collection.
      val unused = Flows.output(control, 8)
      val received = pingUntilDone(client)(flow.take(1).runToList())
      assertEquals(received.size, 1)
      received.head match {
        case Delivery.Event(out) =>
          assert(
            out.data == "one" || out.data == "two",
            s"unexpected output data: ${out.data}"
          )
          val text = new String(
            Array.tabulate(out.bytes.length)(i => out.bytes(i)),
            "UTF-8"
          )
          assertEquals(text, out.data)
        case Delivery.Gap(n) =>
          fail(s"unexpected gap: $n")
      }
      // Collecting the same Flow value a second time opens a fresh subscription
      // (whereas an eager subscription was closed by the first run and throws).
      val second = pingUntilDone(client)(flow.take(1).runToList())
      assertEquals(second.size, 1)
      // Collecting the previously uncollected Flow also starts cleanly.
      val third = pingUntilDone(client)(unused.take(1).runToList())
      assertEquals(third.size, 1)
    }
  }

  test("Flows.output and outputInScope honor maxBytes overload") {
    import io.github.libtmux.scaladsl.ControlClient as ScalaControl
    import ox.supervised
    withRepeatedFakeEvents { client =>
      val control = ScalaControl.wrap(client)
      val flow = Flows.output(control, 8, 4096L)
      val received = pingUntilDone(client)(flow.values.take(1).runToList())
      assertEquals(received.map(_.data), List("one"))
      val obs = supervised {
        val scoped = outputInScope(control, 8, 4096L)
        client.send("ping")
        val items = Flows.observation(scoped).values.take(1).runToList()
        assertEquals(items.map(_.data), List("one"))
        scoped
      }
      assert(
        obs.isClosed,
        "outputInScope(control, capacity, maxBytes) must close"
      )
    }
  }

  test("cancelling a collecting fork closes the underlying subscription") {
    import ox.{forkCancellable, supervised}
    withFakeEvents { client =>
      val sub = client.subscribeOutput(8)
      try {
        client.send("ping")
        supervised {
          val started = new java.util.concurrent.CountDownLatch(1)
          val reader = forkCancellable {
            Flows
              .subscription(sub)
              .tap(_ => started.countDown())
              .runDrain()
          }
          assert(
            started.await(5, java.util.concurrent.TimeUnit.SECONDS),
            "flow never emitted the first event"
          )
          val _ = reader.cancel()
        }
        assert(
          sub.isClosed(),
          "cancelling the fork must close the subscription"
        )
      } finally sub.close()
    }
  }

  test("Flows.observation emits wrapped events and rejects overlapping reads") {
    import io.github.libtmux.scaladsl.ControlClient as ScalaControl
    import ox.supervised
    withFakeEvents { client =>
      val control = ScalaControl.wrap(client)
      val obs = supervised {
        val scoped = outputInScope(control, 8)
        val events = eventsInScope(control, 8)
        client.send("ping")
        val first = Flows.observation(scoped).values.take(1).runToList()
        assertEquals(first.map(_.data), List("one"))
        assert(scoped.isClosed)
        assert(!events.isClosed)
        import scala.concurrent.duration.*
        val err = events.read(5.seconds) { _ =>
          intercept[IllegalStateException] {
            val _ = Flows.observation(events).take(1).runToList()
          }
        }
        assert(err.getMessage.contains("active consumer"), err.getMessage)
        events
      }
      assert(obs.isClosed, "eventsInScope must close on scope exit")
    }
  }

  test("Flows.observation drains a prefetched delivery left by read hasNext") {
    import io.github.libtmux.scaladsl.ControlClient as ScalaControl
    import scala.concurrent.duration.*
    withFakeEvents { client =>
      val control = ScalaControl.wrap(client)
      val obs = control.subscribeOutput(8)
      try {
        client.send("ping")
        val hadNext = obs.read(5.seconds)(_.hasNext)
        assert(hadNext, "expected read hasNext to prefetch 'one'")
        val received = Flows.observation(obs).values.take(2).runToList()
        assertEquals(received.map(_.data), List("one", "two"))
      } finally obs.close()
    }
  }

  test(
    "Flows.observation closes subscription on early exit after read hasNext"
  ) {
    import io.github.libtmux.scaladsl.ControlClient as ScalaControl
    import scala.concurrent.duration.*
    withFakeEvents { client =>
      val control = ScalaControl.wrap(client)
      val obs = control.subscribeOutput(8)
      try {
        client.send("ping")
        val hadNext = obs.read(5.seconds)(_.hasNext)
        assert(hadNext, "expected read hasNext to prefetch 'one'")
        val received = Flows.observation(obs).values.take(1).runToList()
        assertEquals(received.map(_.data), List("one"))
        assert(
          obs.isClosed,
          "early exit after prefetched delivery must close the observation"
        )
      } finally obs.close()
    }
  }

  test("acquireStream keeps primary failure when close also throws") {
    val primary = new RuntimeException("stream failed")
    val closeErr = new RuntimeException("close failed")
    val thrown = intercept[RuntimeException] {
      Flows.acquireStream(
        () => throw primary,
        () => throw closeErr
      )
    }
    assertEquals(thrown.getMessage, "stream failed")
    assertEquals(thrown.getSuppressed.toList, List(closeErr))
  }

  test("Flows.events emits Scala ControlEvent with Notification enum") {
    import io.github.libtmux.scaladsl.{
      ControlClient as ScalaControl,
      Notification,
      SessionId
    }
    FakeControlEvents.withFakeEvents(
      "libtmux-scala-ox-events",
      emitEvent = true,
      repeatEvents = true
    ) { client =>
      val control = ScalaControl.wrap(client)
      val received = pingUntilDone(client)(
        Flows.events(control, 8).take(1).runToList()
      )
      assertEquals(received.size, 1)
      received.head match {
        case Delivery.Event(ev) =>
          assertEquals(
            ev.notification,
            Notification.SessionRenamed(SessionId("$0"), "fake-renamed")
          )
        case Delivery.Gap(n) =>
          fail(s"unexpected gap: $n")
      }
    }
  }

  test("Flow.decodeUtf8 handles split UTF-8, gaps, EOF flush, and reuse") {
    import io.github.libtmux.control.PaneOutput as JavaPaneOutput
    import io.github.libtmux.scaladsl.{PaneId, PaneOutput}
    import java.nio.ByteBuffer
    import java.nio.charset.StandardCharsets
    import ox.flow.Flow

    val pid = PaneId("%1")
    def chunk(bytes: Array[Byte]): Delivery[PaneOutput] =
      Delivery.Event(
        PaneOutput.fromJava(
          new JavaPaneOutput(pid.asJava, "", ByteBuffer.wrap(bytes))
        )
      )
    val euro = Array[Byte](0xe2.toByte, 0x82.toByte, 0xac.toByte)
    val ok = "ok".getBytes(StandardCharsets.UTF_8)

    val flow: Flow[Delivery[PaneOutput]] = Flow.fromIterable(
      Vector(
        chunk(euro.take(2)),
        chunk(euro.drop(2)),
        chunk(euro.take(1)),
        Delivery.Gap(3L),
        chunk(ok),
        chunk(euro.take(1))
      )
    )
    val expected = List(
      Delivery.Event((pid, "€")),
      Delivery.Gap(3L),
      Delivery.Event((pid, "ok")),
      Delivery.Event((pid, "\\xe2"))
    )
    assertEquals(flow.decodeUtf8().runToList(), expected)
    // Re-collecting the same Flow must use a fresh decoder.
    assertEquals(flow.decodeUtf8().runToList(), expected)

    // Validation is lazy: constructing the flow must not throw.
    val invalid = flow.decodeUtf8(0)
    intercept[IllegalArgumentException] {
      val _ = invalid.runToList()
    }
  }

  test(
    "runWithClose preserves primary failure with close error suppressed and propagates lone close error"
  ) {
    val primary = new RuntimeException("body failed")
    val closeErr = new RuntimeException("close failed")
    val thrown = intercept[RuntimeException] {
      Flows.runWithClose(throw primary)(throw closeErr)
    }
    assert(thrown eq primary)
    assertEquals(thrown.getSuppressed.toList, List(closeErr))

    val loneClose = intercept[RuntimeException] {
      Flows.runWithClose("ok")(throw closeErr)
    }
    assert(loneClose eq closeErr)
  }
}
