package io.github.libtmux.examples.api.kotlin

import io.github.libtmux.SplitSpec
import io.github.libtmux.kotlin.*
import io.github.libtmux.kotlin.query.name
import kotlin.system.exitProcess
import kotlinx.coroutines.runBlocking

/** List all panes, then the panes captured for one window. */
fun main() {
    try {
        execute()
    } catch (error: Exception) {
        if (error is InterruptedException) {
            Thread.currentThread().interrupt()
        }
        System.err.println("Example failed: ${error.message}")
        exitProcess(1)
    }
}

private fun execute() {
    runBlocking {
        withPrivateServer { server ->
            val workOne = server.newSession {
                name = "work-one"
                window { name = "editor"; running("/bin/cat") }
                window { name = "logs"; running("/bin/cat") }
            }
            val split = SplitSpec.builder().toRight()
                .running("/bin/cat").build()
            workOne.windows.first().split(split)
            server.newSession {
                name = "work-two"
                window { name = "editor"; running("/bin/cat") }
            }
            println("panes=${server.panes().size}")
            val session = server.session(Session.name eq "work-one")
            val window = session.windows.single { it.name == "editor" }
            println("window-panes=${window.panes.size}")
        }
    }
}
