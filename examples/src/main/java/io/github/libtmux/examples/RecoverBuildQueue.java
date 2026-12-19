package io.github.libtmux.examples;

import io.github.libtmux.Pane;
import io.github.libtmux.PaneId;
import io.github.libtmux.Server;
import io.github.libtmux.ServerConfig;
import io.github.libtmux.ServerEndpoint;
import io.github.libtmux.ServerLaunch;
import io.github.libtmux.WakeReason;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Recovers a build queue on the same tmux socket after two abrupt coordinator exits. */
public final class RecoverBuildQueue {

    private static final String JOB = "app-release";
    private static final String FIRST = "attempt-1";
    private static final String RETRY = "attempt-2";
    private static final String ARTIFACT = "ARTIFACT";
    private static final int BEFORE_PUBLISH = 47;
    private static final int AFTER_PUBLISH = 48;
    private static final Path DEV_ROOT = Path.of("/tmp/libtmux-java-dev");
    private static final Path TEST_ROOT = Path.of("/tmp/libtmux-java-test");
    private static final String WORKER = """
            IFS= read -r request && [ "$request" = build ] &&
                exec tr '[:lower:]' '[:upper:]' < source.txt > "$1"
            """;

    private RecoverBuildQueue() {}

    public static void main(String[] args) throws IOException, InterruptedException {
        if (args.length > 0 && args[0].equals("coordinator")) {
            coordinate(args[1], Path.of(args[2]), underProjectRoot(Path.of(args[3])), Boolean.parseBoolean(args[4]));
            return;
        }
        boolean naive = args.length > 0 && args[0].equals("--naive");
        Path root = args.length < 2 ? DEV_ROOT : underProjectRoot(Path.of(args[1]));
        Path work = Files.createTempDirectory(Files.createDirectories(root), "queue-");
        try (Server owner = Server.start(ServerLaunch.builder().root(root).build())) {
            owner.globalOptions().set("remain-on-exit", "on");
            Files.writeString(work.resolve("source.txt"), "artifact\n");
            var socket = (ServerEndpoint.SocketPath) owner.config().endpoint();
            runCoordinator("start", socket.path(), work, naive, BEFORE_PUBLISH);
            if (Files.exists(work.resolve(JOB))) {
                throw new IllegalStateException("Published before the worker was released");
            }
            System.out.println("Coordinator stopped before publication");

            runCoordinator("publish", socket.path(), work, naive, AFTER_PUBLISH);
            if (!Files.readString(work.resolve(JOB)).equals(ARTIFACT + "\n")) {
                throw new IllegalStateException("The publication did not survive the coordinator");
            }
            System.out.println("Coordinator stopped after publication");

            runCoordinator("retry", socket.path(), work, naive, 0);
            List<String> publications = Files.readAllLines(work.resolve(JOB));
            if (publications.size() != (naive ? 2 : 1) || !publications.stream().allMatch(ARTIFACT::equals)) {
                throw new IllegalStateException("Unexpected publications: " + publications);
            }
            if (!naive && !Files.isSameFile(work.resolve(JOB), work.resolve(FIRST))) {
                throw new IllegalStateException("Retry replaced the first publication");
            }
            System.out.println("Published " + JOB + ": " + publications.size());
        } finally {
            try (var files = Files.list(work)) {
                for (Path file : files.toList()) {
                    Files.delete(file);
                }
            }
            Files.delete(work);
        }
    }

    private static void coordinate(String stage, Path socket, Path work, boolean naive)
            throws IOException, InterruptedException {
        var config = ServerConfig.builder()
                .endpoint(ServerEndpoint.socketPath(underProjectRoot(socket)))
                .build();
        try (Server server = Server.open(config)) {
            Path saved = work.resolve("worker");
            switch (stage) {
                case "start" -> {
                    Pane pane = startWorker(server, work, FIRST);
                    Files.write(saved, List.of(pane.id().value(), identity(pane)));
                    Runtime.getRuntime().halt(BEFORE_PUBLISH);
                }
                case "publish" -> {
                    List<String> worker = Files.readAllLines(saved);
                    Pane pane = server.pane(new PaneId(worker.getFirst())).orElseThrow();
                    if (!identity(pane).equals(worker.get(1))) {
                        throw new IllegalStateException("Original worker is gone");
                    }
                    System.out.println("Reattached " + FIRST + " pane " + pane.id() + " pid "
                            + pane.pid().orElseThrow());
                    completeAndPublish(pane, work, FIRST, naive);
                    Runtime.getRuntime().halt(AFTER_PUBLISH);
                }
                case "retry" -> completeAndPublish(startWorker(server, work, RETRY), work, RETRY, naive);
                default -> throw new IllegalArgumentException("Unknown coordinator stage " + stage);
            }
        }
    }

    private static Pane startWorker(Server server, Path work, String attempt) {
        Pane pane = server.newSession(s -> s.named(attempt).in(work).running("sh", "-c", WORKER, "worker", attempt))
                .activePane()
                .orElseThrow();
        System.out.println("Started " + attempt + " pane " + pane.id() + " pid "
                + pane.pid().orElseThrow());
        return pane;
    }

    private static String identity(Pane pane) {
        return pane.expand("#{pid}:#{start_time}:#{pane_pid}");
    }

    private static void completeAndPublish(Pane pane, Path work, String attempt, boolean naive)
            throws IOException, InterruptedException {
        pane.sendLine("build");
        if (pane.await(Pane::dead, Duration.ofSeconds(5)) != WakeReason.SIGNALLED) {
            throw new IllegalStateException(attempt + " did not exit");
        }
        Path candidate = work.resolve(attempt);
        String completed = Files.readString(candidate);
        if (!completed.equals(ARTIFACT + "\n")) {
            throw new IllegalStateException(attempt + " did not produce the expected artifact");
        }
        Path release = work.resolve(JOB);
        if (naive) {
            Files.writeString(release, completed, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } else {
            try {
                Files.createLink(release, candidate);
            } catch (FileAlreadyExistsException committed) {
                // All attempts publish this job under the same name.
            }
        }
    }

    private static void runCoordinator(String stage, Path socket, Path work, boolean naive, int expectedExit)
            throws IOException, InterruptedException {
        Process coordinator = new ProcessBuilder(
                        Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-cp",
                        System.getProperty("java.class.path"),
                        RecoverBuildQueue.class.getName(),
                        "coordinator",
                        stage,
                        socket.toString(),
                        work.toString(),
                        Boolean.toString(naive))
                .inheritIO()
                .start();
        try {
            if (!coordinator.waitFor(15, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Coordinator stage " + stage + " did not exit in 15 seconds");
            }
            if (coordinator.exitValue() != expectedExit) {
                throw new IllegalStateException("Coordinator stage " + stage + " exited " + coordinator.exitValue()
                        + ", expected " + expectedExit);
            }
        } finally {
            if (coordinator.isAlive()) {
                coordinator.destroyForcibly().onExit().join();
            }
        }
    }

    private static Path underProjectRoot(Path path) {
        Path exact = path.toAbsolutePath().normalize();
        if (!exact.startsWith(DEV_ROOT) && !exact.startsWith(TEST_ROOT)) {
            throw new IllegalArgumentException("Choose a path under " + DEV_ROOT + " or " + TEST_ROOT);
        }
        return exact;
    }
}
