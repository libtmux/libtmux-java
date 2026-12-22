package io.github.libtmux.scaladsl

import cats.effect.IO
import cats.effect.unsafe.implicits.global
import io.github.libtmux.scaladsl.catseffect as catsdsl
import io.github.libtmux.scaladsl.fixture.OwnedTmux
import munit.FunSuite
import scala.util.Using

final class ErgonomicsSuite extends FunSuite {

  test("Specs factories and ServerConfig apply work") {
    OwnedTmux.use { fixture =>
      Using.resource(
        Server.open(
          ServerConfig(
            binary = fixture.config.binary(),
            endpoint = ServerEndpoint.fromJava(fixture.config.endpoint()),
            defaultTimeout =
              ServerConfig.fromJava(fixture.config).defaultTimeout
          )
        )
      ) { server =>
        val session = server.newSession(
          SessionSpec(
            name = Some("erg-spec"),
            firstWindowName = Some("main"),
            command = Seq("/bin/sh"),
            sizing = SessionSizing.Fixed(Dimensions(100, 30))
          )
        )
        assertEquals(session.info.name, "erg-spec")
        val window = session.newWindow(
          WindowSpec(
            name = Some("logs"),
            command = Seq("/bin/sh"),
            detached = true
          )
        )
        assertEquals(window.info.name, "logs")
        val split = window.activePane.get.split(
          SplitSpec(
            direction = SplitDirection.Right,
            size = Some(PaneSize.Percent(40))
          )
        )
        assert(split.info.id != window.activePane.get.info.id)
        val lines = split.capture(
          CaptureSpec(
            from = Some(CaptureStart.Line(0)),
            to = Some(CaptureEnd.Line(2))
          )
        )
        assert(lines.size <= 3)
      }
    }
  }

  test(
    "Direct subsystems and unboxed Scala OptionKey work on direct and Cats"
  ) {
    OwnedTmux.use { fixture =>
      Using.resource(
        Server.open(
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
      ) { server =>
        server.options.set(OptionKey.EscapeTime, 125)
        assertEquals(server.options.get(OptionKey.EscapeTime), Some(125))
        server.options.set(OptionKey.Mouse, true)
        assertEquals(server.options.get(OptionKey.Mouse), Some(true))
        val custom = OptionKey.string("@erg-key")
        server.options.set(custom, "hello")
        assertEquals(server.options.get(custom), Some("hello"))
        // Atomic setIfAbsent must set on a narrower scope even when a parent/server
        // default exists, and return false once set at that scope.
        val session = server.newSession("opt-scope")
        assertEquals(session.options.setIfAbsent(OptionKey.Mouse, false), true)
        assertEquals(session.options.setIfAbsent(OptionKey.Mouse, true), false)
        assertEquals(session.options.get(OptionKey.Mouse), Some(false))
        session.options.unset(OptionKey.Mouse)
        assertEquals(session.options.setIfAbsent(OptionKey.Mouse, true), true)
        assertEquals(session.options.get(OptionKey.Mouse), Some(true))
        // Java OptionKey overload matches get/set/unset symmetry and formats Boolean/Integer.
        val javaSession = server.newSession("opt-java-scope")
        assertEquals(
          javaSession.options.setIfAbsent(
            io.github.libtmux.OptionKey.MOUSE,
            java.lang.Boolean.FALSE
          ),
          true
        )
        assertEquals(
          javaSession.options.setIfAbsent(
            io.github.libtmux.OptionKey.MOUSE,
            java.lang.Boolean.TRUE
          ),
          false
        )
        assertEquals(
          javaSession.options.get(io.github.libtmux.OptionKey.MOUSE),
          Some(java.lang.Boolean.FALSE)
        )
        assertEquals(
          javaSession.options.setIfAbsent(
            io.github.libtmux.OptionKey.HISTORY_LIMIT,
            Integer.valueOf(3000)
          ),
          true
        )
        assertEquals(
          javaSession.options.get(io.github.libtmux.OptionKey.HISTORY_LIMIT),
          Some(Integer.valueOf(3000))
        )
        assertEquals(
          server.run(Seq("display-message", "-p", "seq-ok")).stdout,
          Vector("seq-ok")
        )
        assertEquals(
          server.run("display-message", "-p", "var-ok").stdout,
          Vector("var-ok")
        )
        server.hooks.set("after-new-window", "display-message ok")
        assert(
          server.hooks
            .all()
            .get("after-new-window")
            .exists(_.contains("display-message ok"))
        )
      }
      val catsRead = catsdsl.Server
        .resource[IO](
          ServerConfig(
            binary = fixture.config.binary(),
            endpoint = ServerEndpoint.fromJava(fixture.config.endpoint()),
            defaultTimeout =
              ServerConfig.fromJava(fixture.config).defaultTimeout
          )
        )
        .use { server =>
          for {
            _ <- server.options.set(OptionKey.EscapeTime, 140)
            read <- server.options.get(OptionKey.EscapeTime)
            s <- server.newSession("cats-opt-scope")
            first <- s.options.setIfAbsent(OptionKey.Mouse, false)
            second <- s.options.setIfAbsent(OptionKey.Mouse, true)
            _ <- s.options.unset(OptionKey.Mouse)
            jFirst <- s.options.setIfAbsent(
              io.github.libtmux.OptionKey.MOUSE,
              java.lang.Boolean.TRUE
            )
            jSecond <- s.options.setIfAbsent(
              io.github.libtmux.OptionKey.MOUSE,
              java.lang.Boolean.FALSE
            )
            seqRun <- server.run(Seq("display-message", "-p", "cseq"))
            varRun <- server.run("display-message", "-p", "cvar")
            panes <- server.panes
            matched = panes.matching(catsdsl.Pane.width.atLeast(1))
          } yield (
            read,
            matched.nonEmpty,
            first,
            second,
            jFirst,
            jSecond,
            seqRun.stdout,
            varRun.stdout
          )
        }
        .unsafeRunSync()
      assertEquals(
        catsRead,
        (
          Some(140),
          true,
          true,
          false,
          true,
          false,
          Vector("cseq"),
          Vector("cvar")
        )
      )
    }
  }

  test("TextField.matches(Regex) filters panes by Scala Regex") {
    OwnedTmux.use { fixture =>
      Using.resource(
        Server.open(
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
      ) { server =>
        val session = server.newSession(
          SessionSpec(name = Some("regex-test"), command = Seq("cat"))
        )
        val panes = server.panes(Pane.id.matches("^%[0-9]+$".r))
        assert(panes.nonEmpty)
        assert(panes.matching(Pane.id.matches("^%[0-9]+$".r)).nonEmpty)
        assert(session.windows.nonEmpty)
      }
    }
  }

  test("Delivery extractors provide toOption and kept without casts") {
    val event: Delivery[String] = Delivery.Event("ok")
    val gap: Delivery[String] = Delivery.Gap(3L)
    assertEquals(event.toOption, Some("ok"))
    assertEquals(event.kept, "ok")
    assertEquals(gap.toOption, None)
    val err = intercept[IllegalStateException](gap.kept)
    assert(err.getMessage.contains("3"))
  }

  test("CommandChain.step executes and arrange validates lazily on run") {
    OwnedTmux.use { fixture =>
      Using.resource(
        Server.open(
          io.github.libtmux.scaladsl.ServerConfig.fromJava(fixture.config)
        )
      ) { server =>
        val result = server.chain
          .newWindow("stepped")
          .step("display-message", "-p", "hi-step")
          .run()
        assert(result.succeeded)
        assertEquals(result.operations.last.stdout, Vector("hi-step"))
        val invalid = server.chain.arrange("no-such-layout")
        intercept[IllegalArgumentException](
          invalid.run()
        )
      }
    }
  }
}
