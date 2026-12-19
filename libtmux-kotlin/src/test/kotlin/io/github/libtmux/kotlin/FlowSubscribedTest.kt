package io.github.libtmux.kotlin

import io.github.libtmux.ServerConfig
import io.github.libtmux.control.Delivery
import io.github.libtmux.control.EventSubscription
import io.github.libtmux.control.PaneOutput
import io.github.libtmux.control.TestSubscriptions
import io.github.libtmux.exception.ControlEndedException
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * A cold flow opens its subscription only when collection starts, so output a command causes before
 * then is lost. `onSubscribed` runs in between. The fake client writes its output before it
 * answers, so a send that waits for its answer has already put every line in the buffer: all of it
 * arrives only if the send ran after the subscription opened.
 */
class FlowSubscribedTest {

    @Test
    fun `output a command causes in onSubscribed is all delivered`(@TempDir directory: Path) {
        val client = FakeControlClients.bursty(directory, 5)
        try {
            val received = runBlocking {
                withTimeout(10.seconds) {
                    coldFlowFrom<PaneOutput>({ client.subscribeOutput(16) }) {
                        runInterruptible { client.send("display-message") }
                    }.take(5).toList()
                }
            }

            assertEquals(List(5) { "e$it" }, received.map { Delivery.kept(it).data.trim() })
        } finally {
            client.close()
        }
    }

    @Test
    fun `output maxBytes overload forwards byte limit to Java subscription`(@TempDir directory: Path) =
        runBlocking {
            val javaClient = FakeControlClients.bursty(directory, 5)
            val server = Server.open(ServerConfig.builder().binary(directory.resolve("unused").toString()).build())
            val control = ControlClient(javaClient, server)
            try {
                val steps = mutableListOf<Delivery<PaneOutput>>()
                withTimeout(10.seconds) {
                    try {
                        control.output(capacity = 8, maxBytes = 1L) {
                            runInterruptible { javaClient.send("display-message") }
                        }.collect { steps += it }
                    } catch (_: ControlEndedException) {
                        // Fixture exits after writing the burst.
                    }
                }
                assertTrue(steps.any { it is Delivery.Gap }, "expected Delivery.Gap when maxBytes=1L: $steps")
                assertEquals(0, steps.count { it is Delivery.Event }, "no event fits within maxBytes=1L: $steps")
            } finally {
                control.close()
                server.close()
            }
        }

    @Test
    fun `coldFlowFrom fails on cause-less non-closed EndReason and completes on finished or closed`() =
        runBlocking {
            for (reason in listOf(EventSubscription.EndReason.UNKNOWN, EventSubscription.EndReason.CONTROL_EXIT)) {
                val failure = assertFailsWith<IllegalStateException> {
                    coldFlowFrom({ TestSubscriptions.endedWithoutCause(reason) }).toList()
                }
                assertTrue(
                    failure.message?.contains(reason.name) == true,
                    "expected message containing ${reason.name}, got: ${failure.message}",
                )
            }
            assertEquals(emptyList(), coldFlowFrom({ TestSubscriptions.finished() }).toList())
            assertEquals(emptyList(), coldFlowFrom({ TestSubscriptions.closed() }).toList())
        }
}
