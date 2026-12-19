package io.github.libtmux.kotlin

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import io.github.libtmux.ServerEndpoint
import io.github.libtmux.ServerLaunch
import io.github.libtmux.ProgramExit
import io.github.libtmux.ProgramSpec
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch

class PrivateServerTest {

    private fun assertExit(expected: Int, exit: ProgramExit) {
        when (exit) {
            is ProgramExit.Exited -> assertEquals(expected, exit.status())
            is ProgramExit.Unavailable -> assertEquals(ProgramExit.Unavailable.Reason.STATUS_MISSING, exit.reason())
            else -> fail("expected process completion, got $exit")
        }
    }

    private fun launch(): ServerLaunch {
        val root = Path.of("/tmp/libtmux-java-test")
        Files.createDirectories(root)
        return ServerLaunch.builder()
            .binary(System.getProperty("libtmux.tmux", "tmux"))
            .root(Files.createTempDirectory(root, "k-"))
            .build()
    }

    @Test
    fun `a scoped private server answers inside the block and is gone after it`() = runBlocking {
        var directory: Path? = null
        val name = withPrivateServer(launch()) { server ->
            val socket = (server.config.endpoint() as ServerEndpoint.SocketPath).path()
            directory = socket.parent
            assertTrue(server.isAlive())
            server.newSession("scoped").name
        }
        assertEquals("scoped", name)
        assertFalse(Files.exists(directory!!), "the block's server left its directory behind")
    }

    @Test
    fun `a private server fails the scope that leaks it nothing and survives a throwing block`() = runBlocking {
        var directory: Path? = null
        val failure = runCatching {
            withPrivateServer(launch()) { server ->
                directory = (server.config.endpoint() as ServerEndpoint.SocketPath).path().parent
                error("deliberate")
            }
        }.exceptionOrNull()
        assertEquals("deliberate", failure?.message)
        assertFalse(Files.exists(directory!!), "a throwing block left its server directory behind")
    }

    @Test
    fun `cancelling observation leaves an interactive program running`() = runBlocking {
        val spec = ProgramSpec.builder("/bin/sh")
            .args(listOf("-c", "read answer; printf 'answer: %s\\n' \"\$answer\"; exit 7"))
            .build()
        val owned = launch()
        try {
            withProgram(spec, owned) { program ->
                assertEquals(ProgramExit.TimedOut(), program.awaitExit(150.milliseconds))
                val observer = launch(start = CoroutineStart.UNDISPATCHED) { program.awaitExit(20.seconds) }
                observer.cancelAndJoin()
                program.pane.sendLine("computed")
                assertExit(7, program.awaitExit(5.seconds))
                assertTrue("answer: computed" in program.pane.capture())
            }
        } finally {
            Files.delete(owned.root())
        }
    }

    @Test
    fun `cancelling the owner returns after the private socket is removed`() = runBlocking {
        val owned = launch()
        val started = CompletableDeferred<Path>()
        val spec = ProgramSpec.builder("/bin/sleep").args(listOf("30")).build()
        try {
            val scope = launch {
                withProgram(spec, owned) { program ->
                    val endpoint = program.pane.server.config.endpoint() as ServerEndpoint.SocketPath
                    started.complete(endpoint.path())
                    awaitCancellation()
                }
            }
            val socket = started.await()
            assertTrue(Files.exists(socket))
            scope.cancelAndJoin()
            assertFalse(Files.exists(socket))
        } finally {
            Files.delete(owned.root())
        }
    }

    @Test
    fun `an owning run returns the exit observation and screen after closing`() = runBlocking {
        val owned = launch()
        val spec = ProgramSpec.builder("/bin/sh")
            .args(listOf("-c", "printf 'built\\n'; exit 7"))
            .build()
        try {
            val result = runProgram(spec, 5.seconds, owned)
            assertExit(7, result.exit())
            assertTrue("built" in result.screen())
            Files.list(owned.root()).use { assertFalse(it.findAny().isPresent) }
        } finally {
            Files.delete(owned.root())
        }
    }
}
