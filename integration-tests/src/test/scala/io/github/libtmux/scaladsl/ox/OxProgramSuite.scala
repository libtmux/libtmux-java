package io.github.libtmux.scaladsl.ox

import _root_.ox.{fork, forkCancellable, supervised, useCloseableInScope}
import io.github.libtmux.ProgramExit.{Exited, Unavailable}
import io.github.libtmux.ProgramExit.Unavailable.Reason.STATUS_MISSING
import io.github.libtmux.scaladsl.*
import io.github.libtmux.scaladsl.fixture.OwnedTmux
import java.util.concurrent.{CountDownLatch, TimeUnit}
import munit.FunSuite
import scala.concurrent.duration.*
import scala.util.Using

final class OxProgramSuite extends FunSuite {

  test(
    "a supervised program outlives its waiter and leaves a borrowed server alive"
  ) {
    OwnedTmux.use { fixture =>
      Using.resource(Server.open(fixture.config)) { server =>
        val neighbors = server.sessions().map(_.id)
        val spec = Program.Spec(
          "/bin/sh",
          Seq(
            "-c",
            "IFS= read -r answer; printf 'ANSWER=%s\\n' \"$answer\"; exit 7"
          )
        )
        supervised {
          val program = useCloseableInScope(Program.start(server, spec))
          val started = new CountDownLatch(1)
          val wait = forkCancellable {
            started.countDown()
            program.awaitExit(30.seconds)
          }
          assert(
            started.await(5, TimeUnit.SECONDS),
            "the observer did not start"
          )
          wait.cancel()
          val exit = fork { program.awaitExit(5.seconds) }
          program.pane.sendLine("42")
          val observed = exit.join()
          val version = server.version()
          assert(
            observed.equals(new Exited(7)) ||
              (version.toString == "3.4" && observed.equals(
                new Unavailable(STATUS_MISSING)
              )),
            s"tmux $version reported $observed"
          )
          assert(program.pane.capture().contains("ANSWER=42"))
        }
        assertEquals(server.sessions().map(_.id), neighbors)

        val failure = new IllegalStateException("application scope failed")
        val reported = intercept[IllegalStateException] {
          supervised {
            useCloseableInScope(Program.start(server, spec))
            throw failure
          }
        }
        assert(reported eq failure)
        assertEquals(server.sessions().map(_.id), neighbors)
      }
    }
  }
}
