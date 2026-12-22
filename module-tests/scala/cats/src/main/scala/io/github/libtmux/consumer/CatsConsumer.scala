package io.github.libtmux.consumer

import cats.effect.IO
import cats.effect.unsafe.implicits.global
import fs2.Stream
import io.github.libtmux.scaladsl.catseffect.*
import java.nio.file.{Files, Path}
import java.util.Comparator

/** Drives a real tmux through the staged Cats facade, then reads the session's
  * live view as an Ox `Flow` through the staged Ox module.
  */
object CatsConsumer {
  def main(arguments: Array[String]): Unit = {
    val root = Files.createDirectories(Path.of("/tmp/libtmux-java-test"))
    val directory = Files.createTempDirectory(root, "consumer-cats-")
    val config = ServerConfig(
      endpoint = ServerEndpoint.SocketPath(directory.resolve("s"))
    )
    try {
      Server
        .resource[IO](config)
        .use { server =>
          for {
            session <- server.newSession(
              SessionSpec(name = Some("consumer-cats"), command = Seq("cat"))
            )
            found <- server.hasSession("consumer-cats")
            windows <- Stream
              .emits(session.windows)
              .covary[IO]
              .evalMap(_.refresh)
              .compile
              .toVector
          } yield assert(found && windows.nonEmpty && session.name == "consumer-cats")
        }
        .unsafeRunSync()
      OxConsumer.readOneView(config, "consumer-cats")
    } finally
      scala.util.Using.resource(Files.walk(directory)) { paths =>
        paths.sorted(Comparator.reverseOrder()).forEach(Files.delete)
      }
    println("staged scala consumer ran through libtmux-scala-cats_3 and libtmux-scala-ox_3")
  }
}
