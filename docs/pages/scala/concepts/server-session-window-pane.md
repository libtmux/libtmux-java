---
port: scala
route: concepts/server-session-window-pane
title: Server, session, window, pane
description: Traverse captured Scala handles, retain IDs and refresh after changes.
sidebar:
  label: Server, session, window, pane
  group: Concepts
  order: 2
tableOfContents: true
---

Capture a hierarchy, then read its sessions, windows and panes locally. Handles retain the state they captured; a rename does not rewrite an older handle. Use a new capture to observe later changes.

[`Server`](../../reference/io-github-libtmux-scaladsl-server/) selects the socket and owns client resources. [`Session`](../../reference/io-github-libtmux-scaladsl-session/), [`Window`](../../reference/io-github-libtmux-scaladsl-window/) and [`Pane`](../../reference/io-github-libtmux-scaladsl-pane/) hold captured state and send mutations through that server. The session list captures the hierarchy; walking its children reads that capture.

A session holds window placements; a window holds panes. A linked window can appear in several sessions, so traversal counts placements rather than necessarily distinct physical windows. Names can change; retain IDs when identifying a target.

## Setup and run

Use an empty directory on Linux with tmux 3.3a or newer, JDK 25, and Gradle 9. Save the project files below, then save any complete program on this page. Each program has its own imports and entry point.

Gradle resolves `libtmux-scala_3` 0.1.5 from Maven Central ([source](https://github.com/libtmux/libtmux-java/tree/4ad7f36f896f7af0b1c262bde64ab4f0af181fd3/libtmux-scala)).

```kotlin title="settings.gradle.kts"
rootProject.name = "connect"
```

```kotlin title="build.gradle.kts"
val example = providers.gradleProperty("example").getOrElse("Local")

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
sourceSets.main { scala.srcDir("."); scala.include("${example}.scala") }
application { mainClass.set(example) }
```

```properties title="gradle.properties"
org.gradle.jvmargs=-Xmx2g -XX:MaxMetaspaceSize=768m -Dfile.encoding=UTF-8
kotlin.daemon.jvmargs=-Xmx2g
org.gradle.workers.max=2
```

Each program starts its own private tmux server with two sessions: `work-one` with an `editor` window, and `work-two` with a `logs` window. Each pane runs `cat` so it stays alive. `Server.start()` owns that server: closing it at the end of `Using.resource` stops tmux and removes the server's directory, whether the program finishes or fails. If tmux still answers, closing throws an error that names the directory it kept.

Each run starts from the same two-session fixture. Programs do not depend on another example having run first. Their assertions fail if the observed result differs.

## Walk sessions, windows and panes

Flatten the captured children and verify the fixture contains two of each. The program also prints each session and its window.

```scala title="Hierarchy.scala"
import io.github.libtmux.scaladsl.{Server, SessionSpec}
import scala.util.Using

object Hierarchy {
  def demonstrate(server: Server): Unit = {
    val sessions = server.sessions()
    val windows = sessions.flatMap(_.windows)
    val panes = windows.flatMap(_.panes)
    assert(sessions.size == 2 && windows.size == 2 && panes.size == 2)
    for (session <- sessions) {
      println(s"${session.name}: ${session.windows.head.name}")
    }
    println("2 sessions, 2 windows, 2 panes")
  }

  def main(args: Array[String]): Unit =
    Using.resource(Server.start()) { server =>
      server.newSession(SessionSpec(name = Some("work-one"),
        firstWindowName = Some("editor"), command = Seq("/bin/cat")))
      server.newSession(SessionSpec(name = Some("work-two"),
        firstWindowName = Some("logs"), command = Seq("/bin/cat")))
      demonstrate(server)
    }
}
```

```console
$ gradle --console=plain --no-daemon run -Pexample=Hierarchy
```

Expected program output:

```text
work-one: editor
work-two: logs
2 sessions, 2 windows, 2 panes
```

## Observe a rename with a fresh read

Rename the editor window. The old handle still says `editor`; the returned handle and a new server read say `renamed`. This distinction matters when a UI, another client or your own code changes tmux after a capture.

```scala title="Refresh.scala"
import io.github.libtmux.scaladsl.{Server, SessionSpec}
import scala.util.Using

object Refresh {
  def demonstrate(server: Server): Unit = {
    val session = server.sessions().find(_.name == "work-one").get
    val before = session.windows.head
    val after = before.rename("renamed")
    assert(before.name == "editor")
    assert(after.name == "renamed")
    val readAgain = server.sessions().find(_.name == "work-one").get
      .windows.head
    assert(readAgain.name == "renamed")
    println(s"${before.name} -> ${readAgain.name}")
  }

  def main(args: Array[String]): Unit =
    Using.resource(Server.start()) { server =>
      server.newSession(SessionSpec(name = Some("work-one"),
        firstWindowName = Some("editor"), command = Seq("/bin/cat")))
      server.newSession(SessionSpec(name = Some("work-two"),
        firstWindowName = Some("logs"), command = Seq("/bin/cat")))
      demonstrate(server)
    }
}
```

```console
$ gradle --console=plain --no-daemon run -Pexample=Refresh
```

Expected program output:

```text
editor -> renamed
```

## Select a target before changing it

A successful lookup does not reserve a tmux object. Another client can remove it before your next command. Handle a command failure at the mutation, and refresh before deciding what to do next. See [filtering and queries](../queries/) for missing and ambiguous selections, and [layouts](../workspaces/) for creation.
