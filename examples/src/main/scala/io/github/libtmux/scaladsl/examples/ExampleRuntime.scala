package io.github.libtmux.scaladsl.examples

import io.github.libtmux.scaladsl.{ServerConfig, ServerEndpoint}
import java.nio.file.Path
import java.util.UUID
import scala.concurrent.duration.*

private[examples] object ExampleRuntime {
  val deadline: FiniteDuration = 800.millis

  def config(arguments: Array[String]): ServerConfig = {
    require(
      arguments.length == 3,
      "expected: tmux-binary socket-path config-file"
    )
    ServerConfig(
      binary = arguments(0),
      endpoint = ServerEndpoint.socketPath(Path.of(arguments(1))),
      configFile = Some(Path.of(arguments(2))),
      defaultTimeout = deadline
    )
  }

  def name(prefix: String): String =
    prefix + "-" + UUID.randomUUID().toString.take(8)
}
