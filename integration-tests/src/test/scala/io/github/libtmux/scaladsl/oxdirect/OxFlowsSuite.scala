package io.github.libtmux.scaladsl.oxdirect

import io.github.libtmux.control.Notification as JavaNotification
import io.github.libtmux.scaladsl.*
import io.github.libtmux.scaladsl.fixture.OwnedTmux
import io.github.libtmux.scaladsl.live.LiveView
import io.github.libtmux.scaladsl.oxdirect.Flows.{failOnGap, values}
import java.util.concurrent.{CountDownLatch, TimeUnit}
import java.util.concurrent.atomic.AtomicReference
import munit.FunSuite
import ox.{fork, supervised}

/** The Ox flows and scoped helpers against a real tmux. */
final class OxFlowsSuite extends FunSuite {

  private def renamedTo(name: String)(event: ControlEvent): Boolean =
    event.notification match {
      case renamed: Notification.SessionRenamed => renamed.name == name
      case _                                    => false
    }

  test(
    "Flows.events and controlInScope deliver control events with failOnGap"
  ) {
    OwnedTmux.use { fixture =>
      assume(
        fixture.supportsControl,
        "managed control requires tmux 3.7+"
      )
      supervised {
        val server = openInScope(
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
        val session = server.newSession("ox-events")
        val control = controlInScope(server, session)
        val listening = new CountDownLatch(1)
        val found = fork {
          Flows
            .events(control, 16)
            .failOnGap
            .tap(_ => listening.countDown())
            .filter(renamedTo("ox-renamed"))
            .take(1)
            .runToList()
        }
        // Flows.events is cold and subscribes on the collector fork, so emit
        // warmup renames until the subscription receives its first event.
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        var n = 0
        while (
          !listening.await(50, TimeUnit.MILLISECONDS) &&
          System.nanoTime() < deadline
        ) {
          n += 1
          session.rename(s"ox-warmup-$n")
        }
        assert(
          listening.getCount == 0L,
          "the events flow never started"
        )
        session.rename("ox-renamed")
        assertEquals(found.join().size, 1)
      }
    }
  }

  test("Flows.output streams pane output and values filters gaps") {
    OwnedTmux.use { fixture =>
      assume(
        fixture.supportsControl,
        "managed control requires tmux 3.7+"
      )
      supervised {
        val server = openInScope(
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
        val session = server.newSession("ox-output")
        val pane = session.windows.head.panes.head
        val control = controlInScope(server, session)
        val obs = outputInScope(control, 32)
        val collected = fork {
          Flows
            .observation(obs)
            .values
            .map(_.data)
            .scan("")((acc, chunk) => (acc + chunk).takeRight(256))
            .filter(_.contains("OX_OUT_OK"))
            .take(1)
            .runToList()
        }
        pane.sendLine("printf '%s_%s\\n' OX_OUT OK")
        assert(collected.join().exists(_.contains("OX_OUT_OK")))
      }
    }
  }

  test(
    "a second collection of one subscription is refused while the first holds it"
  ) {
    OwnedTmux.use { fixture =>
      assume(
        fixture.supportsControl,
        "managed control requires tmux 3.7+"
      )
      supervised {
        val server = openInScope(
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
        val session = server.newSession("ox-claim")
        val control = controlInScope(server, session)
        val subscription = control.asJava.subscribeEvents(16)
        val reading = new CountDownLatch(1)
        val first = fork {
          Flows
            .subscription(subscription)
            .tap(_ => reading.countDown())
            .values
            .filter(event =>
              event.notification() match {
                case renamed: JavaNotification.SessionRenamed =>
                  renamed.name() == "ox-second"
                case _ => false
              }
            )
            .take(1)
            .runToList()
        }
        session.rename("ox-first")
        assert(
          reading.await(10, TimeUnit.SECONDS),
          "the first collection never read"
        )
        intercept[IllegalStateException](
          Flows.subscription(subscription).take(1).runToList()
        )
        session.rename("ox-second")
        assertEquals(first.join().size, 1)
      }
    }
  }

  test(
    "liveViewInScope and Flows.liveView start from the current view and see changes"
  ) {
    OwnedTmux.use { fixture =>
      assume(
        fixture.supportsControl,
        "managed control requires tmux 3.7+"
      )
      supervised {
        val server = openInScope(
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
        val session = server.newSession("ox-live")
        val live = liveViewInScope(session)
        val initial = live.current
        val windows = initial.snapshot.windows.size
        val first = new AtomicReference[LiveView.View]()
        val started = new CountDownLatch(1)
        val grown = fork {
          Flows
            .liveView(live)
            .tap { view =>
              first.compareAndSet(null, view)
              started.countDown()
            }
            .filter(_.snapshot.windows.size == windows + 1)
            .take(1)
            .runToList()
        }
        assert(
          started.await(10, TimeUnit.SECONDS),
          "the flow emitted nothing"
        )
        session.newWindow("second")
        val after = grown.join().head
        assertEquals(
          first.get().epoch,
          initial.epoch,
          "the flow did not start from the current view"
        )
        assert(
          after.epoch > first.get().epoch,
          "the change did not arrive as a newer view"
        )
      }
    }
  }

  test("startInScope owns and reaps a private tmux server") {
    val launch = ServerLaunch(
      binary = sys.props.getOrElse("libtmux.tmux", "tmux"),
      root = java.nio.file.Path.of("/tmp/libtmux-java-test")
    )
    val escaped = supervised {
      val server = startInScope(launch)
      assert(server.isAlive())
      server
    }
    intercept[io.github.libtmux.exception.ServerClosedException](
      escaped.isAlive()
    )
  }

  test(
    "eventsInScope and Flows.observation stream wrapped events and reject overlapping reads"
  ) {
    OwnedTmux.use { fixture =>
      assume(
        fixture.supportsControl,
        "managed control requires tmux 3.7+"
      )
      supervised {
        val server = openInScope(
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
        val session = server.newSession("ox-obs")
        val control = controlInScope(server, session)
        val obs = eventsInScope(control, 16)
        val reading = new CountDownLatch(1)
        val first = fork {
          Flows
            .observation(obs)
            .tap(_ => reading.countDown())
            .values
            .filter(renamedTo("ox-obs-done"))
            .take(1)
            .runToList()
        }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        var n = 0
        while (
          !reading.await(50, TimeUnit.MILLISECONDS) &&
          System.nanoTime() < deadline
        ) {
          n += 1
          session.rename(s"ox-obs-warmup-$n")
        }
        assert(reading.getCount == 0L, "observation flow never started")
        val err = intercept[IllegalStateException](
          Flows.observation(obs).take(1).runToList()
        )
        assert(err.getMessage.contains("active consumer"), err.getMessage)
        session.rename("ox-obs-done")
        assertEquals(first.join().size, 1)
      }
    }
  }

  test("Flows.output streams cold pane output on real tmux") {
    OwnedTmux.use { fixture =>
      assume(
        fixture.supportsControl,
        "managed control requires tmux 3.7+"
      )
      supervised {
        val server = openInScope(
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
        val session = server.newSession("ox-cold-output")
        val pane = session.windows.head.panes.head
        val control = controlInScope(server, session)
        val seen = new CountDownLatch(1)
        val collected = fork {
          val items = Flows
            .output(control, 32)
            .values
            .map(_.data)
            .scan("")((acc, chunk) => (acc + chunk).takeRight(256))
            .filter(_.contains("OX_COLD_OK"))
            .take(1)
            .runToList()
          seen.countDown()
          items
        }
        val sender = fork {
          val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
          while (
            !seen.await(50, TimeUnit.MILLISECONDS) &&
            System.nanoTime() < deadline
          ) {
            pane.sendLine("printf '%s_%s\\n' OX_COLD OK")
          }
        }
        assert(collected.join().exists(_.contains("OX_COLD_OK")))
        sender.join()
      }
    }
  }

  test(
    "Flows.liveViewAfter skips initialEpoch and emits strictly newer views"
  ) {
    OwnedTmux.use { fixture =>
      assume(
        fixture.supportsControl,
        "managed control requires tmux 3.7+"
      )
      supervised {
        val server = openInScope(
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
        val session = server.newSession("ox-live-after")
        val live = liveViewInScope(session)
        val initial = live.current
        val newer = fork {
          Flows
            .liveViewAfter(live, initial.epoch)
            .take(1)
            .runToList()
        }
        session.newWindow("after-window")
        val after = newer.join().head
        assert(
          after.epoch > initial.epoch,
          s"expected epoch > ${initial.epoch}, got ${after.epoch}"
        )
      }
    }
  }

  test("adoptInScope wraps a Java server and closes it on scope exit") {
    val launch = ServerLaunch(
      binary = sys.props.getOrElse("libtmux.tmux", "tmux"),
      root = java.nio.file.Path.of("/tmp/libtmux-java-test")
    )
    val javaServer = Server.start(launch).asJava
    val escaped = supervised {
      val server = adoptInScope(javaServer)
      assert(server.isAlive())
      server
    }
    intercept[io.github.libtmux.exception.ServerClosedException](
      escaped.isAlive()
    )
  }

  test(
    "controlUnfencedInScope and controlInScope run commands and close on exit"
  ) {
    import scala.concurrent.duration.*
    OwnedTmux.use { fixture =>
      assume(
        fixture.supportsControl,
        "managed control requires tmux 3.7+"
      )
      val config =
        io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
      val (unfenced, timed, directControl) = supervised {
        val server = openInScope(config)
        val session = server.newSession("ox-control-helpers")
        val u = controlUnfencedInScope(config, session.id)
        val t = controlInScope(server, session, 15.seconds)
        val d = controlInScope(session)
        assert(u.send("display-message", "-p", "ok").succeeded)
        assert(t.send("display-message", "-p", "ok").succeeded)
        assert(d.send("display-message", "-p", "ok").succeeded)
        (u, t, d)
      }
      assert(!unfenced.isAlive, "controlUnfencedInScope must close on exit")
      assert(!timed.isAlive, "controlInScope(server, ...) must close on exit")
      assert(!directControl.isAlive, "controlInScope(session) must close")
    }
  }
}
