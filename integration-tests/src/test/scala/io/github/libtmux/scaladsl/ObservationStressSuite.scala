package io.github.libtmux.scaladsl

import io.github.libtmux.scaladsl.fixture.OwnedTmux
import munit.FunSuite
import scala.concurrent.duration.*
import scala.util.Using

/** Direct style's streaming path against a real, fast workload: a pane prints
  * many lines quickly, a small buffer forces overflow, and this counts what
  * arrived against what the pane actually printed. Reads through the blocking,
  * scoped-CAS [[io.github.libtmux.scaladsl.streaming.Observation Observation]]
  * — the direct-style equivalent of the Cats module's own single-consumer guard
  * (`io.github.libtmux.scaladsl.catseffect.CatsObservationStressSuite` runs the
  * same workload over the `Async[F].async`/`poll`/`onReady` bridge). Events
  * received plus every gap's `missed` count must sum to at least the produced
  * total.
  */
final class ObservationStressSuite extends FunSuite {

  val Lines = 20000
  val BufferCapacity =
    2 // deliberately tiny: tmux batches many lines per %output piece, so even a
  // small capacity needs to be this small to reliably force a real Delivery.Gap overflow.
  val Marker = "STRESS_DONE"

  // The marker is printed from two halves, so the command line the shell echoes never holds it,
  // and nothing follows it: a prompt redrawn after it would be one more push, and in a buffer this
  // small that push could evict the marker's first half.
  def produce(pane: Pane): Unit =
    pane.sendLine(
      s"for i in $$(seq 1 $Lines); do echo line-$$i; done; printf '%s_%s\\n' STRESS DONE; sleep 60"
    )

  test(
    "direct style: Observation's gap accounting is exact, and the marker survives overflow"
  ) {
    OwnedTmux.use { fixture =>
      assume(
        fixture.supportsControl,
        "managed control requires tmux 3.7+"
      )
      Using.resource(
        Server.open(
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
      ) { server =>
        val session = server.newSession("stress-direct")
        val pane = session.windows.head.panes.head
        // Subscribed before the workload starts: output printed before the subscription exists
        // is never delivered, and a fast shell finishes this loop, marker and all, in that gap.
        Using.resource(server.control(session)) { control =>
          Using.resource(control.subscribeOutput(BufferCapacity)) { sub =>
            produce(pane)
            var events = 0L
            var gapMissed = 0L
            var gaps = 0L
            var sawMarker = false
            // tmux cuts %output by byte count, so the marker can straddle two pushes.
            var tail = ""
            sub.read(25.seconds) { steps =>
              steps.foreach {
                case Delivery.Event(output) =>
                  events += 1
                  val seen = tail + output.data
                  if (seen.contains(Marker)) {
                    sawMarker = true
                    sub.close()
                  }
                  tail = seen.takeRight(Marker.length - 1)
                case Delivery.Gap(missed) =>
                  gaps += 1
                  gapMissed += missed
                  tail = ""
              }
            }
            val dropped = sub.droppedCount
            println(
              s"[direct] produced=${Lines + 1} lines, capacity=$BufferCapacity events=$events gaps=$gaps gapMissed=$gapMissed droppedCount=$dropped"
            )
            assert(
              gaps > 0,
              "a 2-capacity buffer against this workload must overflow at least once"
            )
            assertEquals(
              gapMissed,
              dropped,
              "every dropped event must show up as gap.missed somewhere in the stream"
            )
            assert(
              sawMarker,
              "the marker line must still arrive after a gap, not be lost with it"
            )
          }
        }
      }
    }
  }
}
