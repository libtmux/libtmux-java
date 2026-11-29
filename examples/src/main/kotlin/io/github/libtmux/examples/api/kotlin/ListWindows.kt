package io.github.libtmux.examples.api.kotlin

import io.github.libtmux.SplitSpec
import io.github.libtmux.kotlin.*
import io.github.libtmux.kotlin.query.name
import kotlin.system.exitProcess
import kotlinx.coroutines.runBlocking

/** List all windows, then the windows captured for one session. */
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
            val names = server.windows().map { it.name }.sorted()
            println("windows=" + names.joinToString(","))
            val session = server.session(Session.name eq "work-one")
            val inSession = session.windows.map { it.name }.sorted()
            println("session-windows=" + inSession.joinToString(","))
        }
    }
}
