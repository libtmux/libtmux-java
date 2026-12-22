package io.github.libtmux.scaladsl

import io.github.libtmux.exception.TargetGoneException
import io.github.libtmux.scaladsl.fixture.OwnedTmux
import io.github.libtmux.scaladsl.query.*
import munit.FunSuite
import scala.concurrent.duration.*
import scala.util.Using

/** The direct-style flagship scenario: open a server, create a session with a
  * window, split it, send a line and capture, filter with the query DSL and
  * take exactly one, then tear down. Every operation below is a real, generated
  * (or handwritten `WAIT`/`LIFECYCLE`) call against real tmux — nothing here is
  * a stand-in.
  */
final class WalkthroughSuite extends FunSuite {

  test("open, populate, query, and observe cardinality against a real server") {
    OwnedTmux.use { fixture =>
      Using.resource(
        Server.open(
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
      ) { server =>
        val session = server.newSession("build")
        // Session.windows()/Window.panes() are CAPTURED: they answer from the handle's own frozen
        // capture, not a live tmux query, so this collects handles directly rather than re-reading
        // session/logs after mutating past what they were captured with.
        val editorPane = session.windows.head.panes.head
        val logs = session.newWindow("logs")
        val logsPane = logs.panes.head
        val top = logs.split()
        val bottom = logs.split()

        bottom.sendLine("echo hello-from-bottom")
        val outcome = bottom.awaitText("hello-from-bottom", 5.seconds)
        assert(
          outcome == TextOutcome.Appeared ||
            outcome == TextOutcome.PresentAtEntry
        )
        val captured = bottom.capture()
        assert(captured.exists(_.contains("hello-from-bottom")))

        // The query DSL: fields on the companion, symbolic and named operators, .matching as a
        // local filter, exactlyOne for strict cardinality.
        val myPanes = Vector(editorPane, logsPane, top, bottom)
        val onlyBottom = myPanes.matching(Pane.id.is(bottom.info.id.value))
        assertEquals(onlyBottom.exactlyOne, Right(bottom))
        val everyPane =
          myPanes.matching(Pane.active.is(false) || Pane.active.is(true))
        assertEquals(
          everyPane.exactlyOne,
          Left(CardinalityError.MultipleMatches(2))
        )
        assertEquals(
          myPanes.matching(Pane.id.is("%not-a-real-pane")).exactlyOne,
          Left(CardinalityError.NoMatch)
        )

        assertEquals(session.info.name, "build")
        assertEquals(logs.info.name, "logs")
        assertEquals(top.window, logs)
        assert(!editorPane.info.context.equals(logs.info.context))

        session.kill()
        // panes/info are CAPTURED: they answer from the frozen capture, with no tmux I/O, so they
        // survive the session's death. select reaches tmux and finds the window gone.
        intercept[TargetGoneException](logs.select())
      }
      assert(fixture.server.isAlive())
    }
  }

  test(
    "Pane.watchText returns outcome and captured output for both overloads"
  ) {
    OwnedTmux.use { fixture =>
      Using.resource(
        Server.open(
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
      ) { server =>
        val session = server.newSession("watch-text")
        val pane = session.windows.head.panes.head
        pane.sendLine("echo watch-marker-one")
        val first = pane.watchText("watch-marker-one", 5.seconds)
        assert(
          first.outcome == TextOutcome.Appeared ||
            first.outcome == TextOutcome.PresentAtEntry,
          s"unexpected outcome: ${first.outcome}"
        )
        assert(
          first.output.exists(_.contains("watch-marker-one")),
          s"expected marker in output: ${first.output}"
        )

        pane.sendLine("echo watch-marker-two")
        val second = pane.watchText("watch-marker-two", 5.seconds, 25.millis)
        assert(
          second.outcome == TextOutcome.Appeared ||
            second.outcome == TextOutcome.PresentAtEntry,
          s"unexpected outcome: ${second.outcome}"
        )
        assert(
          second.output.exists(_.contains("watch-marker-two")),
          s"expected marker in output: ${second.output}"
        )
      }
    }
  }

  test("Channel exposes name, drain, and awaitReservingCapacity") {
    OwnedTmux.use { fixture =>
      Using.resource(
        Server.open(
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
      ) { server =>
        val ch = server.channel("scala-w25-direct-ch")
        assertEquals(ch.name, "scala-w25-direct-ch")
        // Signal before draining: on tmux 3.3a a timed-out drain leaves a dead
        // waiter queued that absorbs the next signal on the same channel.
        ch.signal()
        assertEquals(ch.drain(), true)
        assertEquals(ch.drain(), false)

        val waitCh = server.channel("scala-w25-direct-wait-ch")
        val ready = new java.util.concurrent.CountDownLatch(1)
        val signaler = new Thread(() => {
          ready.await()
          waitCh.signal()
        })
        signaler.start()
        ready.countDown()
        val woke = waitCh.awaitReservingCapacity(5.seconds)
        signaler.join()
        assertEquals(woke, WakeReason.Signalled)
      }
    }
  }

  test("Pane.runHere executes in an idle POSIX shell at its captured link") {
    OwnedTmux.use { fixture =>
      Using.resource(
        Server.open(
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
      ) { server =>
        val session = server.newSession(
          SessionSpec(name = Some("run-here"), command = Seq("/bin/sh"))
        )
        val pane = session.windows.head.panes.head
        val result = pane.runHere("echo here-ok", 5.seconds)
        assertEquals(result.exitStatus, Some(0))
        assert(
          result.output.exists(_.contains("here-ok")),
          s"unexpected output: ${result.output}"
        )
      }
    }
  }

  test(
    "Server.paneFields preserves Java LinkedHashMap insertion order in VectorMap"
  ) {
    OwnedTmux.use { fixture =>
      Using.resource(
        Server.open(
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
      ) { server =>
        val session = server.newSession("pane-fields-order")
        val initialWindow = session.windows.head
        (1 to 11).foreach { i =>
          val _ = session.newWindow(s"w$i")
        }
        val _ = initialWindow
        val javaKeys = {
          import scala.jdk.CollectionConverters.*
          server.asJava
            .paneFields(java.util.List.of("pane_id"))
            .keySet()
            .asScala
            .toVector
            .map(PaneId.fromJava)
        }
        val scalaKeys = server.paneFields(Seq("pane_id")).keys.toVector
        assert(
          scalaKeys.size >= 12,
          s"expected at least 12 panes, got ${scalaKeys.size}"
        )
        assertEquals(scalaKeys, javaKeys)
      }
    }
  }

  test(
    "Server.run(Seq, timeout) runs a dynamic argv sequence with a deadline"
  ) {
    OwnedTmux.use { fixture =>
      Using.resource(
        Server.open(
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
      ) { server =>
        val _ = server.newSession("run-seq-timeout")
        val result =
          server.run(Seq("list-sessions", "-F", "#{session_name}"), 5.seconds)
        assert(
          result.stdout.contains("run-seq-timeout"),
          s"unexpected stdout: ${result.stdout}"
        )
      }
    }
  }
}
