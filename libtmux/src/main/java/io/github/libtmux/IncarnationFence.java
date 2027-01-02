package io.github.libtmux;

import io.github.libtmux.exception.TargetGoneException;
import io.github.libtmux.internal.CommandStrings;
import io.github.libtmux.internal.TmuxFeatures;
import io.github.libtmux.snapshot.ServerSnapshot;
import io.github.libtmux.snapshot.WindowContext;
import io.github.libtmux.transport.CommandResult;
import java.util.List;
import java.util.Objects;
import java.util.OptionalLong;

/**
 * Which tmux server incarnation a handle or batch may act on: the pid tmux reports, and its start
 * time when known, since a pid alone is reusable — a tmux started on the pid of one just probed, as
 * a container's first processes often are, would otherwise answer as if it were that server.
 *
 * <p>Every guarded command is sent as tmux's own {@code if-shell -F} test of this condition, so a
 * server that has been replaced under a stale handle is refused before anything runs, rather than
 * acting on the wrong incarnation.
 */
final class IncarnationFence {

    private final Server server;
    private final ServerIdentity identity;

    IncarnationFence(Server server, ServerIdentity identity) {
        this.server = server;
        this.identity = identity;
    }

    ServerIdentity identity() {
        return identity;
    }

    ServerIdentity identity(ServerSnapshot snapshot) {
        return snapshot.serverPid().isPresent()
                ? identity.at(snapshot.serverPid().orElseThrow(), snapshot.serverStartTime())
                : identity;
    }

    void requireSameServer(Server other) {
        Objects.requireNonNull(other, "other");
        if (!identity.equals(other.identity())) {
            throw new IllegalArgumentException("handles belong to different tmux servers");
        }
    }

    void requireSameIncarnation(ServerSnapshot snapshot, Server other, ServerSnapshot otherSnapshot) {
        requireSameServer(other);
        if (!identity(snapshot).equals(other.identity(otherSnapshot))) {
            throw new IllegalArgumentException("handles belong to different tmux server incarnations");
        }
    }

    /** A condition true only on the server a capture named: its pid, and its start time when known. */
    static String incarnation(long pid, OptionalLong startTime) {
        String samePid = "#{==:#{pid}," + pid + "}";
        return startTime.isPresent()
                ? "#{&&:" + samePid + ",#{==:#{start_time}," + startTime.getAsLong() + "}}"
                : samePid;
    }

    /** Refuses to reach a tmux server that is not the one this handle was made against. */
    CommandResult guarded(ServerSnapshot snapshot, String command) {
        return guarded(snapshot, command, "");
    }

    CommandResult guarded(ServerSnapshot snapshot, String command, String input) {
        return guarded(snapshot, command, input, TmuxFeatures.Intent.literal(List.of()));
    }

    CommandResult guarded(ServerSnapshot snapshot, String command, String input, TmuxFeatures.Intent intent) {
        long pid = snapshot.serverPid()
                .orElseThrow(() -> new IllegalStateException("a live handle has no server process identity"));
        return guarded(pid, incarnation(pid, snapshot.serverStartTime()), command, input, intent);
    }

    CommandResult guarded(long pid, String condition, String command, String input) {
        return guarded(pid, condition, command, input, TmuxFeatures.Intent.literal(List.of()));
    }

    CommandResult guarded(long pid, String condition, String command, String input, TmuxFeatures.Intent intent) {
        String stale = "libtmux-stale-handle-" + pid;
        CommandResult result = server.cmd(
                List.of("if-shell", "-F", condition, command, stale),
                server.config().defaultTimeout(),
                input,
                intent);
        if (!result.succeeded() && result.stderr().stream().anyMatch(line -> line.contains(stale))) {
            throw new TargetGoneException("the tmux server this handle belonged to has ended");
        }
        return result;
    }

    /**
     * Runs a group only while {@code condition} is true in the context of {@code target}, and
     * {@code otherwise} in its place when it is not, or when tmux cut it short.
     *
     * @since 0.1.6
     */
    CommandResult guardedWhile(
            ServerSnapshot snapshot,
            String target,
            String condition,
            List<List<String>> commands,
            List<String> otherwise) {
        long pid = snapshot.serverPid()
                .orElseThrow(() -> new IllegalStateException("a live handle has no server process identity"));
        String stale = "libtmux-stale-handle-" + pid;
        String same = incarnation(pid, snapshot.serverStartTime());
        String refused =
                CommandStrings.stringify(List.of("if-shell", "-F", same, CommandStrings.stringify(otherwise), stale));
        CommandResult result = server.cmd(
                List.of(
                        "if-shell",
                        "-F",
                        "-t",
                        target,
                        "#{&&:" + same + "," + condition + "}",
                        CommandStrings.group(commands),
                        refused),
                server.config().defaultTimeout(),
                "",
                TmuxFeatures.Intent.literal(commands));
        if (!result.succeeded() && result.stderr().stream().anyMatch(line -> line.contains(stale))) {
            throw new TargetGoneException("the tmux server this handle belonged to has ended");
        }
        return result;
    }

    /** As {@link #guarded(ServerSnapshot, String, String)}, refused as well once the window has gone. */
    CommandResult run(ServerSnapshot snapshot, WindowContext expected, List<String> argv) {
        long pid = snapshot.serverPid()
                .orElseThrow(() -> new IllegalStateException("a live handle has no server process identity"));
        String target = expected.session().value() + ":" + expected.index().value();
        String stale = "libtmux-stale-winlink-" + pid + "-" + expected.window().value();
        String condition = "#{&&:" + incarnation(pid, snapshot.serverStartTime()) + ",#{==:#{window_id},"
                + expected.window().value() + "}}";
        CommandResult result = server.cmd(
                List.of("if-shell", "-F", "-t", target, condition, CommandStrings.stringify(argv), stale),
                server.config().defaultTimeout(),
                "",
                TmuxFeatures.Intent.literal(List.of(argv)));
        if (!result.succeeded() && result.stderr().stream().anyMatch(line -> line.contains(stale))) {
            throw new TargetGoneException("window " + expected.window() + " no longer exists here");
        }
        if (!result.succeeded()) {
            throw server.failed(argv.getFirst(), result);
        }
        return result;
    }

    /** Builds the server-side condition checking daemon incarnation and exact window link placement. */
    static String linkCondition(long pid, OptionalLong startTime, WindowContext expected) {
        return "#{&&:"
                + incarnation(pid, startTime)
                + ",#{&&:#{==:#{session_id},"
                + expected.session().value()
                + "},#{&&:#{==:#{window_index},"
                + expected.index().value()
                + "},#{==:#{window_id},"
                + expected.window().value()
                + "}}}}";
    }

    /**
     * Runs one or more commands atomically only if the server incarnation, exact window link
     * placement, and pane membership all match {@code expected} and {@code paneId}.
     */
    CommandResult runAtLink(
            ServerSnapshot snapshot,
            WindowContext expected,
            PaneId paneId,
            List<List<String>> commands,
            TmuxFeatures.Intent intent) {
        long pid = snapshot.serverPid()
                .orElseThrow(() -> new IllegalStateException("a live handle has no server process identity"));
        String target = expected.session().value() + ":" + expected.index().value();
        String stale = "libtmux-stale-link-" + pid + "-" + expected.window().value() + "-" + paneId.value();
        String outer = linkCondition(pid, snapshot.serverStartTime(), expected);
        String inner = "#{==:#{window_id}," + expected.window().value() + "}";
        String innerCommand = CommandStrings.stringify(
                List.of("if-shell", "-F", "-t", paneId.value(), inner, CommandStrings.group(commands), stale));
        CommandResult result = server.cmd(
                List.of("if-shell", "-F", "-t", target, outer, innerCommand, stale),
                server.config().defaultTimeout(),
                "",
                intent);
        if (!result.succeeded() && result.stderr().stream().anyMatch(line -> line.contains(stale))) {
            throw new TargetGoneException(
                    "pane " + paneId + " is no longer at " + expected.session() + ":" + expected.index());
        }
        if (!result.succeeded()) {
            throw server.failed(commands.getFirst().getFirst(), result);
        }
        return result;
    }

    /**
     * Runs commands atomically at the captured link only if the pane belongs to {@code expected} and
     * {@code pane_synchronized} is explicitly off ({@code 0}).
     */
    CommandResult runAtLinkUnsynchronized(
            ServerSnapshot snapshot,
            WindowContext expected,
            PaneId paneId,
            List<List<String>> commands,
            TmuxFeatures.Intent intent) {
        long pid = snapshot.serverPid()
                .orElseThrow(() -> new IllegalStateException("a live handle has no server process identity"));
        String target = expected.session().value() + ":" + expected.index().value();
        String stale = "libtmux-stale-link-" + pid + "-" + expected.window().value() + "-" + paneId.value();
        String synced = "libtmux-pane-synced-" + pid + "-" + paneId.value();
        String syncUnknown = "libtmux-pane-sync-unknown-" + pid + "-" + paneId.value();
        String outer = linkCondition(pid, snapshot.serverStartTime(), expected);
        String paneCheck = "#{==:#{window_id}," + expected.window().value() + "}";
        String syncOff = CommandStrings.stringify(List.of(
                "if-shell",
                "-F",
                "-t",
                paneId.value(),
                "#{==:#{pane_synchronized},0}",
                CommandStrings.group(commands),
                CommandStrings.stringify(List.of(
                        "if-shell", "-F", "-t", paneId.value(), "#{==:#{pane_synchronized},1}", synced, syncUnknown))));
        String innerCommand =
                CommandStrings.stringify(List.of("if-shell", "-F", "-t", paneId.value(), paneCheck, syncOff, stale));
        CommandResult result = server.cmd(
                List.of("if-shell", "-F", "-t", target, outer, innerCommand, stale),
                server.config().defaultTimeout(),
                "",
                intent);
        if (!result.succeeded()) {
            if (result.stderr().stream().anyMatch(line -> line.contains(stale))) {
                throw new TargetGoneException(
                        "pane " + paneId + " is no longer at " + expected.session() + ":" + expected.index());
            }
            if (result.stderr().stream().anyMatch(line -> line.contains(synced))) {
                throw new IllegalStateException(
                        "pane " + paneId + " has synchronize-panes enabled; refusing to run command");
            }
            if (result.stderr().stream().anyMatch(line -> line.contains(syncUnknown))) {
                throw new IllegalStateException(
                        "pane " + paneId + " did not report pane_synchronized; refusing to run command");
            }
            throw server.failed(commands.getFirst().getFirst(), result);
        }
        return result;
    }
}
