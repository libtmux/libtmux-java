package io.github.libtmux.kotlin

import io.github.libtmux.Program as JavaProgram
import io.github.libtmux.ProgramExit
import io.github.libtmux.ProgramResult
import io.github.libtmux.ProgramSpec
import io.github.libtmux.ServerConfig
import io.github.libtmux.ServerLaunch
import kotlin.time.Duration
import kotlin.time.toJavaDuration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/** Uses the application pane while its [withProgram] block owns it. */
public class Program internal constructor(
    private val java: JavaProgram,
    private val policy: ExecutionPolicy,
    server: Server? = null,
) {
    public val pane: Pane = Pane(java.pane(), server ?: Server.fromJava(java.pane().server(), policy))

    /** Cancels only the observation when the deadline passes or its coroutine is cancelled. */
    public suspend fun awaitExit(timeout: Duration): ProgramExit =
        runInterruptible(policy.streamReads) { java.awaitExit(timeout.toJavaDuration()) }
}

/** Runs [block] with a program and its private server, then closes them even on cancellation. */
public suspend fun <R> withProgram(
    spec: ProgramSpec,
    launch: ServerLaunch = ServerLaunch.builder().build(),
    policy: ExecutionPolicy = ExecutionPolicy.default(ServerConfig.builder().build()),
    block: suspend (Program) -> R,
): R = programScope(policy, null, { JavaProgram.start(launch, spec) }, block)

/** Runs [block] on this server and closes the new session when the block ends. */
public suspend fun <R> Server.withProgram(
    spec: ProgramSpec,
    block: suspend (Program) -> R,
): R = programScope(policy, this, { JavaProgram.start(java, spec) }, block)

/** Runs a private program, then closes it before resuming the caller. */
public suspend fun runProgram(
    spec: ProgramSpec,
    timeout: Duration,
    launch: ServerLaunch = ServerLaunch.builder().build(),
    policy: ExecutionPolicy = ExecutionPolicy.default(ServerConfig.builder().build()),
): ProgramResult = try {
    runInterruptible(policy.commands) { JavaProgram.run(launch, spec, timeout.toJavaDuration()) }
} catch (failure: RuntimeException) {
    try {
        currentCoroutineContext().ensureActive()
    } catch (cancelled: CancellationException) {
        if (cancelled !== failure) cancelled.addSuppressed(failure)
        throw cancelled
    }
    throw failure
}

private suspend fun <R> programScope(
    policy: ExecutionPolicy,
    server: Server?,
    acquire: () -> JavaProgram,
    block: suspend (Program) -> R,
): R {
    var owned: JavaProgram? = null
    var primary: Throwable? = null
    try {
        currentCoroutineContext().ensureActive()
        // Keep the owner before returning to a context that can discard a cancelled result.
        withContext(NonCancellable + policy.commands) { owned = acquire() }
        currentCoroutineContext().ensureActive()
        return block(Program(checkNotNull(owned), policy, server))
    } catch (failure: Throwable) {
        primary = failure
        throw failure
    } finally {
        val program = owned
        if (program != null) {
            try {
                withContext(NonCancellable + policy.commands) { program.close() }
            } catch (failure: Throwable) {
                if (primary == null) throw failure
                primary.addSuppressed(failure)
            }
        }
    }
}
