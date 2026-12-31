package io.github.libtmux;

import io.github.libtmux.ProgramExit.Unavailable;
import io.github.libtmux.ProgramExit.Unavailable.Reason;
import io.github.libtmux.catalog.Kind;
import io.github.libtmux.catalog.Operation;
import io.github.libtmux.exception.LibTmuxException;
import io.github.libtmux.exception.MalformedResponseException;
import io.github.libtmux.exception.ServerUnavailableException;
import io.github.libtmux.exception.TargetGoneException;
import io.github.libtmux.internal.CommandStrings;
import io.github.libtmux.snapshot.ServerSnapshot;
import io.github.libtmux.transport.CommandResult;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

/**
 * A program running in a pane of its own, and the session that holds it.
 *
 * <p>{@link Server#startProgram} makes one. Keep it in a try-with-resources statement: closing it
 * removes the session it made and nothing else on the server. Until then {@link #awaitExit} reports
 * how the program ended, {@link #screen} reads what it drew, {@link #pane} takes input, and
 * {@link #terminate} asks it to stop.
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
 * still runs or has ended.
 *
 * @since 0.1.6
 */
public final class Program implements AutoCloseable {

    /** Holds the pane until the program replaces it, so the pane's options are set before the program can end. */
    private static final String[] HOLDER = {"sleep", "2147483647"};

    /**
     * The first release that looks for output it has not read before it closes the terminal of a
     * program that has exited. Earlier releases look only when the pane is piped: "A program's last
     * output can be lost" in {@code docs/internals/tmux-behaviour.md}.
     */
    private static final TmuxVersion UNREAD_OUTPUT_CHECKED_SINCE = new TmuxVersion(3, 7, "");

    /**
     * The first release that looks for an exited child again after it removes a pane's login record.
     * An earlier release built with utempter can miss the program's exit there, and then records the
     * exit status only when another of its children ends: "A dead pane's exit status arrives
     * separately, and can be lost" in {@code docs/internals/tmux-behaviour.md}.
     */
    private static final TmuxVersion EXIT_NOT_MISSED_SINCE = new TmuxVersion(3, 6, "");

    /**
     * The first release that names no process for a pane whose terminal has closed, and the first
     * whose panes have a {@code pane-created} hook, which runs for every process started in the
     * pane: "A dead pane's exit status arrives separately, and can be lost" in
     * {@code docs/internals/tmux-behaviour.md}.
     */
    private static final TmuxVersion CLOSED_PANE_NAMES_NO_PROCESS_SINCE = new TmuxVersion(3, 8, "");

    /** Where the pane of such a release keeps the process that its latest spawn started. */
    private static final String SPAWNED = "@libtmux-program-pid";

    private static final String STATE =
            "#{pane_id},#{pane_dead},#{pane_pid},#{pane_dead_status},#{pane_dead_signal},#{" + SPAWNED + "}";

    /**
     * How long a pane may be dead with no exit status before the status is called missing.
     *
     * <p>tmux marks the pane dead when its terminal closes and records the status when it reaps the
     * child, and the two arrive in either order a moment apart.
     */
    private static final Duration STATUS_GRACE = Duration.ofMillis(500);

    private final Server server;
    private final SessionId session;
    private final Pane pane;
    private final String pid;
    private final int screenRows;
    private final int screenBytes;
    private boolean closed;

    /** The owner of the program that runs as process {@code pid} of {@code pane}, in {@code session}. */
    Program(Server server, SessionId session, Pane pane, String pid, ProgramSpec spec) {
        this.server = server;
        this.session = session;
        this.pane = pane;
        this.pid = pid;
        this.screenRows = spec.screenRows();
        this.screenBytes = spec.screenBytes();
    }

    /** {@link Server#startProgram}'s implementation. */
    static Program start(Server server, ProgramSpec spec) {
        Objects.requireNonNull(spec, "spec");
        ServerSnapshot daemon = server.snapshot();
        String name = "libtmux-program-" + UUID.randomUUID();
        String target = "=" + name + ":";
        SessionSpec.Builder holder = SessionSpec.builder()
                .named(name)
                .environment(spec.environment())
                .running(HOLDER);
        spec.size().ifPresent(holder::sized);

        // Always through sh: tmux gives a command of one word to the default shell as a command
        // line, and exec reports a program it cannot run where tmux's own child exits 1 in silence.
        List<String> spawn = new ArrayList<>(List.of("respawn-pane", "-k", "-t", target, "--", "/bin/sh", "-c"));
        spec.directory()
                .ifPresentOrElse(
                        directory -> spawn.addAll(
                                List.of("cd -- \"$1\" || exit 125; shift; exec \"$@\"", "sh", directory.toString())),
                        () -> spawn.addAll(List.of("exec \"$@\"", "sh")));
        spawn.add(spec.executable());
        spawn.addAll(spec.arguments());

        try {
            TmuxVersion running = server.version(daemon);
            List<List<String>> commands = new ArrayList<>(List.of(
                    holder.build().argv("#{session_id}"),
                    List.of("set-option", "-p", "-t", target, "remain-on-exit", "on"),
                    // Empty, or tmux writes "Pane is dead" over the program's last rows.
                    List.of("set-option", "-p", "-t", target, "remain-on-exit-format", "")));
            if (running.atLeast(CLOSED_PANE_NAMES_NO_PROCESS_SINCE)) {
                // Set before the program starts, so the program's own process is recorded as well.
                commands.add(List.of(
                        "set-hook",
                        "-p",
                        "-t",
                        target,
                        "pane-created",
                        CommandStrings.stringify(List.of("set-option", "-p", "-F", SPAWNED, "#{pane_pid}"))));
            }
            commands.add(spawn);
            if (!running.atLeast(UNREAD_OUTPUT_CHECKED_SINCE)) {
                commands.add(List.of("pipe-pane", "-O", "-t", target, "exec cat >/dev/null"));
            }
            commands.add(List.of("display-message", "-p", "-t", target, "#{pane_id},#{pane_pid}"));
            List<String> receipt = server.runTogether(daemon, commands).stdout();
            String[] started = receipt.size() == 2 ? receipt.getLast().split(",", -1) : new String[0];
            if (started.length != 2 || started[1].isBlank()) {
                throw new MalformedResponseException("tmux did not report the program's session, pane and process");
            }
            SessionId session = new SessionId(receipt.getFirst());
            PaneId paneId = new PaneId(started[0]);
            ServerSnapshot fresh = server.refresh(daemon);
            Pane pane = fresh.panes().stream()
                    .filter(state -> state.id().equals(paneId))
                    .findFirst()
                    .map(state -> new Pane(server, fresh, state))
                    .orElseThrow(() -> new TargetGoneException("the program's pane is already gone"));
            return new Program(server, session, pane, started[1], spec);
        } catch (RuntimeException failure) {
            try {
                removeSession(server, daemon, "=" + name);
            } catch (RuntimeException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    /**
     * The program's pane, for sending input and for reads {@link #screen} does not cover.
     *
     * <p>A pure read. The pane belongs to this program: closing the program removes it. On tmux
     * before 3.7 the pane is piped, which is what makes tmux look for the program's last output
     * there, so {@link Pane#pipeTo} takes that pipe's place and {@link Pane#stopPiping} removes it.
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
     * <p>A tmux before 3.6 can miss a program's exit, so on one the wait has tmux run a single
     * {@code sh} job when it finds the program's terminal closed and no exit status recorded. tmux
     * records the status when that job ends.
     *
     * @param timeout how long to wait, tmux's own answers included; zero looks once
     * @return the exit status or signal, {@link ProgramExit.TimedOut} when the program is still
     *     running, or why its end cannot be read
     * @throws IllegalArgumentException if the timeout is negative
     * @throws InterruptedException if this thread is interrupted while waiting
     * @throws LibTmuxException if tmux cannot be asked for a reason other than the server or the pane
     *     being gone
     */
    @Operation(Kind.WAIT)
    public ProgramExit awaitExit(Duration timeout) throws InterruptedException {
        Unavailable statusMissing = new Unavailable(Reason.STATUS_MISSING);
        AtomicReference<ProgramExit> seen = new AtomicReference<>(new ProgramExit.TimedOut());
        AtomicLong deadSince = new AtomicLong();
        PaneWait.Ended ended;
        try {
            ended = PaneWait.awaitCondition(
                    pane,
                    bounded -> {
                        ProgramExit exit = exitOf(pane.id(), pid, bounded.expand(STATE));
                        if (exit == null) {
                            return false;
                        }
                        if (exit.equals(statusMissing)) {
                            long now = System.nanoTime();
                            if (!seen.getAndSet(statusMissing).equals(statusMissing)) {
                                deadSince.set(now);
                                collectExitIfMissed(bounded);
                            }
                            return now - deadSince.get() >= STATUS_GRACE.toNanos();
                        }
                        seen.set(exit);
                        return true;
                    },
                    timeout,
                    PaneWait.POLL,
                    true,
                    System::nanoTime,
                    TimeUnit.NANOSECONDS::sleep);
        } catch (TargetGoneException | ServerUnavailableException gone) {
            return new Unavailable(Reason.SERVER_GONE);
        }
        // A deadline that finds the pane dead and no status yet reports that, not a running program.
        return switch (ended) {
            case SIGNALLED, TIMED_OUT -> seen.get();
            case SERVER_GONE -> new Unavailable(Reason.SERVER_GONE);
            case PANE_GONE -> new Unavailable(Reason.PANE_GONE);
        };
    }

    /**
     * Has a tmux that can miss a program's exit run a child of its own.
     *
     * <p>tmux collects every child that has exited when any one of them ends, so the job's end
     * records the program's status. Once per wait is enough: tmux can miss an exit only before it
     * marks the pane dead, and the pane is dead. The job is sh whatever the server's default shell
     * is, and how it ends does not matter.
     */
    private static void collectExitIfMissed(Pane pane) {
        Server server = pane.server();
        if (!server.version(pane.snapshot()).atLeast(EXIT_NOT_MISSED_SINCE)) {
            server.cmd(
                    pane.snapshot(), List.of("run-shell", "-b", "-t", pane.id().value(), "/bin/sh -c :"));
        }
    }

    /**
     * Reads one answer to {@link #STATE}.
     *
     * @return how the program ended, or null while it is still running
     */
    static @Nullable ProgramExit exitOf(PaneId pane, String pid, String state) {
        String[] fields = state.split(",", 6);
        if (fields.length != 6) {
            throw new MalformedResponseException("tmux did not report the program's state: " + state);
        }
        // display-message does not fail on a pane that is gone: it expands the format against nothing.
        if (!fields[0].equals(pane.value())) {
            return new Unavailable(Reason.PANE_GONE);
        }
        // From 3.8 tmux names no process once a pane's terminal has closed, where earlier releases
        // keep the last one. There the pane's hook has recorded the process each spawn started, a
        // replacement's too.
        String process = fields[2].isEmpty() ? fields[5] : fields[2];
        if (!process.equals(pid)) {
            return new Unavailable(Reason.PROCESS_REPLACED);
        }
        if (!fields[1].equals("1")) {
            return null;
        }
        if (!fields[3].isEmpty()) {
            try {
                return new ProgramExit.Exited(Integer.parseInt(fields[3]));
            } catch (NumberFormatException notAStatus) {
                throw new MalformedResponseException("tmux reported an exit status that is not a number", notAStatus);
            }
        }
        return fields[4].isEmpty() ? new Unavailable(Reason.STATUS_MISSING) : new ProgramExit.Signalled(fields[4]);
    }

    /**
     * Sends the program {@code SIGTERM}, then waits for it to end as {@link #awaitExit} does.
     *
     * <p>tmux runs {@code kill} itself, so the signal reaches the program wherever the server runs.
     * It goes to the program alone, not to processes the program started, and only while the pane
     * still runs it: a program that has already ended is reported and not signalled again.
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
        // A reaped child's number can belong to another process, so the pane must still hold this
        // program with no status recorded. The test names the pane as well: when the target is gone,
        // tmux tests an attached client's pane in its place. A pane that names no process has a
        // closed terminal, and its record says whose. The job runs in sh whatever the server's
        // default shell is.
        String holdsProgram =
                "#{||:#{==:#{pane_pid}," + pid + "},#{&&:#{==:#{pane_pid},},#{==:#{" + SPAWNED + "}," + pid + "}}}";
        String running = "#{&&:#{==:#{pane_id}," + pane.id().value() + "},#{&&:" + holdsProgram
                + ",#{&&:#{==:#{pane_dead_status},},#{==:#{pane_dead_signal},}}}}";
        String kill = CommandStrings.stringify(
                List.of("run-shell", "-b", "/bin/sh -c 'kill -TERM " + pid + " 2>/dev/null; :'"));
        CommandResult sent;
        try {
            sent = server.cmd(
                    pane.snapshot(), List.of("if-shell", "-F", "-t", pane.id().value(), running, kill));
        } catch (TargetGoneException | ServerUnavailableException gone) {
            return new Unavailable(Reason.SERVER_GONE);
        }
        if (!sent.succeeded()) {
            ProgramExit now = awaitExit(Duration.ZERO);
            if (now instanceof ProgramExit.TimedOut) {
                throw server.failed("if-shell", sent);
            }
            return now;
        }
        return awaitExit(timeout);
    }

    /**
     * Reads what the program has drawn, within the bounds its {@link ProgramSpec} set.
     *
     * <p>Works after the program ends, because the pane is kept until {@link #close}.
     *
     * @throws LibTmuxException if the pane or the server is gone
     */
    @Operation(Kind.READ)
    public ProgramScreen screen() {
        // One row more than the bound, so rows left above it are known to exist.
        CaptureSpec.Builder newest = CaptureSpec.builder();
        List<String> captured = pane.capture(
                screenRows >= Integer.MAX_VALUE - 1
                        ? newest.fromStartOfHistory().build()
                        : newest.from(-(screenRows + 1)).build());
        return ProgramScreen.bounded(captured, screenRows, screenBytes);
    }

    /**
     * Removes the session this program runs in, and nothing else.
     *
     * <p>tmux hangs up the program's terminal, which ends a program that does not ignore
     * {@code SIGHUP}; call {@link #terminate} first to see it end. Runs even on an interrupted thread,
     * and leaves the interrupt set. Does nothing when the session or the server is already gone, or
     * another server answers in its place. Idempotent.
     *
     * @throws LibTmuxException if tmux refuses to remove a session that is still there
     */
    @Operation(Kind.LIFECYCLE)
    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        boolean interrupted = Thread.interrupted();
        try {
            removeSession(server, pane.snapshot(), session.value());
            closed = true;
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static void removeSession(Server server, ServerSnapshot daemon, String target) {
        boolean present;
        LibTmuxException refused;
        try {
            CommandResult result = server.cmd(daemon, List.of("kill-session", "-t", target));
            if (result.succeeded()) {
                return;
            }
            refused = server.failed("kill-session", result);
            // tmux words a missing session differently across releases, so the listing decides.
            present = !(refused instanceof ServerUnavailableException)
                    && server.refresh(daemon).sessions().stream()
                            .anyMatch(session ->
                                    session.id().value().equals(target) || ("=" + session.name()).equals(target));
        } catch (TargetGoneException | ServerUnavailableException gone) {
            // Nothing of this program is on whatever answers now.
            return;
        }
        if (present) {
            throw refused;
        }
    }
}
