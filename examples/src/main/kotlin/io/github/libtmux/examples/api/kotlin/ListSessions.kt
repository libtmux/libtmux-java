package io.github.libtmux.examples.api.kotlin

import io.github.libtmux.SplitSpec
import io.github.libtmux.kotlin.*
import kotlin.system.exitProcess
import kotlinx.coroutines.runBlocking

/** List the sessions returned by a server read. */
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
            val names = server.sessions().map { it.name }.sorted()
            println("sessions=" + names.joinToString(","))
        }
    }
}
