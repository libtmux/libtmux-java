package io.github.libtmux.scaladsl.catseffect

import cats.effect.IO
import cats.effect.unsafe.implicits.global
import io.github.libtmux.scaladsl.{Delivery, PaneOutput}
import io.github.libtmux.scaladsl.fixture.OwnedTmux
import munit.FunSuite
import java.util.concurrent.atomic.AtomicLong

/** The Cats module's streaming path against the same real, fast workload
  * `io.github.libtmux.scaladsl.ObservationStressSuite` runs for direct style: a
  * pane prints many lines quickly, a small buffer forces overflow. This reads
  * through `Async[F].async` over `poll()`/`onReady()` (`Observation.stream`) —
  * no dedicated blocking pool, no thread parked per subscription — and counts
  * events plus every gap's `missed` against what the pane actually printed.
  */
final class CatsObservationStressSuite extends FunSuite {

  val Lines = 20000
  val BufferCapacity =
    2 // deliberately tiny: tmux batches many lines per %output piece, so even a
  // small capacity needs to be this small to reliably force a real Delivery.Gap overflow.
  val Marker = "STRESS_DONE"

  def produce(pane: io.github.libtmux.Pane): Unit =
    pane.sendLine(
      s"for i in $$(seq 1 $Lines); do echo line-$$i; done; printf '%s_%s\\n' STRESS DONE; sleep 60"
    )

  test(
    "Cats: the poll/onReady fs2 bridge's gap accounting is exact, the marker survives overflow"
  ) {
    OwnedTmux.use { fixture =>
      assume(
        fixture.supportsControl,
        "managed control requires tmux 3.7+"
      )
      val events = new AtomicLong(0)
      val gaps = new AtomicLong(0)
      val gapMissed = new AtomicLong(0)
      val tail = new java.util.concurrent.atomic.AtomicReference("")
      var dropped = 0L
      val program = Server
        .resource[IO](
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
        .use { server =>
          for {
            session <- server.newSession("stress-cats")
            // Session.windows/Window.panes are CAPTURED: pure, not wrapped in F.
            window = session.windows.head
            pane = window.panes.head
            // The workload starts inside the subscription, never before it: see the direct-style suite.
            _ <- ControlClient.attach(session).use { control =>
              control.subscribeOutput(BufferCapacity).use { obs =>
                IO(produce(pane.underlying.asJava)) *> obs.stream
                  .evalMap { step =>
                    IO {
                      step match {
                        case Delivery.Event(output) =>
                          events.incrementAndGet()
                          // The marker can straddle two pushes; see the direct-style suite.
                          val seen = tail.get() + output.data
                          tail.set(seen.takeRight(Marker.length - 1))
                          seen.contains(Marker)
                        case Delivery.Gap(missed) =>
                          gaps.incrementAndGet()
                          gapMissed.addAndGet(missed)
                          tail.set("")
                          false
                      }
                    }
                  }
                  .takeThrough(done => !done)
                  .compile
                  .drain *> obs.droppedCount.map(d => dropped = d)
              }
            }
          } yield ()
        }
      program.unsafeRunSync()
      println(
        s"[cats] produced=${Lines + 1} lines, capacity=$BufferCapacity events=${events.get()} gaps=${gaps.get()} gapMissed=${gapMissed.get()} droppedCount=$dropped"
      )
      assert(
        gaps.get() > 0,
        "a 2-capacity buffer against this workload must overflow at least once"
      )
      assertEquals(
        gapMissed.get(),
        dropped,
        "every dropped event must show up as gap.missed somewhere in the stream"
      )
    }
  }
}
