package io.github.libtmux.kotlin

import io.github.libtmux.snapshot.ServerMirror
import kotlin.time.Duration
import kotlin.time.toJavaDuration
import kotlin.time.toKotlinDuration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/**
 * A live, continuously rebuilt view of [server], as a [StateFlow].
 *
 * Wraps Java's [ServerMirror] rather than reinventing it: every routine case — resnapshot on
 * notification, on gap, and on reconnect; conflation while a rebuild is in flight; ending once
 * [session] itself is gone — is already handled once, correctly, inside [ServerMirror]. This
 * function's only job is pumping [ServerMirror.awaitNewer] on a dedicated thread from
 * [ExecutionPolicy.streamReads] and publishing what comes back. Named `liveState`, not `ServerMirror`,
 * so it does not collide with the Java type it wraps.
 *
 * [scope] owns the returned [StateFlow]'s whole lifetime: closing the mirror is this function's own
 * `launch`+`finally`, tied to [scope]'s cancellation, so the caller never has to close it by hand.
 *
 * @param attachTimeout how long to wait for each control-client attach attempt and how long each
 *     idle poll waits before rechecking [scope] for cancellation; must be finite and positive.
 * @throws IllegalArgumentException if [attachTimeout] is not finite and positive
 * @throws CancellationException if [scope] is already cancelled when called
 * @throws io.github.libtmux.exception.TargetGoneException synchronously if [session]'s server has
 *     already gone when this is called; later, the same failure ends [scope] instead, since it
 *     surfaces from the launched pump rather than from this call
 */
public suspend fun Server.liveState(
    session: Session,
    scope: CoroutineScope,
    attachTimeout: Duration = config.defaultTimeout().toKotlinDuration(),
): StateFlow<ServerMirror.View> = liveState(session, scope, attachTimeout, Duration.ZERO)

/**
 * As [liveState], also forcing a full-server rebuild when quiet for [refreshEvery].
 *
 * @param attachTimeout how long to wait for each control-client attach attempt and how long each
 *     idle poll waits before rechecking [scope] for cancellation; must be finite and positive.
 * @param refreshEvery how long a quiet mirror waits before forcing a full-server rebuild; must be
 *     finite and non-negative. [Duration.ZERO] disables periodic rebuilds (event-driven only).
 * @throws IllegalArgumentException if [attachTimeout] is not finite and positive, or [refreshEvery]
 *     is not finite and non-negative
 * @throws CancellationException if [scope] is already cancelled when called
 * @throws io.github.libtmux.exception.TargetGoneException synchronously if [session]'s server has
 *     already gone when this is called; later, the same failure ends [scope] instead, since it
 *     surfaces from the launched pump rather than from this call
 */
@OptIn(DelicateCoroutinesApi::class)
public suspend fun Server.liveState(
    session: Session,
    scope: CoroutineScope,
    attachTimeout: Duration,
    refreshEvery: Duration,
): StateFlow<ServerMirror.View> {
    require(attachTimeout.isFinite() && attachTimeout.isPositive()) {
        "attachTimeout must be finite and positive: $attachTimeout"
    }
    require(refreshEvery.isFinite() && !refreshEvery.isNegative()) {
        "refreshEvery must be finite and non-negative: $refreshEvery"
    }
    if (!scope.isActive) {
        throw CancellationException("scope is already cancelled")
    }
    val mirror = runInterruptible(policy.streamReads) {
        ServerMirror.open(session.java, attachTimeout.toJavaDuration(), refreshEvery.toJavaDuration())
    }
    val state = try {
        val initial = MutableStateFlow(mirror.current())
        scope.launch(policy.streamReads, start = CoroutineStart.ATOMIC) {
            try {
                while (isActive) {
                    val newer = runInterruptible(policy.streamReads) {
                        mirror.awaitNewer(initial.value.epoch(), attachTimeout.toJavaDuration())
                    }
                    if (newer.isPresent) {
                        initial.value = newer.get()
                        continue
                    }
                    if (mirror.isEnded()) {
                        // A routine reattach after ControlEndedException, a Gap resnapshot, and every
                        // other ordinary case already resolved inside ServerMirror itself; reaching here
                        // means it ended terminally, so the failure that says why propagates and, by
                        // structured concurrency, cancels scope — not a routine condition to swallow.
                        mirror.cause().ifPresent { throw it }
                        return@launch
                    }
                    // Quiet for a whole attachTimeout with the mirror still open: loop, so isActive is
                    // rechecked. runInterruptible already responds to cancellation before this point.
                }
            } finally {
                withContext(NonCancellable + policy.streamReads) { mirror.close() }
            }
        }
        initial
    } catch (failure: Throwable) {
        runCatching { mirror.close() }.onFailure { failure.addSuppressed(it) }
        throw failure
    }
    return state.asStateFlow()
}

/**
 * As [liveState], scoped to [block]: opens the live view, runs [block] against it, and cancels the
 * background pump before returning — the same `withServer`/`withControl` shape, for the one resource
 * [liveState] itself cannot close on its own.
 *
 * [liveState]'s pump runs until [scope] ends, by design (a caller collecting it for the life of a
 * program passes its own long-lived scope) — which means a bare `coroutineScope { liveState(...) }`
 * never returns: `coroutineScope` waits for every child, the pump included, and nothing inside it
 * asks the pump to stop. This cancels that one child explicitly once [block] is done, whether it
 * returns or throws.
 */
public suspend fun <R> Server.withLiveState(
    session: Session,
    attachTimeout: Duration = config.defaultTimeout().toKotlinDuration(),
    block: suspend (StateFlow<ServerMirror.View>) -> R,
): R = withLiveState(session, attachTimeout, Duration.ZERO, block)

/** As [withLiveState], also forcing a full-server rebuild when quiet for [refreshEvery]. */
public suspend fun <R> Server.withLiveState(
    session: Session,
    attachTimeout: Duration,
    refreshEvery: Duration,
    block: suspend (StateFlow<ServerMirror.View>) -> R,
): R = coroutineScope {
    val live = liveState(session, this, attachTimeout, refreshEvery)
    try {
        block(live)
    } finally {
        coroutineContext.cancelChildren()
    }
}
