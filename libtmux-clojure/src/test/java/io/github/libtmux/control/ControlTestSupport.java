package io.github.libtmux.control;

import org.jspecify.annotations.Nullable;

/**
 * Package-level test seam allowing Clojure unit tests to drive {@link EventSubscription} without
 * reflective {@code setAccessible(true)} access.
 */
public final class ControlTestSupport {

    private ControlTestSupport() {}

    public static EventSubscription<PaneOutput> outputSubscription(int capacity, long maxBytes) {
        return new EventSubscription<>(
                capacity, maxBytes, output -> output.bytes().remaining(), ignored -> {});
    }

    public static EventSubscription<ControlEvent> eventSubscription(int capacity) {
        return new EventSubscription<>(capacity, ignored -> {});
    }

    public static <T> void offer(EventSubscription<T> subscription, T event) {
        subscription.offer(event);
    }

    public static void end(EventSubscription<?> subscription, @Nullable Throwable cause) {
        subscription.end(cause);
    }
}
