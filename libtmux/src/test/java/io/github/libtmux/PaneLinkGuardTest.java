package io.github.libtmux;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.libtmux.exception.DispatchException;
import io.github.libtmux.exception.TargetGoneException;
import io.github.libtmux.format.RowFormat;
import io.github.libtmux.transport.CommandRequest;
import io.github.libtmux.transport.CommandResult;
import io.github.libtmux.transport.DispatchOutcome;
import io.github.libtmux.transport.TmuxTransport;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

final class PaneLinkGuardTest {

    @Test
    void splitAtLinkRefusesStalePlacement() {
        TmuxTransport transport = new TmuxTransport() {
            @Override
            public CommandResult execute(CommandRequest request) {
                return GroupedTmux.execute(request, 4242L, argv -> {
                    if ("if-shell".equals(argv.getFirst())) {
                        return new CommandResult(1, List.of(), List.of("libtmux-stale-link-4242-@0-%0"));
                    }
                    return baseAnswer(argv);
                });
            }

            @Override
            public void close() {}
        };
        try (Server server = Server.using(ServerConfig.builder().build(), transport)) {
            Pane pane = server.panes().getFirst();
            assertThrows(
                    TargetGoneException.class,
                    () -> pane.splitAtLink(SplitSpec.builder().build()));
        }
    }

    @Test
    void splitAtLinkWrapsPostDispatchConfirmationFailureAsNotIdempotent() {
        AtomicBoolean failRefresh = new AtomicBoolean(false);
        TmuxTransport transport = new TmuxTransport() {
            @Override
            public CommandResult execute(CommandRequest request) {
                return GroupedTmux.execute(request, 4242L, argv -> {
                    if ("if-shell".equals(argv.getFirst())) {
                        failRefresh.set(true);
                        return new CommandResult(0, List.of("%1"), List.of());
                    }
                    if (failRefresh.get() && "list-sessions".equals(argv.getFirst())) {
                        throw new DispatchException.Failed("lost connection", DispatchOutcome.UNKNOWN, null);
                    }
                    return baseAnswer(argv);
                });
            }

            @Override
            public void close() {}
        };
        try (Server server = Server.using(ServerConfig.builder().build(), transport)) {
            Pane pane = server.panes().getFirst();
            DispatchException.Failed thrown = assertThrows(
                    DispatchException.Failed.class,
                    () -> pane.splitAtLink(SplitSpec.builder().build()));
            assertEquals(DispatchOutcome.UNKNOWN, thrown.outcome());
            assertFalse(thrown.safeToRetry());
        }
    }

    @Test
    void splitAtLinkNamesCreatedPaneWhenRefreshReportsTargetGone() {
        AtomicBoolean failRefresh = new AtomicBoolean(false);
        TmuxTransport transport = new TmuxTransport() {
            @Override
            public CommandResult execute(CommandRequest request) {
                return GroupedTmux.execute(request, 4242L, argv -> {
                    if ("if-shell".equals(argv.getFirst())) {
                        failRefresh.set(true);
                        return new CommandResult(0, List.of("%1"), List.of());
                    }
                    if (failRefresh.get() && "display-message".equals(argv.getFirst())) {
                        return new CommandResult(
                                0, List.of(row("9999", "3.8", Long.toString(GroupedTmux.STARTED))), List.of());
                    }
                    return baseAnswer(argv);
                });
            }

            @Override
            public void close() {}
        };
        try (Server server = Server.using(ServerConfig.builder().build(), transport)) {
            Pane pane = server.panes().getFirst();
            TargetGoneException thrown = assertThrows(
                    TargetGoneException.class,
                    () -> pane.splitAtLink(SplitSpec.builder().build()));
            assertTrue(String.valueOf(thrown.getMessage()).contains("%1"));
        }
    }

    @Test
    void runHereRefusesSynchronizedPaneBeforeSending() {
        AtomicBoolean sent = new AtomicBoolean(false);
        TmuxTransport transport = new TmuxTransport() {
            @Override
            public CommandResult execute(CommandRequest request) {
                return GroupedTmux.execute(request, 4242L, argv -> {
                    if ("if-shell".equals(argv.getFirst())) {
                        sent.set(true);
                        return new CommandResult(0, List.of(), List.of());
                    }
                    if ("display-message".equals(argv.getFirst())
                            && argv.stream().anyMatch(arg -> arg.contains("pane_synchronized"))) {
                        String fmt = argv.getLast();
                        String reply = fmt.replace("#{pane_current_command}", "sh")
                                .replace("#{socket_path}", "/tmp/s")
                                .replace("#{pane_synchronized}", "1");
                        return new CommandResult(0, List.of(reply), List.of());
                    }
                    return baseAnswer(argv);
                });
            }

            @Override
            public void close() {}
        };
        try (Server server = Server.using(ServerConfig.builder().build(), transport)) {
            Pane pane = server.panes().getFirst();
            IllegalStateException thrown =
                    assertThrows(IllegalStateException.class, () -> pane.runHere("echo hi", Duration.ofSeconds(1)));
            assertTrue(String.valueOf(thrown.getMessage()).contains("synchronize-panes"));
            assertFalse(sent.get(), "synchronized pane must be refused before dispatching input");
        }
    }

    private static CommandResult baseAnswer(List<String> argv) {
        return new CommandResult(
                0,
                switch (argv.getFirst()) {
                    case "display-message" -> List.of(row("4242", "3.8", Long.toString(GroupedTmux.STARTED)));
                    case "list-sessions" -> List.of(row("$0", "main", "0", "1"));
                    case "list-windows" -> List.of(row("$0", "@0", "0", "w", "1", "1", "1", "80", "24", "layout"));
                    case "list-panes" ->
                        List.of(row(
                                "$0", "@0", "0", "%0", "0", "1", "sh", "80", "24", "0", "0", "t", "/tmp", "1", "1", "1",
                                "1", "1", "0"));
                    default -> List.of();
                },
                List.of());
    }

    private static String row(String... fields) {
        return String.join(RowFormat.of("x").separator(), fields);
    }
}
