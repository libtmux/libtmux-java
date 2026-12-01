package io.github.libtmux;

import io.github.libtmux.ProgramExit.Unavailable;
import io.github.libtmux.ProgramExit.Unavailable.Reason;
import io.github.libtmux.exception.CommandRejectedException;
import io.github.libtmux.exception.DispatchException;
import io.github.libtmux.exception.MalformedResponseException;
import io.github.libtmux.exception.ServerUnavailableException;
import io.github.libtmux.exception.TargetGoneException;
import io.github.libtmux.snapshot.ServerSnapshot;
import io.github.libtmux.transport.CommandResult;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Owns one terminal application, its session, and optionally a private tmux server.
 *
 * <p>Keep the handle in a try-with-resources statement. Use {@link #pane()} to send input and
 * capture the screen, and {@link #awaitExit(Duration)} to observe the process without stopping it.
 * Closing the owner ends the session without waiting for an application-specific shutdown.
 *
 * <p>Waits can run on other threads. Keep the pane in its original session and let the owner
 * control its lifetime. A pane manually moved to another session is outside that scope.
 */
public final class Program implements AutoCloseable {
    private final Server server;
    private final boolean ownsServer;
    private final Session session;
    private final Pane pane;
    private final String process;
    private final String launchName;
    private volatile boolean closed;

    private Program(Server server, boolean ownsServer, Session session, Pane pane, String process, String launchName) {
        this.server = server;
        this.ownsServer = ownsServer;
        this.session = session;
        this.pane = pane;
        this.process = process;
        this.launchName = launchName;
    }

    /**
     * Starts an application on a new private tmux server with the default server launch options.
     *
     * @param spec the application to start
     * @return the owner of the new application and server
     */
    public static Program start(ProgramSpec spec) {
        return start(ServerLaunch.builder().build(), spec);
    }

    /**
     * Starts an application on a new private tmux server.
     *
     * @param launch how to start tmux
     * @param spec the application to start
     * @return the owner of the new application and server
     */
    public static Program start(ServerLaunch launch, ProgramSpec spec) {
        Objects.requireNonNull(spec, "spec");
        Server server = Server.start(launch);
        try {
            return startOn(server, true, spec);
        } catch (RuntimeException failure) {
            afterFailure(failure, server::close);
            throw failure;
        }
    }

    /**
     * Starts an application in a new session on a running server.
     *
     * <p>Closing the returned owner removes the new session and leaves the server, its client
     * handles, and its other sessions available.
     *
     * @param server the running server to borrow
     * @param spec the application to start
     * @return the owner of the new application and session
     * @throws ServerUnavailableException if the server is not running
     */
    public static Program start(Server server, ProgramSpec spec) {
        return startOn(Objects.requireNonNull(server, "server"), false, Objects.requireNonNull(spec, "spec"));
    }

    private static Program startOn(Server server, boolean ownsServer, ProgramSpec spec) {
        ServerSnapshot daemon = server.snapshot();
        String name = "libtmux-program-" + UUID.randomUUID();
        String target = "=" + name + ":";
        SessionSpec anchor = SessionSpec.builder()
                .named(name)
                .sized(spec.size())
                .environment(spec.environment())
                .running("/bin/sleep", "86400")
                .build();

        List<String> spawn = new ArrayList<>(List.of(
                "respawn-pane",
                "-k",
                "-t",
                target,
                "--",
                "/bin/sh",
                "-c",
                "if [ -n \"$1\" ]; then cd -- \"$1\" || exit 125; fi; shift; exec \"$@\"",
                name));
        Path directory = spec.directory();
        spawn.add(directory == null ? "" : directory.toString());
        spawn.add(spec.executable());
        spawn.addAll(spec.arguments());

        try {
            // The option belongs to the pane. Install it before launch even when the process
            // may exit before the caller can take its first snapshot.
            List<String> receipt = server.runTogether(
                            daemon,
                            List.of(
                                    anchor.argv("#{session_id}"),
                                    List.of("set-option", "-p", "-t", target, "remain-on-exit", "on"),
                                    List.of("set-option", "-p", "-t", target, "remain-on-exit-format", ""),
                                    spawn,
                                    List.of("display-message", "-p", "-t", target, "#{pane_id},#{pane_pid}")))
                    .stdout();
            if (receipt.size() != 2) {
                throw new MalformedResponseException("tmux did not report the program's session and process");
            }
            String[] started = receipt.getLast().split(",", -1);
            if (started.length != 2 || started[1].isBlank()) {
                throw new MalformedResponseException("tmux did not report the program's pane and process");
            }
            PaneId paneId = new PaneId(started[0]);
            ServerSnapshot fresh = server.refresh(daemon);
            Session session = fresh.session(new SessionId(receipt.getFirst()))
                    .map(state -> new Session(server, fresh, state))
                    .orElseThrow(() -> new TargetGoneException("the application session has already ended"));
            Pane pane = fresh.panes().stream()
                    .filter(state -> state.id().equals(paneId)
                            && state.context().session().equals(session.id()))
                    .findFirst()
                    .map(state -> new Pane(server, fresh, state))
                    .orElseThrow(() -> new TargetGoneException("the application pane has already ended"));
            return new Program(server, ownsServer, session, pane, started[1], name);
        } catch (RuntimeException failure) {
            if (!ownsServer) {
                afterFailure(failure, () -> removeSession(server, daemon, "=" + name));
            }
            throw failure;
        }
    }

    /**
     * Returns the application pane for input and rendered screen capture.
     *
     * <p>The pane belongs to this scope. Keep it open until observations and input are finished.
     * External pane respawn or session mutation can invalidate the association with the original
     * process.
     *
     * @return the original application pane
     */
    public Pane pane() {
        return pane;
    }

    /**
     * Observes the original process for at most the given duration.
     *
     * <p>Timeout and thread interruption affect only this wait. The application keeps running
     * until it exits or its owner closes. A numeric exit status can come from the launch shell
     * if it failed to change directory or start the executable.
     *
     * @param timeout how long to wait, including tmux reads
     * @return the process's exit, the elapsed deadline, or the reason an exit cannot be read
     * @throws IllegalArgumentException if the timeout is zero or negative
     * @throws InterruptedException if the waiting thread is interrupted
     */
    public ProgramExit awaitExit(Duration timeout) throws InterruptedException {
        requireTimeout(timeout);
        Duration longest = Duration.ofNanos(Long.MAX_VALUE);
        long nanos = timeout.compareTo(longest) > 0 ? Long.MAX_VALUE : timeout.toNanos();
        long deadline = System.nanoTime() + nanos;
        while (true) {
            if (Thread.interrupted()) throw new InterruptedException("interrupted while observing the application");
            if (closed) return new Unavailable(Reason.PANE_GONE);

            long left = deadline - System.nanoTime();
            if (left <= 0) return new ProgramExit.TimedOut();
            Server bounded = server.within(Duration.ofNanos(left));
            String state;
            try {
                state = pane.through(bounded)
                        .expand("#{pane_id},#{pane_dead},#{pane_pid},#{pane_dead_status}," + "#{pane_dead_signal},#{m:*"
                                + launchName + "*,#{pane_start_command}}");
            } catch (DispatchException.TimedOut expired) {
                return new ProgramExit.TimedOut();
            } catch (DispatchException.Failed failure) {
                if (Thread.interrupted()) {
                    var interrupted = new InterruptedException("interrupted while reading the application process");
                    interrupted.initCause(failure);
                    throw interrupted;
                }
                throw failure;
            } catch (TargetGoneException | ServerUnavailableException lost) {
                return new Unavailable(Reason.SERVER_GONE);
            } catch (CommandRejectedException failed) {
                return afterRejectedRead(pane, deadline, failed);
            }
            if (Thread.interrupted()) throw new InterruptedException("interrupted while observing the application");
            if (deadline - System.nanoTime() <= 0) return new ProgramExit.TimedOut();

            String[] fields = state.split(",", -1);
            if (fields.length != 6) {
                throw new MalformedResponseException("tmux did not report the application's process status");
            }
            // Some releases expand the format against an empty context after the pane is removed.
            if (!fields[0].equals(pane.id().value())) return new Unavailable(Reason.PANE_GONE);
            if (!fields[5].equals("1") || (!fields[2].isEmpty() && !fields[2].equals(process))) {
                return new Unavailable(Reason.PROCESS_REPLACED);
            }
            if (fields[1].equals("1")) return deadExit(fields[3], fields[4]);
            left = deadline - System.nanoTime();
            if (left > 0) TimeUnit.NANOSECONDS.sleep(Math.min(left, PaneWait.POLL.toNanos()));
        }
    }

    static ProgramExit deadExit(String status, String signal) {
        if (!status.isEmpty()) {
            try {
                return new ProgramExit.Exited(Integer.parseInt(status));
            } catch (NumberFormatException invalid) {
                throw new MalformedResponseException("tmux reported an invalid application exit", invalid);
            }
        }
        if (!signal.isEmpty()) return new ProgramExit.Signalled(signal);
        return new Unavailable(Reason.STATUS_MISSING);
    }

    private static ProgramExit afterRejectedRead(Pane pane, long deadline, CommandRejectedException failed)
            throws InterruptedException {
        long left = deadline - System.nanoTime();
        if (left <= 0) throw failed;
        try {
            Server bounded = pane.server().within(Duration.ofNanos(left));
            CommandResult listing = bounded.run(pane.snapshot(), List.of("list-panes", "-a", "-F", "#{pane_id}"));
            if (Thread.interrupted()) throw new InterruptedException("interrupted while checking the pane");
            if (!listing.stdout().contains(pane.id().value())) return new Unavailable(Reason.PANE_GONE);
        } catch (TargetGoneException | ServerUnavailableException lost) {
            return new Unavailable(Reason.SERVER_GONE);
        } catch (RuntimeException probeFailure) {
            if (Thread.interrupted()) {
                var interrupted = new InterruptedException("interrupted while checking the pane");
                interrupted.initCause(probeFailure);
                throw interrupted;
            }
            failed.addSuppressed(probeFailure);
        }
        throw failed;
    }

    /**
     * Starts, observes and closes a program on a private tmux server with default launch options.
     *
     * @param spec the application to run
     * @param timeout how long to observe exit
     * @return the exit observation and last visible screen, after closing the program
     * @throws IllegalArgumentException if the timeout is zero or negative
     * @throws InterruptedException if the waiting thread is interrupted
     */
    public static ProgramResult run(ProgramSpec spec, Duration timeout) throws InterruptedException {
        return run(ServerLaunch.builder().build(), spec, timeout);
    }

    /**
     * Starts, observes and closes a program on a private tmux server.
     *
     * <p>The timeout bounds exit observation. Startup, the last screen read, and cleanup have
     * their own server deadlines. An observation timeout closes the owner and ends the session, as
     * does interruption. The screen is captured before cleanup.
     *
     * @param launch how to start tmux
     * @param spec the application to run
     * @param timeout how long to observe exit
     * @return the exit observation and last visible screen, after closing the program
     * @throws IllegalArgumentException if the timeout is zero or negative
     * @throws InterruptedException if the waiting thread is interrupted
     */
    public static ProgramResult run(ServerLaunch launch, ProgramSpec spec, Duration timeout)
            throws InterruptedException {
        requireTimeout(timeout);
        try (Program program = start(launch, spec)) {
            ProgramExit exit = program.awaitExit(timeout);
            List<String> screen = exit instanceof Unavailable lost && lost.reason() != Reason.STATUS_MISSING
                    ? List.of()
                    : program.pane.capture();
            return new ProgramResult(exit, screen);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw interrupted;
        }
    }

    /**
     * Ends the application's session and any privately owned server.
     *
     * <p>Blocks for cleanup, even on a thread already marked interrupted, and restores the flag
     * before returning. A process that detached from the terminal needs its own shutdown.
     */
    @Override
    public synchronized void close() {
        if (closed) return;
        boolean interrupted = Thread.interrupted();
        try {
            if (ownsServer) {
                server.close();
            } else {
                removeSession(server, session.snapshot(), session.id().value());
            }
            closed = true;
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private static void removeSession(Server server, ServerSnapshot daemon, String target) {
        try {
            CommandResult result = server.cmd(daemon, List.of("kill-session", "-t", target));
            if (!result.succeeded()) {
                if (server.failed("kill-session", result) instanceof ServerUnavailableException) return;
                ServerSnapshot fresh = server.refresh(daemon);
                boolean present = fresh.sessions().stream()
                        .anyMatch(session ->
                                session.id().value().equals(target) || ("=" + session.name()).equals(target));
                if (present) throw server.failed("kill-session", result);
            }
        } catch (TargetGoneException | ServerUnavailableException alreadyGone) {
            // This scope no longer has anything on the endpoint.
        }
    }

    private static void requireTimeout(Duration timeout) {
        if (timeout.isZero() || timeout.isNegative()) throw new IllegalArgumentException("timeout is not positive");
    }

    private static void afterFailure(RuntimeException failure, Runnable cleanup) {
        boolean interrupted = Thread.interrupted();
        try {
            cleanup.run();
        } catch (RuntimeException closeFailure) {
            failure.addSuppressed(closeFailure);
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }
}
