package io.github.libtmux.scaladsl.catseffect

import cats.syntax.all.*
import io.github.libtmux.exception.ControlEndedException
import cats.effect.{Deferred, IO, Resource}
import cats.effect.unsafe.implicits.global
import io.github.libtmux.ServerConfig
import io.github.libtmux.SessionId
import io.github.libtmux.transport.ControlCarrier
import java.time.Duration
import java.util.OptionalLong
import io.github.libtmux.control.{
  ControlClient as JavaControlClient,
  EventSubscription,
  PaneOutput,
  TestSubscriptions
}
import io.github.libtmux.scaladsl.Delivery
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.atomic.AtomicBoolean
import munit.FunSuite
import scala.concurrent.duration.*

final class ObservationSuite extends FunSuite {
  test("values drops gaps and failOnGap raises ObservationGapException") {
    val mixed = fs2.Stream[IO, Delivery[String]](
      Delivery.Event("first"),
      Delivery.Gap(2L),
      Delivery.Event("second")
    )
    assertEquals(
      mixed.values.compile.toList.unsafeRunSync(),
      List("first", "second")
    )
    val failure = intercept[ObservationGapException] {
      mixed.failOnGap.compile.toList.unsafeRunSync()
    }
    assertEquals(failure.missed, 2L)
    assertEquals(failure.getMessage, "observation dropped 2 event(s)")
    val clean = fs2.Stream[IO, Delivery[String]](
      Delivery.Event("only")
    )
    assertEquals(clean.failOnGap.compile.toList.unsafeRunSync(), List("only"))
  }

  test("failOnGap preserves chunk boundaries before raising on a gap") {
    val chunked = fs2.Stream.chunk[IO, Delivery[String]](
      fs2.Chunk(
        Delivery.Event("a"),
        Delivery.Event("b"),
        Delivery.Gap(5L),
        Delivery.Event("c")
      )
    )
    val seen = new java.util.concurrent.atomic.AtomicReference[
      List[List[String]]
    ](Nil)
    val err = intercept[ObservationGapException] {
      chunked.failOnGap.chunks
        .evalTap(c => IO(seen.updateAndGet(acc => acc :+ c.toList)))
        .compile
        .drain
        .unsafeRunSync()
    }
    assertEquals(err.missed, 5L)
    assertEquals(seen.get(), List(List("a", "b")))
  }

  test("obs.values and obs.failOnGap delegate to stream helpers") {
    val sub = TestSubscriptions.finished()
    val ran = Observation
      .mapped[IO, String, String](sub, new AtomicBoolean(false), identity)
      .use(obs =>
        (
          obs.values.compile.toList,
          obs.failOnGap.compile.toList,
          obs.droppedBytes,
          obs.retainedBytes
        ).tupled
      )
      .unsafeRunSync()
    assertEquals(ran, (Nil, Nil, 0L, 0L))
  }

  test("pull yields a trailing buffered delivery seen only after isClosed") {
    val calls = new java.util.concurrent.atomic.AtomicInteger(0)
    val sub = TestSubscriptions.finished()
    val pollOne: () => Option[Delivery[String]] = () => {
      calls.incrementAndGet() match {
        case 1 => None
        case 2 => Some(Delivery.Event("trailing"))
        case _ => None
      }
    }
    val obs =
      new Observation[IO, String](sub, new AtomicBoolean(false), pollOne)
    val received = obs.values.compile.toList.unsafeRunSync()
    assertEquals(received, List("trailing"))
  }

  test("UnknownCause exposes EndReason without stale wording") {
    import io.github.libtmux.scaladsl.EndReason
    val failure = new Observation.UnknownCause(EndReason.ControlExit)
    assertEquals(failure.reason, EndReason.ControlExit)
    assert(failure.getMessage.contains("ControlExit"))
    assert(!failure.getMessage.contains("Java exposes no cause"))
  }

  test("termination is empty while open and records close reason") {
    val directory = Files.createTempDirectory("libtmux-observation-term")
    val fake = directory.resolve("tmux")
    Files.writeString(
      fake,
      "#!/bin/sh\n" + ObservationSuite.prelude + """printf '%%begin 100 1 0\n%%end 100 1 0\n'
        |read_request
        |answer
        |sleep 1
        |""".stripMargin
    )
    Files.setPosixFilePermissions(
      fake,
      PosixFilePermissions.fromString("rwx------")
    )
    val config = ServerConfig.builder().binary(fake.toString).build()
    val program = ObservationSuite
      .attached(config)
      .use { control =>
        control.subscribeOutput(4).allocated.flatMap { case (obs, release) =>
          for {
            openTerm <- obs.termination
            _ <- release
            closedTerm <- obs.termination
          } yield (openTerm, closedTerm)
        }
      }
    val (openTerm, closedTerm) =
      try program.timeout(3.seconds).unsafeRunSync()
      finally {
        Files.deleteIfExists(fake)
        Files.deleteIfExists(directory)
      }
    assertEquals(openTerm, None)
    assertEquals(
      closedTerm.map(_.reason),
      Some(io.github.libtmux.scaladsl.EndReason.Closed)
    )
  }

  test("output maxBytes overload forwards byte limit to Java subscription") {
    val directory = Files.createTempDirectory("libtmux-observation-maxbytes")
    val fake = directory.resolve("tmux")
    Files.writeString(
      fake,
      "#!/bin/sh\n" + ObservationSuite.prelude + """printf '%%begin 100 1 0\n%%end 100 1 0\n'
        |read_request
        |answer
        |read_request
        |printf '%%output %%1 hello\n'
        |printf '%%output %%1 world\n'
        |answer
        |sleep 1
        |""".stripMargin
    )
    Files.setPosixFilePermissions(
      fake,
      PosixFilePermissions.fromString("rwx------")
    )
    val config = ServerConfig.builder().binary(fake.toString).build()
    val program = ObservationSuite
      .attached(config)
      .use { control =>
        control.subscribeOutput(8, 1L).use { obs =>
          for {
            _ <- control.send(Seq("ping")).timeout(1.second)
            steps <- obs.stream.take(1).compile.toList.timeout(1.second)
          } yield steps
        }
      }
    val steps =
      try program.timeout(3.seconds).unsafeRunSync()
      finally {
        Files.deleteIfExists(fake)
        Files.deleteIfExists(directory)
      }
    assert(
      steps.exists(_.isInstanceOf[Delivery.Gap[?]]),
      s"expected Delivery.Gap when maxBytes=1L: $steps"
    )
    assertEquals(steps.count(_.isInstanceOf[Delivery.Event[?]]), 0)
  }

  test("pull fails with UnknownCause on cause-less non-closed EndReason") {
    for (
      (javaReason, scalaReason) <- List(
        (
          EventSubscription.EndReason.UNKNOWN,
          io.github.libtmux.scaladsl.EndReason.Unknown
        ),
        (
          EventSubscription.EndReason.CONTROL_EXIT,
          io.github.libtmux.scaladsl.EndReason.ControlExit
        )
      )
    ) {
      val subscription = TestSubscriptions.endedWithoutCause(javaReason)
      val ran = Observation
        .mapped[IO, String, String](
          subscription,
          new AtomicBoolean(false),
          identity
        )
        .use(_.stream.compile.drain)
        .attempt
        .unsafeRunSync()
      ran match {
        case Left(failure: Observation.UnknownCause) =>
          assertEquals(failure.reason, scalaReason)
        case other =>
          fail(s"expected UnknownCause($scalaReason), got $other")
      }
    }
    val completed = Observation
      .mapped[IO, String, String](
        TestSubscriptions.finished(),
        new AtomicBoolean(false),
        identity
      )
      .use(_.stream.compile.drain)
      .attempt
      .unsafeRunSync()
    assertEquals(completed, Right(()))
    val closed = Observation
      .mapped[IO, String, String](
        TestSubscriptions.closed(),
        new AtomicBoolean(false),
        identity
      )
      .use(_.stream.compile.drain)
      .attempt
      .unsafeRunSync()
    assertEquals(closed, Right(()))
  }

  test("a stream fails when the client ended the subscription") {
    val directory = Files.createTempDirectory("libtmux-observation")
    val fake = directory.resolve("tmux")
    Files.writeString(
      fake,
      "#!/bin/sh\n" + ObservationSuite.prelude + """printf '%%begin 100 1 0\n%%end 100 1 0\n'
        |read_request
        |answer
        |sleep 0.4
        |""".stripMargin
    )
    Files.setPosixFilePermissions(
      fake,
      PosixFilePermissions.fromString("rwx------")
    )
    val config = ServerConfig.builder().binary(fake.toString).build()
    val program = ObservationSuite
      .attached(config)
      .use(control => control.subscribeOutput(1).use(_.stream.compile.drain))
    val ran =
      try program.timeout(3.seconds).attempt.unsafeRunSync()
      finally {
        Files.deleteIfExists(fake)
        Files.deleteIfExists(directory)
      }
    assert(ran.left.exists(_.isInstanceOf[ControlEndedException]), ran)
  }

  test(
    "canceling a stream blocked on the next event returns promptly and closes the subscription"
  ) {
    val directory = Files.createTempDirectory("libtmux-observation-cancel")
    val fake = directory.resolve("tmux")
    Files.writeString(
      fake,
      "#!/bin/sh\n" + ObservationSuite.prelude +
        // One event answers the "is the pipeline alive" question, then the fake
        // goes silent for far longer than this test runs: the next read has
        // nothing to consume until this test cancels it.
        """printf '%%begin 100 1 0\n%%end 100 1 0\n'
          |read_request
          |answer
          |read_request
          |printf '%%output %%1 hi\n'
          |answer
          |sleep 30
          |""".stripMargin
    )
    Files.setPosixFilePermissions(
      fake,
      PosixFilePermissions.fromString("rwx------")
    )
    val config = ServerConfig.builder().binary(fake.toString).build()
    val client = ObservationSuite.client(config)
    val subscription = client.subscribeOutput(1)
    val program = Observation
      .mapped[IO, PaneOutput, PaneOutput](
        subscription,
        new AtomicBoolean(false),
        identity
      )
      .use { observation =>
        for {
          // A ping that only the fake answers after writing the one event proves
          // the subscription existed before that event was offered, so nothing
          // was lost to the registration race.
          firstSeen <- Deferred[IO, Unit]
          fiber <- observation.stream
            .evalTap(_ => firstSeen.complete(()).void)
            .compile
            .drain
            .start
          _ <- IO.blocking(client.send("ping")).timeout(1.second)
          _ <- firstSeen.get.timeout(1.second)
          // The one event is read; the fake sends no more. A second `next()`
          // call has nowhere to return from except this test's cancellation.
          stillBlocked <- IO
            .race(fiber.join, IO.sleep(300.millis))
            .map(_.isRight)
          _ <- IO(assert(stillBlocked, "expected the read to still be blocked"))
          outcome <- (fiber.cancel *> fiber.join).timeout(500.millis)
          _ <- IO(assert(outcome.isCanceled, outcome.toString))
        } yield ()
      }
    val ran =
      try program.timeout(3.seconds).attempt.unsafeRunSync()
      finally {
        client.close()
        Files.deleteIfExists(fake)
        Files.deleteIfExists(directory)
      }
    assert(ran.isRight, ran)
    assert(
      subscription.isClosed(),
      "expected resource release to close the subscription"
    )
  }

  test("a watch reports liveness and a normalized target") {
    val directory = Files.createTempDirectory("libtmux-watch")
    val fake = directory.resolve("tmux")
    val seen = directory.resolve("seen")
    Files.writeString(
      fake,
      "#!/bin/sh\n" + ObservationSuite.prelude + """dir=$(CDPATH= cd -- "$(dirname "$0")" && pwd)
        |printf '%%begin 100 1 0\n%%end 100 1 0\n'
        |read_request
        |answer
        |i=0
        |while read_request; do
        |  printf '%s\n' "$request" >> "$dir/seen"
        |  answer
        |  i=$((i + 1))
        |  if [ "$i" -ge 3 ]; then
        |    exit 0
        |  fi
        |done
        |""".stripMargin
    )
    Files.setPosixFilePermissions(
      fake,
      PosixFilePermissions.fromString("rwx------")
    )
    val config = ServerConfig.builder().binary(fake.toString).build()
    val program =
      ObservationSuite.attached(config).use { control =>
        for {
          alive <- control.isAlive
          watched <- control.watch("cmd", "%1", "#{pane_current_command}")
          session <- control.watch("sess", "not-a-pane", "#{session_name}")
          stopped <- control.unwatch("cmd")
          ended <- ObservationSuite.pollUntil(
            control.isAlive.map(!_),
            limit = 2.seconds
          )
          _ <- IO {
            assert(alive)
            assert(watched.succeeded)
            assert(session.succeeded)
            assert(stopped.succeeded)
            assert(ended)
          }
        } yield ()
      }
    val lines =
      try {
        program.timeout(5.seconds).unsafeRunSync()
        Files.readString(seen).linesIterator.toVector
      } finally {
        Files.deleteIfExists(fake)
        Files.deleteIfExists(seen)
        Files.deleteIfExists(directory)
      }
    assert(lines.exists(_.contains("cmd:%1:#{pane_current_command}")))
    assert(lines.exists(_.contains("sess::#{session_name}")))
    assert(
      lines.exists(line => line.contains("'-B'") && line.endsWith("'cmd'"))
    )
  }

  test("stderr stays bounded") {
    val directory = Files.createTempDirectory("libtmux-stderr")
    val fake = directory.resolve("tmux")
    Files.writeString(
      fake,
      "#!/bin/sh\n" + ObservationSuite.prelude + """printf 'boom\n' >&2
        |dd if=/dev/zero bs=5000 count=1 2>/dev/null | tr '\0' x >&2
        |printf '%%begin 100 1 0\n%%end 100 1 0\n'
        |read_request
        |answer
        |sleep 1
        |""".stripMargin
    )
    Files.setPosixFilePermissions(
      fake,
      PosixFilePermissions.fromString("rwx------")
    )
    val config = ServerConfig.builder().binary(fake.toString).build()
    val program =
      ObservationSuite.attached(config).use { control =>
        for {
          cut <- ObservationSuite.pollUntil(
            control.standardErrorTruncated,
            limit = 2.seconds
          )
          text <- control.standardError
          _ <- IO {
            assert(text.startsWith("boom"))
            assert(text.length <= 4096)
            assert(cut)
          }
        } yield ()
      }
    try program.timeout(5.seconds).unsafeRunSync()
    finally {
      Files.deleteIfExists(fake)
      Files.deleteIfExists(directory)
    }
  }

  test(
    "isAlive, standardError, and standardErrorTruncated skip Execution permits"
  ) {
    val directory = Files.createTempDirectory("libtmux-nonblock-status")
    val fake = directory.resolve("tmux")
    val entered = directory.resolve("entered")
    Files.writeString(
      fake,
      "#!/bin/sh\n" + ObservationSuite.prelude + """dir=$(CDPATH= cd -- "$(dirname "$0")" && pwd)
        |printf '%%begin 100 1 0\n%%end 100 1 0\n'
        |read_request
        |answer
        |printf 'ready\n' > "$dir/entered"
        |sleep 5
        |""".stripMargin
    )
    Files.setPosixFilePermissions(
      fake,
      PosixFilePermissions.fromString("rwx------")
    )
    val config = ServerConfig.builder().binary(fake.toString).build()
    val closedRef =
      try {
        ObservationSuite
          .attached(config, maxConcurrentCalls = 1)
          .use { control =>
            for {
              blocked <- control
                .send(Vector("list-sessions"), 4.seconds)
                .attempt
                .start
              seen <- ObservationSuite.pollUntil(
                IO(Files.exists(entered)),
                limit = 2.seconds
              )
              _ <- IO(assert(seen, "fake tmux did not enter blocked request"))
              alive <- control.isAlive.timeout(500.millis)
              err <- control.standardError.timeout(500.millis)
              cut <- control.standardErrorTruncated.timeout(500.millis)
              _ <- IO {
                assert(alive)
                assert(err.isEmpty)
                assert(!cut)
              }
              _ <- blocked.cancel
              _ <- blocked.join.void
            } yield control
          }
          .timeout(5.seconds)
          .unsafeRunSync()
      } finally {
        Files.deleteIfExists(entered)
        Files.deleteIfExists(fake)
        Files.deleteIfExists(directory)
      }
    assertEquals(closedRef.isAlive.unsafeRunSync(), false)
    val _ = closedRef.standardError.unsafeRunSync()
    val _ = closedRef.standardErrorTruncated.unsafeRunSync()
    val afterClose = closedRef.send("list-sessions").attempt.unsafeRunSync()
    assert(
      afterClose.left.exists(
        _.isInstanceOf[io.github.libtmux.exception.ServerClosedException]
      ),
      s"expected ServerClosedException on send after close, got $afterClose"
    )
  }

  test("Stream.decodeUtf8 handles split UTF-8, gaps, EOF flush, and reuse") {
    import fs2.{Pure, Stream}
    import io.github.libtmux.control.PaneOutput as JavaPaneOutput
    import io.github.libtmux.scaladsl.{Delivery, PaneId, PaneOutput}
    import java.nio.ByteBuffer
    import java.nio.charset.StandardCharsets

    val pid = PaneId("%1")
    def chunk(bytes: Array[Byte]): Delivery[PaneOutput] =
      Delivery.Event(
        PaneOutput.fromJava(
          new JavaPaneOutput(pid.asJava, "", ByteBuffer.wrap(bytes))
        )
      )
    val euro = Array[Byte](0xe2.toByte, 0x82.toByte, 0xac.toByte)
    val ok = "ok".getBytes(StandardCharsets.UTF_8)

    val stream: Stream[Pure, Delivery[PaneOutput]] = Stream.emits(
      Vector(
        chunk(euro.take(2)),
        chunk(euro.drop(2)),
        chunk(euro.take(1)),
        Delivery.Gap(3L),
        chunk(ok),
        chunk(euro.take(1))
      )
    )
    val expected = Vector(
      Delivery.Event((pid, "€")),
      Delivery.Gap(3L),
      Delivery.Event((pid, "ok")),
      Delivery.Event((pid, "\\xe2"))
    )
    assertEquals(stream.decodeUtf8().toVector, expected)
    // Re-evaluating the same Stream must use a fresh decoder.
    assertEquals(stream.decodeUtf8().toVector, expected)

    // Validation is lazy: constructing the stream must not throw.
    val invalid = stream.decodeUtf8(0)
    intercept[IllegalArgumentException] {
      val _ = invalid.toVector
    }
    val effectFailure = invalid.covary[IO].compile.drain.attempt.unsafeRunSync()
    assert(
      effectFailure.left.exists(_.isInstanceOf[IllegalArgumentException]),
      s"expected IllegalArgumentException on evaluation, got $effectFailure"
    )
  }

  test("obs.decodeUtf8 delegates directly on Observation[IO, PaneOutput]") {
    import io.github.libtmux.scaladsl.{PaneId, PaneOutput as ScalaPaneOutput}
    import java.nio.ByteBuffer
    import java.util.concurrent.atomic.AtomicInteger

    val pid = PaneId("%2")
    val euro = Array[Byte](0xe2.toByte, 0x82.toByte, 0xac.toByte)
    val items = Vector(
      Delivery.Event(
        ScalaPaneOutput.fromJava(
          new PaneOutput(pid.asJava, "", ByteBuffer.wrap(euro.take(2)))
        )
      ),
      Delivery.Event(
        ScalaPaneOutput.fromJava(
          new PaneOutput(pid.asJava, "", ByteBuffer.wrap(euro.drop(2)))
        )
      )
    )
    val idx = new AtomicInteger(0)
    val obs = new Observation[IO, ScalaPaneOutput](
      TestSubscriptions.finished(),
      new AtomicBoolean(false),
      () => {
        val i = idx.getAndIncrement()
        if (i < items.size) Some(items(i)) else None
      }
    )
    val decoded = obs.decodeUtf8().compile.toVector.unsafeRunSync()
    assertEquals(decoded, Vector(Delivery.Event((pid, "€"))))
    val invalid = obs.decodeUtf8(0)
    val failure = invalid.compile.drain.attempt.unsafeRunSync()
    assert(
      failure.left.exists(_.isInstanceOf[IllegalArgumentException]),
      s"expected IllegalArgumentException on evaluation, got $failure"
    )
  }
}

object ObservationSuite {

  private[catseffect] def pollUntil(
      predicate: IO[Boolean],
      limit: FiniteDuration,
      step: FiniteDuration = 10.millis
  ): IO[Boolean] = {
    def loop(remaining: FiniteDuration): IO[Boolean] =
      predicate.flatMap {
        case true                          => IO.pure(true)
        case false if remaining <= 0.milli => IO.pure(false)
        case false                         =>
          IO.sleep(step) >> loop(remaining - step)
      }
    loop(limit)
  }

  // Protocol fixtures qualify their model realm; native pinning is tested against real sockets.
  def client(config: ServerConfig): JavaControlClient = {
    val carrier = new ControlCarrier {
      override def start(command: java.util.List[String]): Process =
        new ProcessBuilder(command).start()
      override def pinSocket(
          socket: String,
          budget: Duration
      ): ControlCarrier.PinnedSocket =
        new ControlCarrier.PinnedSocket {
          override def socketPath(): String = "/fake-control-pin"
          override def close(): Unit = ()
        }
    }
    JavaControlClient.attach(
      carrier,
      config,
      new SessionId("$0"),
      4242L,
      OptionalLong.of(10L),
      "3.7c",
      Duration.ofSeconds(30)
    )
  }

  def attached(
      config: ServerConfig,
      maxConcurrentCalls: Int = 4
  ): Resource[IO, ControlClient[IO]] =
    for {
      closed <- Resource.eval(IO(new AtomicBoolean(false)))
      underlying <- Resource.make(IO.interruptible(client(config)))(client =>
        IO.interruptible(client.close())
      )
      execution <- Execution.resource[IO](maxConcurrentCalls)
      control <- Resource.make(
        IO(new ControlClient[IO](underlying, closed, execution))
      )(_.markClosed)
    } yield control

  /** What every fake starts with. tmux follows each request line with a marker
    * line, a `display-message -p` of a token, and a reply ends with the
    * marker's block: `read_request` reads a request and its marker, and
    * `answer` writes a reply block, flagged as this client's command, then the
    * marker's block.
    */
  val prelude: String =
    """|for argument in "$@"; do
       |  case "$argument" in
       |    libtmux-version-*'#{version}')
       |      printf 'unknown command: %s3.7c\n' "${argument%'#{version}'}" >&2; exit 1;;
       |  esac
       |  case "$argument" in
       |    libtmux-identity-*)
       |      printf 'unknown command: %s3.7c,4242,10,/fake-control\n' "${argument%%'#{version}'*}" >&2; exit 1;;
       |  esac
       |done
       |read_request() {
       |  while IFS= read -r request && IFS= read -r marker; do
       |    return 0
       |  done
       |  return 1
       |}
       |answer() {
       |  printf '%%begin 1 1 1\n'
       |  for line in "$@"; do printf '%s\n' "$line"; done
       |  printf '%%end 1 1 1\n'
       |  token=${marker##*"' '"}
       |  printf '%%begin 1 2 1\n%s\n%%end 1 2 1\n' "${token%"'"}"
       |}
       |""".stripMargin
}
