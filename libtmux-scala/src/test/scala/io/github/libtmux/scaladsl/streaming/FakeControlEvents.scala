package io.github.libtmux.scaladsl.streaming

import io.github.libtmux.{ServerConfig, SessionId}
import io.github.libtmux.control.ControlClient
import io.github.libtmux.transport.ControlCarrier
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.time.Duration
import java.util.OptionalLong

/** Shared fake-tmux control-mode fixture for unit tests. */
object FakeControlEvents {

  def withFakeEvents(
      tempPrefix: String,
      emitEvent: Boolean = false,
      repeatEvents: Boolean = false
  )(
      body: ControlClient => Unit
  ): Unit = {
    val directory = Files.createTempDirectory(tempPrefix)
    val fake = directory.resolve("tmux")
    val eventLine =
      if (emitEvent) "printf '%%session-renamed $0 fake-renamed\\n'\n" else ""
    val eventLoop =
      if (repeatEvents)
        s"""|while read_request; do
            |  printf '%%output %%1 one\\n'
            |  printf '%%output %%1 two\\n'
            |  ${eventLine}answer
            |done
            |""".stripMargin
      else
        s"""|read_request
            |printf '%%output %%1 one\\n'
            |printf '%%output %%1 two\\n'
            |${eventLine}answer
            |sleep 5
            |""".stripMargin
    val script =
      s"""|#!/bin/sh
          |for argument in "$$@"; do
          |  case "$$argument" in
          |    libtmux-version-*'#{version}')
          |      printf 'unknown command: %s3.7c\\n' "$${argument%'#{version}'}" >&2; exit 1;;
          |  esac
          |  case "$$argument" in
          |    libtmux-identity-*)
          |      printf 'unknown command: %s3.7c,4242,10,/fake-control\\n' "$${argument%%'#{version}'*}" >&2; exit 1;;
          |  esac
          |done
          |read_request() {
          |  while IFS= read -r request && IFS= read -r marker; do
          |    return 0
          |  done
          |  return 1
          |}
          |answer() {
          |  printf '%%begin 1 1 1\\n%%end 1 1 1\\n'
          |  token=$${marker##*"' '"}
          |  printf '%%begin 1 2 1\\n%s\\n%%end 1 2 1\\n' "$${token%"'"}"
          |}
          |printf '%%begin 100 1 0\\n%%end 100 1 0\\n'
          |read_request
          |answer
          |$eventLoop""".stripMargin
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
}
