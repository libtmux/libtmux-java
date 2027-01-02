package io.github.libtmux;

import io.github.libtmux.ProgramExit.Unavailable;
import io.github.libtmux.ProgramExit.Unavailable.Reason;
import io.github.libtmux.catalog.Kind;
import io.github.libtmux.catalog.Operation;
import io.github.libtmux.exception.LibTmuxException;
import io.github.libtmux.exception.MalformedResponseException;
import io.github.libtmux.exception.ServerUnavailableException;
import io.github.libtmux.exception.TargetGoneException;
import io.github.libtmux.exception.UnsupportedFeatureException;
import io.github.libtmux.internal.CommandStrings;
import io.github.libtmux.internal.support.Capabilities;
import io.github.libtmux.snapshot.ServerSnapshot;
import io.github.libtmux.transport.CommandResult;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * A program running in a pane of its own, in a session made for it.
 *
 * <p>{@link Server#startProgram} makes one. Keep it in a try-with-resources statement: closing it
 * removes the program's pane, and its session with it unless something else has put a window or a
 * pane there. Until then {@link #awaitExit} reports how the program ended, {@link #screen} reads
 * what it drew, {@link #pane} takes input, and {@link #terminate} asks it to stop.
 *
 * <pre>{@code
 * // Given: Server server
 * try (Program watch = server.startProgram(ProgramSpec.builder("tail").args("-f", "/dev/null").build())) {
 *     ProgramExit exit = watch.awaitExit(Duration.ofSeconds(1));
 *     if (exit instanceof ProgramExit.TimedOut) {
 *         exit = watch.terminate(Duration.ofSeconds(5));
 *     }
 *     List<String> rows = watch.screen().rows();
 * }
 * }</pre>
 *
 * <p>The pane keeps the program's exit status after it ends, so a program that finishes before the
 * first wait is still reported. Several threads can wait on one program. Leave the pane's process
 * to the program: after something else respawns the pane, its end is no longer this program's, and
 * a wait reports {@link ProgramExit.Unavailable.Reason#PROCESS_REPLACED} whether the replacement
 * still runs or has ended, {@link #screen} refuses, and {@link #close} leaves the pane to it. Once
 * one of them has found that out, they all keep to it.
 *
 * <p>On tmux 3.8 and later, if a user's hook (such as a {@code pane-died} hook running
 * {@code respawn-pane} with no command) runs the program a second time and that run ends on a
 * reused terminal name before a look sees it running, the second run's exit and rows can be
 * reported and its pane removed
 * (<a href="https://github.com/libtmux/libtmux-java/issues/385">issue 385</a>). On 3.8 itself (not
 * 3.8b), a respawn that empties the pane can be missed in the same cases.
 *
 * <p>Defaults: 2,000 screen rows, 1 MiB UTF-8 bytes, tmux's default terminal size, 50 ms poll
 * interval, 500 ms end grace, 5 s mark wait, and at least 10 s per cleanup step. The server host
 * needs {@code /usr/bin/env} and {@code /bin/sh}; see {@link ProgramSpec} for inherited
 * environment details. Tested on Linux only; macOS is untested (no CI job runs {@code Program}
 * there) and Windows/ConPTY is unsupported. On tmux 3.5 through 3.7c, stopping any client while a
 * user's printing or failing {@code run-shell} hook runs can end the tmux server; this library
 * never stops a client on an internal timeout, so only a caller-supplied deadline, cancellation,
 * or process exit can trigger it.
 *
 * @since 0.1.6
 */
public final class Program implements AutoCloseable {

    /**
     * How long a start waits for its mark to be in the pane's history. A start that goes on without it
     * reports every screen as one that can lack rows.
     */
    private static final Duration MARK_WAIT = Duration.ofSeconds(5);

    /**
     * The window and the height of the program's terminal, and what changes when a client can have made
     * it another height in between: "Rows can go from a pane without a trace" in
     * {@code docs/internals/tmux-behaviour.md}. {@link #sizedBy} tells of {@code resize-window}.
     */
    private static final String TERMINAL =
            "#{window_id}/#{pane_height}/#{window_linked_sessions}/#{session_last_attached}";

    /**
     * The first release whose panes have a {@code pane-created} hook, and the first that names no
     * process for a pane whose terminal has closed: "Telling a respawned pane from the program's" in
     * {@code docs/internals/tmux-behaviour.md}.
     */
    private static final TmuxVersion PANE_CREATED_HOOK_SINCE = new TmuxVersion(3, 8, "");

    /** Set by that hook on a pane that has been respawned since the program started. */
    private static final String RESPAWNED = "@libtmux-program-respawned";

    /**
     * How often a step is sent again when tmux may have cut short the condition it is behind: "A slow
     * reply is cut short and still succeeds" in {@code docs/internals/tmux-behaviour.md}.
     */
    private static final int TIMES_AGAIN = 4;

    /**
     * The least time a removal is given for each step, since the deadline of the server's own may be
     * what has just ended a start.
     */
    private static final Duration REMOVAL = Duration.ofSeconds(10);

    /** Starts what is printed in place of a command whose condition was false, or cut short. */
    private static final String NOT_DONE = "libtmux-program-not-done";

    /**
     * How long a pane may be dead with no exit status before the status is called missing, and how
     * long its terminal may stay open after the status is known before the wait ends anyway.
     *
     * <p>tmux marks the pane dead when its terminal closes and records the status when it reaps the
     * child, and the two arrive in either order a moment apart. Something the program started can
     * keep the terminal open for as long as it runs.
     */
    private static final Duration END_GRACE = Duration.ofMillis(500);

    private final Server server;
    private final Pane pane;
    private final String pid;
    /** A tmux condition that is true while the pane is this program's. */
    private final String held;

    /** What the first row of the pane's history holds until tmux has dropped a row. */
    private final String mark;

    /** What {@link #TERMINAL} and {@link #sizedBy} said when the program started. */
    private final String terminal;

    private final int screenRows;
    private final int screenBytes;
    private final AtomicBoolean exitCollected = new AtomicBoolean();

    /**
     * Whether tmux has said that the pane holds another process. Kept, because from 3.8 on tmux can
     * show that process as the program's once it has ended.
     */
    private final AtomicBoolean replaced = new AtomicBoolean();

    private boolean closed;

    /**
     * The owner of the program that the start {@code token} runs as process {@code pid} of
     * {@code pane}, in the terminal {@code tty} that was {@code terminal}.
     */
    Program(Server server, Pane pane, String token, String pid, String tty, String terminal, ProgramSpec spec) {
        // Both are written into the formats sent for this program, and the number into the kill command.
        if (pid.isEmpty() || !pid.chars().allMatch(digit -> digit >= '0' && digit <= '9')) {
            throw new MalformedResponseException("tmux did not report the program's process as a number");
        }
        if (!tty.matches("[A-Za-z0-9/._-]+")) {
            throw new MalformedResponseException("tmux did not report the program's terminal by its name");
        }
        this.server = server;
        this.pane = pane;
        this.pid = pid;
        this.held = held(token, pid, tty);
        this.mark = mark(token);
        this.terminal = terminal;
        this.screenRows = spec.screenRows();
        this.screenBytes = spec.screenBytes();
    }

    /** {@link Server#startProgram}'s implementation. */
    static Program start(Server server, ProgramSpec spec) {
        Objects.requireNonNull(spec, "spec");
        ServerSnapshot daemon = listed(server::snapshot);
        String name = "libtmux-program-" + UUID.randomUUID();
        // Not the name, which a user's hook on the new session can put into a pane of the user's.
        String token = "libtmux-start-" + UUID.randomUUID();
        // A word of its own, so that no pane that quotes this one's command can pass for the program's,
        // and again at the end, for runs.
        List<String> placeholder = by(token + "-holder", "/bin/sh", "-c", holder(token), token);
        String waiting = runs(placeholder);
        SessionSpec.Builder holder = SessionSpec.builder()
                .named(name)
                .environment(spec.environment())
                .running(placeholder.toArray(String[]::new));
        spec.size().ifPresent(holder::sized);

        AtomicReference<@Nullable PaneId> named = new AtomicReference<>();
        try {
            TmuxVersion running = server.version(daemon);
            // By its id from here on, and not through the session: a user's hook on new-session can
            // open another pane or window there, and the session's active pane is then that one.
            PaneId paneId = created(server, daemon, token, holder.build().argv(token + ",#{pane_id},."));
            String target = paneId.value();
            // Verify this start's placeholder before waiting on its mark or recording the pane as
            // ours: a command-error hook can print the start's row for another pane.
            whileWaiting(
                    server,
                    daemon,
                    paneId,
                    waiting,
                    token,
                    false,
                    List.of(
                            List.of("set-option", "-p", "-t", target, "remain-on-exit", "on"),
                            // Empty, or tmux writes "Pane is dead" over the program's last rows.
                            List.of("set-option", "-p", "-t", target, "remain-on-exit-format", ""),
                            List.of("display-message", "-p", "-t", target, token + ",#{pane_id},,.")));
            named.set(paneId);
            awaitMark(server, daemon, target);

            // Always through env: tmux gives a command of one word to the default shell as a command
            // line, and its own child exits 1 in silence when it cannot run a program.
            List<String> spawn = new ArrayList<>(List.of("respawn-pane", "-k", "-t", target, "--"));
            spawn.addAll(by(token));
            spec.directory()
                    .ifPresent(directory -> spawn.addAll(List.of(
                            "/bin/sh",
                            "-c",
                            "cd -- \"$1\" || exit 125; shift; exec \"$@\"",
                            "sh",
                            directory.toString(),
                            "/usr/bin/env",
                            "--")));
            // The session was given them too, but tmux puts its own over some of those, such as TERM and
            // PATH, and the sh above can leave out or change any.
            spec.environment().forEach((variable, value) -> spawn.add(variable + "=" + value));
            if (spec.executable().indexOf('=') >= 0) {
                // env would read it as one more variable.
                spawn.addAll(List.of("/bin/sh", "-c", "exec \"$@\"", "sh"));
            }
            spawn.add(spec.executable());
            spawn.addAll(spec.arguments());

            // A step of their own: a user's hook can wait after each, and tmux checks the placeholder
            // right before it replaces it.
            List<List<String>> commands = new ArrayList<>();
            commands.add(spawn);
            if (Capabilities.PROGRAM_OUTPUT_UNREAD_AT_EXIT.affects(running)) {
                // One that a user's hook has opened does as well, and would be closed by another.
                commands.add(List.of(
                        "if-shell",
                        "-F",
                        "-t",
                        target,
                        "#{==:#{pane_pipe},0}",
                        CommandStrings.stringify(List.of("pipe-pane", "-O", "-t", target, "exec cat >/dev/null"))));
            }
            // From 3.8 this has to follow respawn-pane, which runs no hook that could wait: the pane
            // names no process once the program has ended.
            commands.add(List.of(
                    "display-message",
                    "-p",
                    "-t",
                    target,
                    token + ",#{pane_id},#{pane_pid},#{pane_tty}," + TERMINAL + ",."));
            if (running.atLeast(PANE_CREATED_HOOK_SINCE)) {
                // tmux looks a hook up when the process starts and runs it later, in a queue that a
                // user's hook can hold. Set after the program has started, it can only be late.
                commands.add(List.of(
                        "set-hook",
                        "-p",
                        "-t",
                        target,
                        "pane-created",
                        CommandStrings.stringify(List.of("set-option", "-p", RESPAWNED, "1"))));
            }
            commands.add(sizedBy(target));
            List<String> answer = whileWaiting(server, daemon, paneId, waiting, token, true, commands);
            String[] started = answer.getFirst().split(",", 3);
            String terminal = terminal(started[2], answer.subList(1, answer.size()));
            ServerSnapshot fresh = listed(() -> server.refresh(daemon));
            Pane pane = fresh.panes().stream()
                    .filter(state -> state.id().equals(paneId))
                    .findFirst()
                    .map(state -> new Pane(server, fresh, state))
                    .orElseThrow(() -> new TargetGoneException("the program's pane is already gone"));
            return new Program(server, pane, token, started[0], started[1], terminal, spec);
        } catch (RuntimeException failure) {
            try {
                toItsEnd(server, patient -> removeStarted(patient, daemon, waiting, token, named.get()));
            } catch (RuntimeException cleanup) {
                failure.addSuppressed(
                        new IllegalStateException("could not remove the program's session " + name, cleanup));
            }
            throw failure;
        }
    }

    /**
     * What holds the pane until the program replaces it, so that the pane's options are set before the
     * program can end. It first puts a blank cell of this start's own colour into the pane's history,
     * where it stays above the program's rows: {@code respawn-pane} clears only what is shown. A
     * warning that {@code sh} printed is deleted before, or it would go there too, and one of
     * {@code sleep} would push blank rows there.
     */
    private static String holder(String token) {
        return "printf '\\033[H\\033[10000M\\033[" + mark(token)
                + " \\033[m\\033[10000;1H\\n'; exec sleep 2147483647 2>/dev/null";
    }

    /** The end of the escape sequence that gives a start's mark its colour. */
    private static String mark(String token) {
        int colour = token.hashCode();
        return "38;2;" + (colour >> 16 & 255) + ";" + (colour >> 8 & 255) + ";" + (colour & 255) + "m";
    }

    /** That command, started in a way that {@link #startedAs} tells from every other. */
    private static List<String> by(String token, String... command) {
        // No variable has that name, so taking it away changes nothing.
        List<String> started = new ArrayList<>(List.of("/usr/bin/env", "-u", token, "--"));
        started.addAll(List.of(command));
        return started;
    }

    private static void awaitMark(Server server, ServerSnapshot daemon, String target) {
        List<String> asked =
                List.of("display-message", "-p", "-t", target, "#{pane_id},#{history_size},#{history_limit},.");
        long deadline = System.nanoTime() + MARK_WAIT.toNanos();
        // A limit of 0 keeps no history for it to be in.
        while (again(() -> server.cmd(daemon, asked)).stdout().stream()
                        .anyMatch(line -> line.startsWith(target + ",0,") && !line.endsWith(",0,0,."))
                && System.nanoTime() - deadline < 0) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
        }
    }

    /**
     * Prints the window's own {@code window-size}, and nothing while it has none. {@code resize-window}
     * sets it, and {@code #{window-size}} would read the same where the user's own default is
     * {@code manual}.
     */
    private static List<String> sizedBy(String target) {
        return List.of("show-options", "-w", "-v", "-t", target, "window-size");
    }

    /** What {@link #TERMINAL} said, with what {@link #sizedBy} printed after it. */
    private static String terminal(String said, List<String> sizedBy) {
        return said + "/" + String.join("/", sizedBy);
    }

    /**
     * Runs the command that makes the program's pane and prints the start's row of it, and returns the
     * pane that the row names.
     *
     * <p>A user's hook can run a job that prints into this answer and sets its exit status, or print
     * the row once more, for a pane of the user's: "A hook's job answers for the command it follows"
     * in {@code docs/internals/tmux-behaviour.md}. So the row decides, its end shows that tmux did not
     * cut it short, and where there are two that differ, none is taken.
     */
    private static PaneId created(Server server, ServerSnapshot daemon, String token, List<String> command) {
        List<List<String>> commands = List.of(command);
        CommandResult sent = again(() -> server.tryTogether(daemon, commands));
        List<String> rows = sent.stdout().stream()
                .filter(line -> line.startsWith(token + ","))
                .distinct()
                .toList();
        if (rows.size() == 1 && rows.getFirst().matches(token + ",%[0-9]+,\\.")) {
            return new PaneId(rows.getFirst()
                    .substring(token.length() + 1, rows.getFirst().length() - 2));
        }
        throw rows.size() > 1
                ? new MalformedResponseException("tmux named the program's pane in two ways: a hook prints it too")
                : unanswered(server, commands, sent);
    }

    /**
     * Runs a group while that pane holds the placeholder, and returns what the start's row, which the
     * group prints, says after the pane's id, then the lines printed after that row.
     *
     * <p>The pane can be another one's: a hook can have printed the row that named it, and tmux nothing
     * in place of its own.
     *
     * @param waiting a tmux condition that is true while the pane holds the placeholder
     * @param proven whether an earlier step already proved this pane held this start's placeholder;
     *     when false, a refusal must not name the foreign pane as the program's
     * @throws TargetGoneException if it holds something else, and the group has not run
     */
    private static List<String> whileWaiting(
            Server server,
            ServerSnapshot daemon,
            PaneId pane,
            String waiting,
            String token,
            boolean proven,
            List<List<String>> group) {
        String row = token + "," + pane.value() + ",";
        for (int left = TIMES_AGAIN; ; left--) {
            CommandResult sent = again(() ->
                    server.tryTogether(daemon, pane.value(), sure(in(pane, waiting)), group, whose(pane, waiting)));
            List<String> said = sent.stdout().stream()
                    .dropWhile(line -> !line.startsWith(row) || !whole(line))
                    .toList();
            if (!said.isEmpty()) {
                List<String> wanted = new ArrayList<>(said);
                wanted.set(
                        0,
                        said.getFirst().substring(row.length(), said.getFirst().length() - 2));
                return wanted;
            }
            if (othersHold(pane, sent.stdout())) {
                throw proven
                        ? new TargetGoneException(
                                "pane " + pane.value() + ", which tmux named for the program, holds something else")
                        : new TargetGoneException(
                                "tmux did not confirm the program's pane; another pane holds what it named");
            }
            if (left == 0 || sent.stdout().stream().noneMatch(line -> line.startsWith(NOT_DONE))) {
                throw unanswered(server, group, sent);
            }
        }
    }

    private static LibTmuxException unanswered(Server server, List<List<String>> commands, CommandResult sent) {
        return sent.succeeded()
                ? new MalformedResponseException("tmux did not report the program's pane and process")
                : server.failedTogether(commands, sent);
    }

    /**
     * The program's pane, for sending input and for reads {@link #screen} does not cover.
     *
     * <p>A pure read. The pane belongs to this program: closing the program removes it. On tmux
     * before 3.7 the pane is piped, which is what makes tmux look for the program's last output
     * there, so {@link Pane#pipeTo} takes that pipe's place and {@link Pane#stopPiping} removes it. A
     * pipe that a user's hook opened as the session was made is kept instead. The pane's history starts
     * with a blank row that the start leaves for {@link #screen}, which tells by it that tmux has
     * dropped none.
     */
    @Operation(Kind.CAPTURED)
    public Pane pane() {
        return pane;
    }

    /**
     * Waits for the program to end, and leaves it alone.
     *
     * <p>A deadline or an interrupt ends this wait only. The program keeps running until it ends,
     * {@link #terminate} stops it, or {@link #close} removes it.
     *
     * <p>The end is the program's own. Something it started can go on and hold its terminal open, and
     * the wait then gives tmux half a second to read what the program wrote. While the pane is piped
     * to a command, the wait goes on until the terminal is closed or the timeout has passed, and then
     * reports the exit, because closing the program cuts off what tmux has not written to that command.
     *
     * <p>A tmux before 3.6 can miss a program's exit. On one, the first wait that finds the program's
     * terminal closed and no exit status recorded has tmux run a single {@code sh} job, once for the
     * program however many waits follow. tmux records the status when that job ends.
     *
     * @param timeout how long to wait, tmux's own answers included; zero looks once, and gives tmux
     *     a quarter of a second to answer
     * @return the exit status or signal, {@link ProgramExit.TimedOut} when the deadline came first,
     *     or why the program's end cannot be read
     * @throws IllegalArgumentException if the timeout is negative
     * @throws InterruptedException if this thread is interrupted while waiting
     * @throws LibTmuxException if tmux cannot be asked for a reason other than the server or the pane
     *     being gone
     */
    @Operation(Kind.WAIT)
    public ProgramExit awaitExit(Duration timeout) throws InterruptedException {
        Unavailable statusMissing = new Unavailable(Reason.STATUS_MISSING);
        // Ends in a mark, which an answer that tmux cut short does not.
        String state = "#{pane_id},#{?pane_dead,1,#{?pane_pipe,pipe,0}}," + held
                + ",#{pane_dead_status},#{pane_dead_signal},.";
        AtomicReference<ProgramExit> seen = new AtomicReference<>(new ProgramExit.TimedOut());
        AtomicLong endedSince = new AtomicLong();
        PaneWait.Ended ended;
        try {
            ended = PaneWait.awaitCondition(
                    pane,
                    bounded -> {
                        if (replaced.get()) {
                            seen.set(knownOr(seen.get(), Reason.PROCESS_REPLACED));
                            return true;
                        }
                        CommandResult sent;
                        try {
                            sent = again(() -> bounded.server()
                                    .cmd(
                                            bounded.snapshot(),
                                            List.of(
                                                    "display-message",
                                                    "-p",
                                                    "-t",
                                                    bounded.id().value(),
                                                    "--",
                                                    state)));
                        } catch (TargetGoneException | UnsupportedFeatureException another) {
                            // A pane that is gone does not fail here, so another server has answered.
                            seen.set(knownOr(seen.get(), Reason.SERVER_GONE));
                            return true;
                        }
                        String answer = stateLine(pane.id(), sent.stdout());
                        if (answer == null) {
                            if (!sent.succeeded() && sent.stdout().isEmpty()) {
                                throw bounded.server().failed("display-message", sent);
                            }
                            return false;
                        }
                        ProgramExit exit = exitOf(pane.id(), answer);
                        if (exit == null) {
                            return false;
                        }
                        boolean missing = exit.equals(statusMissing);
                        if (exit instanceof Unavailable why && !missing) {
                            if (why.reason() == Reason.PROCESS_REPLACED) {
                                replaced.set(true);
                            }
                            seen.set(knownOr(seen.get(), why.reason()));
                            return true;
                        }
                        boolean first = seen.getAndSet(exit) instanceof ProgramExit.TimedOut;
                        if (!missing && paneDead(answer)) {
                            return true;
                        }
                        // Half of the end is there. The other half, or the last rows, can follow.
                        long now = System.nanoTime();
                        if (first) {
                            endedSince.set(now);
                            if (missing) {
                                collectExitIfMissed(bounded);
                            }
                        }
                        return now - endedSince.get() >= END_GRACE.toNanos() && !piped(answer);
                    },
                    timeout,
                    PaneWait.POLL,
                    true,
                    System::nanoTime,
                    TimeUnit.NANOSECONDS::sleep);
        } catch (TargetGoneException | ServerUnavailableException gone) {
            return knownOr(seen.get(), Reason.SERVER_GONE);
        }
        // A deadline that finds half of the end reports that half, not a running program.
        return switch (ended) {
            case SIGNALLED, TIMED_OUT -> seen.get();
            case SERVER_GONE -> knownOr(seen.get(), Reason.SERVER_GONE);
            case PANE_GONE -> knownOr(seen.get(), Reason.PANE_GONE);
        };
    }

    /** The end that was read before the pane or the server went, or why there is none. */
    private static ProgramExit knownOr(ProgramExit seen, Reason why) {
        return seen instanceof ProgramExit.Exited || seen instanceof ProgramExit.Signalled
                ? seen
                : new Unavailable(why);
    }

    /**
     * Has a tmux that can miss a program's exit run a child of its own, once for this program.
     *
     * <p>tmux collects every child that has exited when any one of them ends, so the job's end
     * records the program's status. One job is enough, whichever wait sends it: tmux can miss an
     * exit only before it marks the pane dead, and the pane is dead. The job is sh whatever the
     * server's default shell is, and how it ends does not matter.
     */
    private void collectExitIfMissed(Pane bounded) {
        if (Capabilities.PROGRAM_EXIT_MISSED.affects(server.version(bounded.snapshot()))
                && exitCollected.compareAndSet(false, true)) {
            server.cmd(
                    bounded.snapshot(),
                    List.of("run-shell", "-b", "-t", bounded.id().value(), "/bin/sh -c :"));
        }
    }

    /**
     * Picks the single complete state row for {@code pane} (or the empty-id row tmux prints for a
     * pane that is gone), ignoring lines a user's {@code after-display-message} hook printed.
     *
     * @return the row, or null when none or two distinct rows match
     */
    static @Nullable String stateLine(PaneId pane, List<String> lines) {
        List<String> matching = lines.stream()
                .filter(line -> whole(line)
                        && (line.startsWith(pane.value() + ",") || line.startsWith(","))
                        && line.substring(0, line.length() - 2).split(",", -1).length == 5)
                .distinct()
                .toList();
        return matching.size() == 1 ? matching.getFirst() : null;
    }

    /**
     * Reads one answer about the pane: its id, whether it is dead, or else piped to a command, whether
     * it is the program's, the exit status, the signal and a mark at the end.
     *
     * @return how the program ended, or null while it is still running, and when the answer is cut
     *     short or about another pane, which calls for another look
     */
    static @Nullable ProgramExit exitOf(PaneId pane, String state) {
        // From 3.7 tmux stops expanding a format after 100 ms and reports success.
        if (!whole(state)) {
            return null;
        }
        String[] fields = state.substring(0, state.length() - 2).split(",", -1);
        if (fields.length != 5) {
            throw new MalformedResponseException("tmux did not report the program's state: " + state);
        }
        // display-message does not fail on a pane that is gone: it expands the format against nothing.
        if (fields[0].isEmpty()) {
            return new Unavailable(Reason.PANE_GONE);
        }
        // A user's hook can print this answer for another pane, and tmux nothing for this one.
        if (!fields[0].equals(pane.value())) {
            return null;
        }
        if (!fields[2].equals("1")) {
            return new Unavailable(Reason.PROCESS_REPLACED);
        }
        // Before whether the pane is dead: it is not while something else holds the terminal open.
        if (!fields[3].isEmpty()) {
            try {
                return new ProgramExit.Exited(Integer.parseInt(fields[3]));
            } catch (NumberFormatException notAStatus) {
                throw new MalformedResponseException("tmux reported an exit status that is not a number", notAStatus);
            }
        }
        if (!fields[4].isEmpty()) {
            return new ProgramExit.Signalled(fields[4]);
        }
        return paneDead(state) ? new Unavailable(Reason.STATUS_MISSING) : null;
    }

    private static boolean paneDead(String state) {
        return state.split(",", 3)[1].equals("1");
    }

    private static boolean piped(String state) {
        return state.split(",", 3)[1].equals("pipe");
    }

    /**
     * Sends the program {@code SIGTERM}, then waits for it to end as {@link #awaitExit} does.
     *
     * <p>tmux runs {@code kill} itself, so the signal reaches the program wherever the server runs.
     * It goes to the program alone, not to processes the program started, and only while the pane
     * still runs it: a program that has already ended is reported and not signalled again. The
     * server's host shows, in {@code /proc} or through {@code ps}, that the process is one tmux
     * started; where it has neither, no signal is sent and this is {@link ProgramExit.TimedOut}.
     *
     * @param timeout how long to wait for the program to end after the signal
     * @return the signal or the exit status the program ended with, or {@link ProgramExit.TimedOut}
     *     when it outlived the wait, which a program that ignores the signal does
     * @throws IllegalArgumentException if the timeout is negative
     * @throws InterruptedException if this thread is interrupted while waiting
     * @throws LibTmuxException if tmux refuses to send the signal to a program that is still running
     */
    @Operation(Kind.MUTATION)
    public ProgramExit terminate(Duration timeout) throws InterruptedException {
        Objects.requireNonNull(timeout, "timeout");
        if (timeout.isNegative()) {
            throw new IllegalArgumentException("timeout is negative: " + timeout);
        }
        // A reaped child's number can belong to another process. So the pane must still hold this
        // program with no status recorded, and the process must be a child of the tmux server, since
        // from 3.8 a respawn can leave a pane that names no process and has no status either. The job
        // runs in sh whatever the server's default shell is.
        String running = "#{&&:" + held + ",#{&&:#{==:#{pane_dead_status},},#{==:#{pane_dead_signal},}}}";
        String kill = CommandStrings.stringify(List.of("run-shell", "-b", "/bin/sh -c '" + killOwnChild(pid) + "'"));
        for (int left = TIMES_AGAIN; ; left--) {
            if (replaced.get()) {
                return awaitExit(timeout);
            }
            CommandResult sent;
            try {
                sent = again(() -> when(server, pane.snapshot(), pane.id(), running, kill, held));
            } catch (TargetGoneException | ServerUnavailableException | UnsupportedFeatureException gone) {
                return new Unavailable(Reason.SERVER_GONE);
            } catch (LibTmuxException failure) {
                throw Server.unlessInterrupted("pane " + pane.id().value(), failure);
            }
            if (done(sent)) {
                return awaitExit(timeout);
            }
            if (othersHold(pane.id(), sent.stdout())) {
                replaced.set(true);
            }
            ProgramExit now = awaitExit(Duration.ZERO);
            if (!(now instanceof ProgramExit.TimedOut)) {
                return now;
            }
            if (!sent.succeeded()) {
                LibTmuxException refused = server.failed("if-shell", sent);
                if (refused instanceof ServerUnavailableException) {
                    return new Unavailable(Reason.SERVER_GONE);
                }
                throw refused;
            }
            if (left == 0) {
                throw new MalformedResponseException("tmux did not say whether the pane still runs the program");
            }
        }
    }

    /**
     * Reads what the program has drawn, within the bounds its {@link ProgramSpec} set.
     *
     * <p>Works after the program ends, because the pane is kept until {@link #close}.
     *
     * @throws TargetGoneException if something else has respawned the pane, whose rows are then not
     *     this program's
     * @throws LibTmuxException if the pane or the server is gone
     */
    @Operation(Kind.READ)
    public ProgramScreen screen() {
        if (replaced.get()) {
            throw replaced();
        }
        // One row more than the bound, so rows left above it are known to exist.
        CaptureSpec.Builder newest = CaptureSpec.builder();
        CaptureSpec rows = screenRows >= Integer.MAX_VALUE - 1
                ? newest.fromStartOfHistory().build()
                : newest.from(-(screenRows + 1)).build();
        String target = pane.id().value();
        ServerSnapshot daemon = pane.snapshot();
        List<String> look = List.of(
                "display-message",
                "-p",
                "-t",
                target,
                "#{pane_id}," + held + "," + TERMINAL + ",#{history_size},#{alternate_on},.");
        // One group, and yet the pane can change between two commands of it, where a user's hook waits.
        // So the pane is looked at on both sides of the rows, and its first row, which has the mark
        // while tmux has dropped none, is read after them.
        List<String> read = again(() -> server.runTogether(
                        daemon,
                        List.of(
                                look,
                                rows.argv(target, server.version(daemon)),
                                // No history is as long as this bound, and tmux then ends at the first row.
                                List.of(
                                        "capture-pane",
                                        "-p",
                                        "-e",
                                        "-t",
                                        target,
                                        "-S",
                                        "-",
                                        "-E",
                                        Integer.toString(-Integer.MAX_VALUE)),
                                look,
                                sizedBy(target))))
                .stdout();
        int last = read.size() - 1;
        while (last > 2 && !read.get(last).startsWith(target + ",")) {
            last--;
        }
        if (last <= 2) {
            throw new MalformedResponseException("tmux did not report the program's pane around its rows");
        }
        String[] before = looked(read.getFirst());
        String[] after = looked(read.get(last));
        if (!before[1].equals("1") || !after[1].equals("1")) {
            replaced.set(true);
            throw replaced();
        }
        boolean marked = read.get(last - 1).contains(mark);
        List<String> drawn = read.subList(1, last - 1);
        // The mark is above the program's first row, and not the program's.
        if (marked
                && Long.parseLong(before[3]) <= screenRows + 1L
                && drawn.getFirst().isEmpty()) {
            drawn = drawn.subList(1, drawn.size());
        }
        while (!drawn.isEmpty() && drawn.getLast().isEmpty()) {
            drawn = drawn.subList(0, drawn.size() - 1);
        }
        ProgramScreen kept = ProgramScreen.bounded(drawn, screenRows, screenBytes);
        boolean complete = marked
                && Arrays.equals(before, after)
                && after[4].equals("0")
                && terminal(after[2], read.subList(last + 1, read.size())).equals(terminal);
        return complete ? kept : new ProgramScreen(kept.rows(), true);
    }

    /**
     * Splits one look at the pane: its id, whether it is the program's, {@link #TERMINAL}, the size of
     * its history, and whether the program is on the alternate screen.
     */
    private String[] looked(String line) {
        String[] said = line.split(",", -1);
        if (said.length != 6
                || !said[5].equals(".")
                || !said[0].equals(pane.id().value())) {
            throw new MalformedResponseException("tmux did not report the program's pane around its rows");
        }
        return said;
    }

    private static TargetGoneException replaced() {
        return new TargetGoneException("the program's pane no longer holds the program");
    }

    /**
     * Removes the pane this program runs in, wherever it is by then, unless something else has
     * respawned it.
     *
     * <p>tmux removes a window with its last pane and a session with its last window, so a program
     * that had its session to itself leaves nothing. A window or pane that something else put in that
     * session, a hook of the server's among them, stays and keeps the session. A pane that something
     * else respawned holds that process and not this program, so it stays too, with the options this
     * program's start gave it.
     *
     * <p>tmux hangs up the program's terminal and sends nothing else. A program that ignores
     * {@code SIGHUP}, or that has outlived the close of its terminal, runs on: call
     * {@link #terminate} first to end it, or to see it end. A command that the pane is piped to loses
     * what tmux has not written to it, unless {@link #awaitExit} saw the end first. An interrupt,
     * before or meanwhile, does not stop the removal, and is left set. Each step is given ten seconds,
     * or the server's own timeout if that is longer. Does nothing when the pane or the server is
     * already gone, or another server answers in its place. Idempotent.
     *
     * @throws LibTmuxException if tmux refuses to remove a pane that is still there, or does not
     *     answer; a suppressed exception names the pane
     */
    @Operation(Kind.LIFECYCLE)
    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        try {
            if (!replaced.get()) {
                toItsEnd(server, patient -> {
                    if (!removePane(patient, pane.snapshot(), pane.id(), held)) {
                        replaced.set(true);
                    }
                });
            }
        } catch (LibTmuxException failure) {
            failure.addSuppressed(new IllegalStateException(
                    "could not remove the program's pane " + pane.id().value()));
            throw failure;
        }
        closed = true;
    }

    /**
     * Runs a removal, which can be repeated, again for each interrupt that stopped it, and leaves the
     * interrupt set.
     */
    private static void toItsEnd(Server server, Consumer<Server> removal) {
        Duration own = server.config().defaultTimeout();
        Server patient = server.within(own.compareTo(REMOVAL) < 0 ? REMOVAL : own);
        boolean interrupted = false;
        try {
            while (true) {
                interrupted |= Thread.interrupted();
                try {
                    removal.accept(patient);
                    return;
                } catch (LibTmuxException stopped) {
                    // A transport reports an interrupt as a failure and sets it again.
                    if (!Thread.currentThread().isInterrupted()) {
                        throw stopped;
                    }
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * Removes what a start that failed had made.
     *
     * @param waiting a tmux condition that is true of a pane that holds the placeholder
     * @param named the pane that tmux named for it, or null when the start did not get that far
     * @throws IllegalStateException if the pane it may have made cannot be told from another's, or
     *     holds something else, and so was left
     */
    private static void removeStarted(
            Server server, ServerSnapshot daemon, String waiting, String token, @Nullable PaneId named) {
        List<PaneId> made;
        try {
            made = named != null ? List.of(named) : candidates(server, daemon, waiting);
        } catch (TargetGoneException | ServerUnavailableException | UnsupportedFeatureException gone) {
            return;
        }
        if (made.size() > 1) {
            // A user's hook has opened a pane with the same command.
            throw new IllegalStateException("one of these panes is the program's, and was left: "
                    + made.stream().map(PaneId::value).collect(Collectors.joining(", ")));
        }
        for (PaneId pane : made) {
            if (!removePane(server, daemon, pane, "#{||:" + waiting + "," + startedAs(token) + "}")) {
                throw new IllegalStateException(
                        "pane " + pane.value() + ", which tmux named for the program, holds something else");
            }
        }
    }

    /** The panes that hold the placeholder, by that condition. */
    private static List<PaneId> candidates(Server server, ServerSnapshot daemon, String waiting) {
        List<String> panes = List.of("list-panes", "-a", "-F", waiting + ",#{pane_id},.");
        CommandResult listed = again(() -> server.cmd(daemon, panes));
        for (int left = TIMES_AGAIN; left > 0 && !listed.stdout().stream().allMatch(Program::whole); left--) {
            listed = again(() -> server.cmd(daemon, panes));
        }
        List<PaneId> made = listed.stdout().stream()
                .filter(row -> row.startsWith("1,%") && whole(row))
                .map(row -> new PaneId(row.substring(2, row.length() - 2)))
                .distinct()
                .toList();
        if (made.isEmpty() && !listed.succeeded()) {
            throw server.failed("list-panes", listed);
        }
        return made;
    }

    /**
     * By the pane's id and not by its session, which others can add to and the pane can leave.
     *
     * @param ours a tmux condition that is true while the pane is this program's to remove
     * @return false if the pane is there and another's, and so was left
     */
    private static boolean removePane(Server server, ServerSnapshot daemon, PaneId pane, String ours) {
        String kill = CommandStrings.stringify(List.of("kill-pane", "-t", pane.value()));
        for (int left = TIMES_AGAIN; ; left--) {
            LibTmuxException refused = new MalformedResponseException("tmux did not say whose the program's pane is");
            try {
                CommandResult sent = again(() -> when(server, daemon, pane, ours, kill, ours));
                if (done(sent)) {
                    return true;
                }
                if (!sent.succeeded()) {
                    refused = server.failed("kill-pane", sent);
                }
                if (refused instanceof ServerUnavailableException) {
                    return true;
                }
                // A hook's job that failed is reported as this command's failure, and a condition that
                // was cut short is false, so the pane decides. One that is gone prints no id.
                List<String> said = new ArrayList<>(sent.stdout());
                said.addAll(again(() -> server.cmd(daemon, whose(pane, ours))).stdout());
                if (othersHold(pane, said)) {
                    return false;
                }
                if (said.contains(NOT_DONE + ",,0,.")) {
                    return true;
                }
            } catch (TargetGoneException | ServerUnavailableException | UnsupportedFeatureException gone) {
                // Nothing of this program is on whatever answers now.
                return true;
            }
            if (left == 0) {
                throw refused;
            }
        }
    }

    /**
     * A tmux condition: the pane holds that process, running or ended, and nothing has respawned it.
     * A pane keeps the command it was last started with and the name of its last terminal, and from
     * 3.8 its process only until the terminal closes.
     */
    private static String held(String token, String pid, String tty) {
        String process = "#{||:#{==:#{pane_pid}," + pid + "},#{==:#{pane_pid},}}";
        String untouched = "#{&&:#{==:#{pane_tty}," + tty + "},#{==:#{" + RESPAWNED + "},}}";
        return "#{&&:" + startedAs(token) + ",#{&&:" + untouched + "," + process + "}}";
    }

    /**
     * A tmux condition: the pane's command is the program's, from that start. tmux quotes a word with a
     * space in it, so a command line that someone wrote, whatever it holds, begins with a quote.
     */
    private static String startedAs(String token) {
        return "#{m:/usr/bin/env -u " + token + " -- *,#{pane_start_command}}";
    }

    /**
     * A tmux condition: the pane's command is that one, from its first word to its last. A {@code *}
     * stands for each character that tmux can quote, and for the quotes.
     */
    private static String runs(List<String> command) {
        return command.stream()
                .map(word ->
                        word.matches("[A-Za-z0-9/-]+") ? word : "*" + word.replaceAll("[^A-Za-z0-9 /-]+", "*") + "*")
                .collect(Collectors.joining(" ", "#{m:", ",#{pane_start_command}}"));
    }

    /**
     * That condition, as 1 or 0, and as nothing when tmux cut it short. On its own it can then be true:
     * both sides of a comparison are empty.
     */
    private static String sure(String condition) {
        return "#{?" + condition + ",1,0}";
    }

    /**
     * Runs a command on that pane if the condition is true of it, and asks {@link #whose} pane it is if
     * not.
     */
    private static CommandResult when(
            Server server, ServerSnapshot daemon, PaneId pane, String condition, String command, String ours) {
        String otherwise = CommandStrings.stringify(whose(pane, ours));
        return server.cmd(
                daemon, List.of("if-shell", "-F", "-t", pane.value(), sure(in(pane, condition)), command, otherwise));
    }

    /**
     * Prints {@link #NOT_DONE}, the pane's id and whether it is ours. The id is compared here, because
     * {@code display-message} reads a literal {@code %} as part of a date.
     */
    private static List<String> whose(PaneId pane, String ours) {
        return List.of("display-message", "-p", "-t", pane.value(), NOT_DONE + ",#{pane_id}," + sure(ours) + ",.");
    }

    private static boolean done(CommandResult sent) {
        return sent.succeeded() && sent.stdout().stream().noneMatch(line -> line.startsWith(NOT_DONE));
    }

    /** Whether {@link #whose} was answered, in full, with a pane that is there and not ours. */
    private static boolean othersHold(PaneId pane, List<String> said) {
        return said.contains(NOT_DONE + "," + pane.value() + ",0,.");
    }

    /** Whether a line has the mark at its end, which one that tmux cut short does not. */
    private static boolean whole(String line) {
        return line.endsWith(",.");
    }

    /**
     * Sends a step again when it was refused as meant for another server. tmux can cut the test of
     * that short too, and a refused step has not run. Another server refuses it every time.
     */
    private static <T> T again(Supplier<T> step) {
        for (int left = TIMES_AGAIN; left > 0; left--) {
            try {
                return step.get();
            } catch (TargetGoneException refused) {
                // Sent again, and for the last time below.
            }
        }
        return step.get();
    }

    /**
     * Lists again when a row does not have the shape it was asked for, as one that tmux cut short does
     * not. A listing changes nothing.
     */
    private static ServerSnapshot listed(Supplier<ServerSnapshot> listing) {
        for (int left = TIMES_AGAIN; left > 0; left--) {
            try {
                return listing.get();
            } catch (MalformedResponseException cutShort) {
                // Listed again, and for the last time below.
            }
        }
        return listing.get();
    }

    /**
     * A script for {@code run-shell} that signals the process only as the tmux server's child, which a
     * number that was handed out again is not. Linux shows the parent in {@code /proc}, where
     * {@code ps} is often not installed.
     */
    private static String killOwnChild(String pid) {
        String status = "/proc/" + pid + "/status";
        return "{ if [ -r " + status + " ]; then while read -r k v; do [ \"$k\" = PPid: ] && p=$v; done <" + status
                + "; else p=$(ps -o ppid= -p " + pid + "); fi; [ \"$p\" -eq #{pid} ] && kill -TERM " + pid
                + "; } 2>/dev/null; :";
    }

    /** That condition on that pane: when a target is gone, tmux tests an attached client's pane in its place. */
    private static String in(PaneId pane, String condition) {
        return "#{&&:#{==:#{pane_id}," + pane.value() + "}," + condition + "}";
    }
}
