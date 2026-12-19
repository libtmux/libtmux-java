package io.github.libtmux;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class ProgramTest {
    private static final Duration WAIT = Duration.ofSeconds(6);

    @TempDir
    Path directory;

    @Test
    void runsAZeroArgumentExecutableWithSpacesAndKeepsItsLastScreen() throws Exception {
        Path executable = directory.resolve("-a worker");
        Files.writeString(executable, """
                #!/bin/sh
                printf '%s\\n' "$#" > argument-count
                printf '%s\\n' "$RECEIPT"
                exit 31
                """);
        assertTrue(executable.toFile().setExecutable(true));

        var spec = ProgramSpec.builder("./-a worker")
                .in(directory)
                .environment(Map.of("RECEIPT", "final burst"))
                .build();
        Path socket;
        try (Program app = Program.start(launch(), spec)) {
            socket = socket(app);
            assertExit(app, 31);
            assertTrue(app.pane().capture().contains("final burst"));
            assertEquals("0\n", Files.readString(directory.resolve("argument-count")));
        }
        assertFalse(Files.exists(socket.getParent()));
    }

    @Test
    void forwardsMetacharactersAndPreservesEmptyArguments() throws Exception {
        List<String> values = List.of("", ";", "quote'\";", "-x", "#{pane_id}", "é雪");
        var arguments = new ArrayList<>(List.of("-c", "printf '<%s>\\n' \"$@\"; exit 12", "argv"));
        arguments.addAll(values);
        var spec = ProgramSpec.builder("/bin/sh").args(arguments).build();
        try (Program app = Program.start(launch(), spec)) {
            assertExit(app, 12);
            assertTrue(app.pane()
                    .capture()
                    .containsAll(values.stream().map(value -> "<" + value + ">").toList()));
        }
    }

    @Test
    void preservesTheNativeSignalAndKeepsItDistinctFromAnExitCode() throws Exception {
        var killed = ProgramSpec.builder("/bin/sh")
                .args(List.of("-c", "kill -TERM $$"))
                .build();
        try (Program app = Program.start(launch(), killed)) {
            var exit = app.awaitExit(WAIT);
            if (!statusMissingOn34(app, exit)) {
                var signalled = assertInstanceOf(ProgramExit.Signalled.class, exit);
                assertEquals(app.pane().expand("#{pane_dead_signal}"), signalled.signal());
            }
        }

        var returned =
                ProgramSpec.builder("/bin/sh").args(List.of("-c", "exit 143")).build();
        try (Program app = Program.start(launch(), returned)) {
            assertExit(app, 143);
        }
    }

    @Test
    void readsNamedAndNumericSignalsFromDeadPaneFormats() {
        assertEquals(new ProgramExit.Signalled("TERM"), Program.deadExit("", "TERM"));
        assertEquals(new ProgramExit.Signalled("15"), Program.deadExit("", "15"));
        assertEquals(new ProgramExit.Exited(143), Program.deadExit("143", ""));
        assertEquals(
                new ProgramExit.Unavailable(ProgramExit.Unavailable.Reason.STATUS_MISSING), Program.deadExit("", ""));
    }

    @Test
    void observerTimeoutAndInterruptLeaveAnInteractiveProgramAndItsBorrowedServerRunning() throws Exception {
        try (Server server = Server.start(launch())) {
            var neighbor = server.newSession("neighbor");
            var spec = ProgramSpec.builder("/bin/sh").args(List.of("-c", """
                            printf 'ready\\n'
                            IFS= read -r answer
                            printf 'received: %s\\n' "$answer"
                            exit 37
                            """)).build();
            try (Program app = Program.start(server, spec)) {
                assertEquals(
                        WakeReason.SIGNALLED,
                        app.pane().await(pane -> pane.capture().contains("ready"), WAIT));
                assertInstanceOf(ProgramExit.TimedOut.class, app.awaitExit(Duration.ofMillis(150)));

                var started = new CompletableFuture<Void>();
                var outcome = new CompletableFuture<Throwable>();
                Thread waiting = Thread.ofVirtual().start(() -> {
                    started.complete(null);
                    try {
                        app.awaitExit(WAIT);
                        outcome.completeExceptionally(new AssertionError("observation should be interrupted"));
                    } catch (Throwable failure) {
                        outcome.complete(failure);
                    }
                });
                started.get(WAIT.toSeconds(), TimeUnit.SECONDS);
                waiting.interrupt();
                assertInstanceOf(InterruptedException.class, outcome.get(WAIT.toSeconds(), TimeUnit.SECONDS));

                app.pane().sendLine("forty-two");
                assertExit(app, 37);
                assertTrue(app.pane().capture().contains("received: forty-two"));
            }
            assertEquals(
                    List.of(neighbor.id()),
                    server.sessions().stream().map(Session::id).toList());
        }
    }

    @Test
    void doesNotAttributeAReplacementExitToTheOriginalApplication() throws Exception {
        try (Program app =
                Program.start(launch(), ProgramSpec.builder("/bin/cat").build())) {
            app.pane().respawn("/bin/sh", "-c", "exit 93");
            assertEquals(
                    new ProgramExit.Unavailable(ProgramExit.Unavailable.Reason.PROCESS_REPLACED), app.awaitExit(WAIT));
        }
    }

    @Test
    void aGoneApplicationPaneLeavesOtherSessionsUntouched() throws Exception {
        try (Server server = Server.start(launch())) {
            var neighbor = server.newSession("neighbor");
            try (Program app =
                    Program.start(server, ProgramSpec.builder("/bin/cat").build())) {
                app.pane().kill();
                assertEquals(
                        new ProgramExit.Unavailable(ProgramExit.Unavailable.Reason.PANE_GONE), app.awaitExit(WAIT));
            }
            assertTrue(server.hasSession(neighbor.name()));
        }
    }

    @Test
    void closeRefusesToTouchAReplacementDaemon() throws Exception {
        Path socketRoot = Files.createTempDirectory(Path.of("/tmp/libtmux-java-test"), "program-replacement-");
        Path socket = socketRoot.resolve("s");
        try (Server server = Server.builder()
                .endpoint(ServerEndpoint.socketPath(socket))
                .configFile(Path.of("/dev/null"))
                .binary(launch().binary())
                .build()) {
            try {
                server.newSession("original");
                var spec = ProgramSpec.builder("/bin/cat").build();
                try (Program app = Program.start(server, spec)) {
                    server.killServer();
                    server.newSession("replacement");
                    assertEquals(
                            new ProgramExit.Unavailable(ProgramExit.Unavailable.Reason.SERVER_GONE),
                            app.awaitExit(WAIT));
                }
                assertEquals(
                        List.of("replacement"),
                        server.sessions().stream().map(Session::name).toList());
            } finally {
                server.killServer();
            }
        } finally {
            Files.deleteIfExists(socket);
            Files.delete(socketRoot);
        }
    }

    @Test
    void anOwningTimeoutReturnsTheScreenAndEndsItsSession() throws Exception {
        Path endpoint = directory.resolve("endpoint");
        var spec = ProgramSpec.builder("/bin/sh")
                .in(directory)
                .args(List.of("-c", """
                        printf '%s\\n' "$TMUX" > endpoint
                        printf 'still running\\n'
                        IFS= read -r hold
                        """))
                .build();
        var result = Program.run(launch(), spec, Duration.ofMillis(500));
        assertInstanceOf(ProgramExit.TimedOut.class, result.exit());
        assertTrue(result.screen().contains("still running"));
        Path socket = TmuxEnvironment.of(
                        Map.of("TMUX", Files.readString(endpoint).strip()))
                .orElseThrow()
                .socket();
        assertFalse(Files.exists(socket.getParent()));
    }

    @Test
    void refusesInputThatCannotBeAnArgumentBeforeOpeningTmux() {
        assertThrows(IllegalArgumentException.class, () -> ProgramSpec.builder("-worker"));
        assertThrows(IllegalArgumentException.class, () -> ProgramSpec.builder("worker\0"));
        assertThrows(
                IllegalArgumentException.class,
                () -> ProgramSpec.builder("worker").args(List.of("bad\0arg")));
    }

    private static void assertExit(Program app, int expected) throws InterruptedException {
        ProgramExit exit = app.awaitExit(WAIT);
        if (!statusMissingOn34(app, exit)) {
            assertEquals(new ProgramExit.Exited(expected), exit);
        }
    }

    private static boolean statusMissingOn34(Program app, ProgramExit exit) {
        // tmux 3.4 can show a dead pane without a wait status.
        return exit.equals(new ProgramExit.Unavailable(ProgramExit.Unavailable.Reason.STATUS_MISSING))
                && app.pane().server().version().sameRelease(TmuxVersion.parse("3.4"));
    }

    private static ServerLaunch launch() {
        return ServerLaunch.builder()
                .root(Path.of("/tmp/libtmux-java-test"))
                .binary(System.getProperty("libtmux.tmux", "tmux"))
                .build();
    }

    private static Path socket(Program app) {
        return Path.of(app.pane().expand("#{socket_path}"));
    }
}
