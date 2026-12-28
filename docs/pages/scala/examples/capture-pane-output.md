---
port: scala
route: examples/capture-pane-output
title: Capture pane output
description: Run a complete Scala program that captures output on an isolated tmux server.
sidebar:
  label: Capture pane output
  group: Examples
  order: 3
tableOfContents: true
---

This complete Scala program starts a private tmux server, sends a command,
and captures the line it prints. It includes imports, setup, and cleanup.
You need tmux 3.3a or newer and a Unix environment; no existing session is
required.

## Read what's on screen

The leading newline puts the output on a fresh row. Matching the whole line
avoids mistaking the echoed command for its output.

```scala title="Capture.scala"
import io.github.libtmux.scaladsl.{Server, SessionSpec}
import scala.concurrent.duration.*
import scala.util.Using

object Capture {
  def main(args: Array[String]): Unit =
    Using.resource(Server.start()) { server =>
      val session = server.newSession(SessionSpec(name = Some("capture"),
        command = Seq("/bin/sh"), environment = Map("ENV" -> "/dev/null")))
      val pane = session.windows.head.panes.head
      pane.sendLine("printf '\\nlibtmux capture ready\\n'")
      val deadline = 5.seconds.fromNow
      var captured = false
      while (!captured && deadline.hasTimeLeft()) {
        captured = pane.capture().contains("libtmux capture ready")
        if (!captured) Thread.sleep(25)
      }
      if (!captured)
        throw new IllegalStateException("Output did not arrive within five seconds")
      println("libtmux capture ready")
    }
}
```

<a id="wait-for-text-instead-of-guessing-a-delay"></a>

## Wait for output or completion

The Scala facade uses blocking calls. The loop checks complete captured lines against a monotonic deadline. [`Using.resource`](https://www.scala-lang.org/api/3.x/scala/util/Using$.html#resource-fffffb81) closes the server that `Server.start()` made: it stops tmux and removes the server's directory, whether the program finishes or fails. If tmux still answers, closing throws an error that names the directory it kept.

Capture reads screen state and scrollback, so output that has scrolled away
may be absent. The program prints `libtmux capture ready` when its check passes
and exits unsuccessfully if an operation fails.

## Setup and run

Use an empty directory and save the files using the displayed names. You need
JDK 25 and Gradle 9. The project files select Scala 3.9.0 and install
`libtmux-scala_3` 0.1.5 from Maven Central.

Save `settings.gradle.kts` beside `Capture.scala`.

```kotlin title="settings.gradle.kts"
rootProject.name = "capture"
```

Save `build.gradle.kts` beside `Capture.scala`.

```kotlin title="build.gradle.kts"
plugins {
    application
    scala
}

repositories { mavenCentral() }
dependencies {
    implementation("org.scala-lang:scala3-library_3:3.9.0")
    implementation("io.github.libtmux:libtmux-scala_3:0.1.5")
}
java { toolchain { languageVersion.set(JavaLanguageVersion.of(25)) } }
sourceSets.main { scala.srcDir("."); scala.include("Capture.scala") }
application { mainClass.set("Capture") }
```

Save `gradle.properties` beside `Capture.scala`.

```properties title="gradle.properties"
org.gradle.jvmargs=-Xmx2g -XX:MaxMetaspaceSize=768m -Dfile.encoding=UTF-8
kotlin.daemon.jvmargs=-Xmx2g
org.gradle.workers.max=2
```

Build and run the program:

```console
$ gradle --console=plain --no-daemon run
```

<a id="source-inclusion"></a>

## Where this comes from

This program uses `libtmux-scala_3` 0.1.5 from Maven Central. Its
[source](https://github.com/libtmux/libtmux-java/tree/4ad7f36f896f7af0b1c262bde64ab4f0af181fd3/libtmux-scala)
is on GitHub.
