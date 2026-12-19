package io.github.libtmux;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.libtmux.exception.DispatchException;
import io.github.libtmux.format.RowFormat;
import io.github.libtmux.snapshot.ServerMirror;
import io.github.libtmux.transport.CommandRequest;
import io.github.libtmux.transport.CommandResult;
import io.github.libtmux.transport.ControlCarrier;
import io.github.libtmux.transport.TmuxTransport;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

final class ServerMirrorTimeoutTest {

    @Test
    void openRejectsInvalidTimeoutsBeforeTouchingTmux() {
        AtomicInteger calls = new AtomicInteger();
        TmuxTransport transport = new TmuxTransport() {
            @Override
            public CommandResult execute(CommandRequest request) {
                if (!VersionProbes.is(request)) calls.incrementAndGet();
                return GroupedTmux.execute(
                        request,
                        4242L,
                        argv -> new CommandResult(
                                0,
                                switch (argv.getFirst()) {
                                    case "display-message" ->
                                        List.of(row("4242", "3.8", Long.toString(GroupedTmux.STARTED)));
                                    case "list-sessions" -> List.of(row("$0", "main", "1", "1"));
                                    case "list-windows" ->
                                        List.of(row("$0", "@0", "0", "w", "1", "1", "1", "80", "24", "layout"));
                                    case "list-panes" ->
                                        List.of(row(
                                                "$0", "@0", "0", "%0", "0", "1", "sh", "80", "24", "0", "0", "t",
                                                "/tmp", "1", "1", "1", "1", "1", "0"));
                                    default -> List.of();
                                },
                                List.of()));
            }

            @Override
            public void close() {}
        };
        try (Server server = Server.using(ServerConfig.builder().build(), transport)) {
            Session anchor = server.sessions().getFirst();
            int before = calls.get();
            assertThrows(IllegalArgumentException.class, () -> ServerMirror.open(anchor, Duration.ZERO, Duration.ZERO));
            assertThrows(
                    IllegalArgumentException.class,
                    () -> ServerMirror.open(anchor, Duration.ofSeconds(-1), Duration.ZERO));
            assertThrows(
                    IllegalArgumentException.class,
                    () -> ServerMirror.open(anchor, Duration.ofSeconds(1), Duration.ofSeconds(-1)));
            assertEquals(before, calls.get(), "invalid timeouts must fail before contacting tmux");
        }
    }

    @Test
    void openForwardsAttachTimeoutToControlClient() {
        AtomicReference<Duration> observed = new AtomicReference<>();
        ControlCarrier carrier = new ControlCarrier() {
            @Override
            public Process start(List<String> command) {
                String probe = command.getLast();
                int versionIndex = probe.indexOf("libtmux-version-");
                String stderr;
                if (versionIndex >= 0) {
                    int end = probe.indexOf('#', versionIndex);
                    stderr = "unknown command: " + probe.substring(versionIndex, end) + "3.8\n";
                } else {
                    int identityIndex = probe.indexOf("libtmux-identity-");
                    int end = probe.indexOf('#', identityIndex);
                    stderr = "unknown command: " + probe.substring(identityIndex, end) + "3.8,4242,10,/fake-ctrl\n";
                }
                return finishedProcess(1, stderr);
            }

            @Override
            public PinnedSocket pinSocket(String socketPath, Duration timeout) throws IOException {
                observed.set(timeout);
                throw new IOException("stop after recording attach budget");
            }
        };
        TmuxTransport transport = new TmuxTransport() {
            @Override
            public CommandResult execute(CommandRequest request) {
                return GroupedTmux.execute(
                        request,
                        4242L,
                        argv -> new CommandResult(
                                0,
                                switch (argv.getFirst()) {
                                    case "display-message" ->
                                        List.of(row("4242", "3.8", Long.toString(GroupedTmux.STARTED)));
                                    case "list-sessions" -> List.of(row("$0", "main", "1", "1"));
                                    case "list-windows" ->
                                        List.of(row("$0", "@0", "0", "w", "1", "1", "1", "80", "24", "layout"));
                                    case "list-panes" ->
                                        List.of(row(
                                                "$0", "@0", "0", "%0", "0", "1", "sh", "80", "24", "0", "0", "t",
                                                "/tmp", "1", "1", "1", "1", "1", "0"));
                                    default -> List.of();
                                },
                                List.of()));
            }

            @Override
            public Optional<ControlCarrier> controlCarrier() {
                return Optional.of(carrier);
            }

            @Override
            public void close() {}
        };
        ServerConfig config =
                ServerConfig.builder().defaultTimeout(Duration.ofSeconds(30)).build();
        Duration attachTimeout = Duration.ofSeconds(3);
        try (Server server = Server.using(config, transport)) {
            Session anchor = server.sessions().getFirst();
            assertThrows(
                    DispatchException.Failed.class,
                    () -> ServerMirror.open(anchor, attachTimeout, Duration.ofSeconds(20)));
        }
        Duration seen = observed.get();
        assertNotNull(seen, "expected ControlCarrier.pinSocket to receive the attach budget");
        assertTrue(
                !seen.isZero() && !seen.isNegative() && seen.compareTo(attachTimeout) <= 0,
                "expected attach budget <= " + attachTimeout + ", got " + seen);
    }

    private static Process finishedProcess(int exitCode, String stderr) {
        byte[] errBytes = stderr.getBytes(StandardCharsets.UTF_8);
        return new Process() {
            @Override
            public OutputStream getOutputStream() {
                return OutputStream.nullOutputStream();
            }

            @Override
            public InputStream getInputStream() {
                return InputStream.nullInputStream();
            }

            @Override
            public InputStream getErrorStream() {
                return new ByteArrayInputStream(errBytes);
            }

            @Override
            public int waitFor() {
                return exitCode;
            }

            @Override
            public boolean waitFor(long timeout, TimeUnit unit) {
                return true;
            }

            @Override
            public int exitValue() {
                return exitCode;
            }

            @Override
            public void destroy() {}

            @Override
            public Process destroyForcibly() {
                return this;
            }

            @Override
            public boolean isAlive() {
                return false;
            }

            @Override
            public CompletableFuture<Process> onExit() {
                return CompletableFuture.completedFuture(this);
            }
        };
    }

    private static String row(String... fields) {
        return String.join(RowFormat.of("x").separator(), fields);
    }
}
