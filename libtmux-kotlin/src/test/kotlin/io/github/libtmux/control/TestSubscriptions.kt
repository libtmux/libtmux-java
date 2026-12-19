package io.github.libtmux.control

internal object TestSubscriptions {
    fun endedWithoutCause(reason: EventSubscription.EndReason): EventSubscription<String> {
        val subscription = EventSubscription<String>(4) {}
        subscription.end(null, reason)
        return subscription
    }

    fun finished(): EventSubscription<String> {
        val subscription = EventSubscription<String>(4) {}
        subscription.finish()
        return subscription
    }

    fun closed(): EventSubscription<String> {
        val subscription = EventSubscription<String>(4) {}
        subscription.close()
        return subscription
    }
}
