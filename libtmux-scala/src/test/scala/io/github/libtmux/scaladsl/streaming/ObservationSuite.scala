package io.github.libtmux.scaladsl.streaming

import io.github.libtmux.ServerConfig
import io.github.libtmux.SessionId
import io.github.libtmux.control.{
  ControlClient,
  Delivery,
  EventSubscription,
  PaneOutput
}
import io.github.libtmux.transport.ControlCarrier
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.time.Duration
import java.util.OptionalLong
import munit.FunSuite

final class ObservationSuite extends FunSuite {

  private def withFakeEvents(body: ControlClient => Unit): Unit = {
    val directory = Files.createTempDirectory("libtmux-scala-obs")
    val fake = directory.resolve("tmux")
    val script =
      """|#!/bin/sh
         |for argument in "$@"; do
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
         |  printf '%%begin 1 1 1\n%%end 1 1 1\n'
         |  token=${marker##*"' '"}
         |  printf '%%begin 1 2 1\n%s\n%%end 1 2 1\n' "${token%"'"}"
         |}
         |printf '%%begin 100 1 0\n%%end 100 1 0\n'
         |read_request
         |answer
         |read_request
         |printf '%%output %%1 one\n'
         |printf '%%output %%1 two\n'
         |answer
         |sleep 5
         |""".stripMargin
    Files.writeString(fake, script)
    Files.setPosixFilePermissions(
      fake,
      PosixFilePermissions.fromString("rwx------")
    )
    val config = ServerConfig.builder().binary(fake.toString).build()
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
    val client = ControlClient.attach(
      carrier,
      config,
      new SessionId("$0"),
      4242L,
      OptionalLong.of(10L),
      "3.7c",
      Duration.ofSeconds(10)
    )
    try body(client)
    finally {
      client.close()
      Files.deleteIfExists(fake)
      Files.deleteIfExists(directory)
    }
  }

  private def data(delivery: Delivery[PaneOutput]): String = delivery match {
    case event: Delivery.Event[?] =>
      event.value().asInstanceOf[PaneOutput].data()
    case gap: Delivery.Gap[?] =>
      throw new AssertionError("unexpected gap: " + gap.missed())
  }

  test("an escaped iterator cannot consume events after read returns") {
    withFakeEvents { client =>
      val observation = Observation(client.subscribeOutput(8))
      try {
        client.send("ping")
        val escaped = observation.read(Duration.ofSeconds(2))(identity)
        intercept[IllegalStateException] {
          escaped.hasNext
        }
        val first = observation.read(Duration.ofSeconds(2))(_.take(1).toList)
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
        val first = observation.read(Duration.ofSeconds(2))(_.take(1).toList)
        assertEquals(first.map(data), List("one"))
        // Even calling hasNext without next must not lose the second event.
        val peeked = observation.read(Duration.ofSeconds(2))(_.hasNext)
        assert(peeked)
        val second = observation.read(Duration.ofSeconds(2))(_.take(1).toList)
        assertEquals(second.map(data), List("two"))
      } finally observation.close()
    }
  }

  test("close discards a prefetched delivery") {
    withFakeEvents { client =>
      val observation = Observation(client.subscribeOutput(8))
      try {
        client.send("ping")
        assert(observation.read(Duration.ofSeconds(2))(_.hasNext))
        observation.close()
        assertEquals(
          observation.read(Duration.ofSeconds(2))(_.take(1).toList),
          Nil
        )
      } finally observation.close()
    }
  }

  test("poll timeout ends read without closing the subscription") {
    withFakeEvents { client =>
      val observation = Observation(client.subscribeOutput(8))
      try {
        assertEquals(
          observation.read(Duration.ofMillis(50))(_.toList),
          Nil
        )
        assert(!observation.isClosed)
        assertEquals(observation.termination, None)
        observation.close()
        assert(observation.isClosed)
        assertEquals(
          observation.termination.map(_.reason()),
          Some(EventSubscription.EndReason.CLOSED)
        )
      } finally observation.close()
    }
  }
}
