package io.github.libtmux.examples;

import io.github.libtmux.Server;
import io.github.libtmux.ServerConfig;
import io.github.libtmux.ServerEndpoint;
import io.github.libtmux.Session;
import io.github.libtmux.control.ControlClient;
import io.github.libtmux.control.ControlEvent;
import io.github.libtmux.control.Delivery;
import io.github.libtmux.control.EventSubscription;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Watches a whole server for change, without asking it anything.
 *
 * <p>tmux re-expands a watched format on its own one-second timer and reports only when the value
 * differs, so nothing here runs between changes. That is the difference between watching a server
 * and polling one, and it is what lets an agent hold a terminal open cheaply.
 *
 * <!-- snippet: skip: a shell command line, not Java -->
 * <pre>{@code
 * java WatchWhatChanges.java /tmp/libtmux-java-dev/demo/s
 * }</pre>
 */
public final class WatchWhatChanges {

    private static final String ARENA_ARTIFACT = "java-watch-what-changes";
    private static final Duration DEFAULT_WATCH = Duration.ofSeconds(10);

    private WatchWhatChanges() {}

    public static void main(String[] args) {
        Optional<ServerConfig> arena = arenaConfig(System.getenv());
        if (arena.isPresent()) {
            System.out.println("LIBTMUX_ARENA_EVIDENCE="
                    + ArenaSupport.run(ARENA_ARTIFACT, arena.orElseThrow(), WatchWhatChanges::run));
            return;
        }
        Path socket = Path.of(args.length > 0 ? args[0] : "/tmp/libtmux-java-dev/demo/s");
        run(socket, DEFAULT_WATCH, event -> System.out.println(describe(event)));
    }

    static Optional<ServerConfig> arenaConfig(Map<String, String> environment) {
        return ArenaSupport.config(environment, ARENA_ARTIFACT);
    }

    /**
     * Separated from {@code main} so the suite can run exactly what a reader runs.
     *
     * @return every change seen before the deadline
     */
    public static List<ControlEvent> run(Path socket, Duration watchFor, Consumer<ControlEvent> onChange) {
        ServerConfig config = ServerConfig.builder()
                .endpoint(ServerEndpoint.socketPath(socket))
                .build();

        try (Server server = Server.open(config)) {
            return run(server, watchFor, onChange);
        }
    }

    /** The lent-server entry point the arena runner drives; nothing here writes to stdout. */
    static List<ControlEvent> run(Server server) {
        return run(server, DEFAULT_WATCH, event -> {});
    }

    static List<ControlEvent> run(Server server, Duration watchFor, Consumer<ControlEvent> onChange) {
        List<ControlEvent> seen = new ArrayList<>();

        Session session = ArenaSupport.ownSession(server, "watch-what-changes");

        try (ControlClient client = server.control(session);
                EventSubscription<ControlEvent> events = client.subscribeEvents(32)) {

            // Every window's name, reported whenever one of them changes. The comparison happens
            // inside tmux; this client is idle until something is different.
            client.watch("names", "@*", "#{window_name}");

            session.newWindow("watched-into-existence");

            long deadline = System.nanoTime() + watchFor.toNanos();
            while (System.nanoTime() < deadline && !sawTheNewWindow(seen)) {
                try {
                    var next = events.next(Duration.ofNanos(Math.max(0L, deadline - System.nanoTime())));
                    if (next.isEmpty()) {
                        break;
                    }
                    ControlEvent arrived = Delivery.kept(next.orElseThrow());
                    seen.add(arrived);
                    onChange.accept(arrived);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        return List.copyOf(seen);
    }

    /** Whether the watch has reported the window this example made. */
    public static boolean sawTheNewWindow(List<ControlEvent> seen) {
        return seen.stream()
                .anyMatch(event ->
                        event.value().filter("watched-into-existence"::equals).isPresent());
    }

    private static String describe(ControlEvent event) {
        return event.subscription()
                .map(name -> name + " → " + event.value().orElse(""))
                .orElseGet(() -> event.kind() + " " + event.fields());
    }
}
