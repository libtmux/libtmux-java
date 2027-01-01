package io.github.libtmux;

import io.github.libtmux.batch.Batch;
import io.github.libtmux.catalog.Kind;
import io.github.libtmux.catalog.Operation;
import io.github.libtmux.control.ControlClient;
import io.github.libtmux.exception.CardinalityException;
import io.github.libtmux.exception.CommandRejectedException;
import io.github.libtmux.exception.DispatchException;
import io.github.libtmux.exception.LibTmuxException;
import io.github.libtmux.exception.MalformedResponseException;
import io.github.libtmux.exception.ServerClosedException;
import io.github.libtmux.exception.ServerUnavailableException;
import io.github.libtmux.exception.TargetGoneException;
import io.github.libtmux.exception.UnsupportedFeatureException;
import io.github.libtmux.format.RowFormat;
import io.github.libtmux.internal.CommandStrings;
import io.github.libtmux.internal.ErrorText;
import io.github.libtmux.internal.TmuxFeatures;
import io.github.libtmux.internal.support.Versions;
import io.github.libtmux.query.FilterExpr;
import io.github.libtmux.query.TmuxFilters;
import io.github.libtmux.snapshot.ServerSnapshot;
import io.github.libtmux.snapshot.WindowContext;
import io.github.libtmux.transport.CommandRequest;
import io.github.libtmux.transport.CommandResult;
import io.github.libtmux.transport.ControlCarrier;
import io.github.libtmux.transport.DispatchOutcome;
import io.github.libtmux.transport.OperationObserver;
import io.github.libtmux.transport.ProcessTransport;
import io.github.libtmux.transport.TmuxTransport;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import kotlin.annotations.jvm.ReadOnly;
import org.jspecify.annotations.Nullable;

/**
 * Manages sessions, windows, and panes on a tmux server.
 *
 * <p>Use {@link #open} with a {@link ServerConfig} to select a server by socket name or path.
 * A config that names none reads {@code LIBTMUX_SOCKET_PATH} and {@code LIBTMUX_SOCKET}, and with
 * neither set leaves the choice to tmux. From this object, create sessions or query the server's
 * existing sessions, windows, and panes. Each {@link Session} contains windows, and each
 * {@link Window} contains panes.
 *
 * <p>Ownership is decided at construction and never inferred. {@link #open} creates a transport this
 * server closes exactly once; {@link #using} borrows one the caller keeps, so several servers can
 * share a transport and closing one leaves the others working.
 *
 * <p>Closing this object releases its owned transport. The tmux server and its sessions keep
 * running. Call {@link #killServer()} to stop the tmux server.
 *
 * <p>Close it anyway. A server that owns its transport holds daemon pump threads that drain tmux's
 * output until they go idle; closing releases them at once instead of waiting for their idle timeout,
 * and never holds the JVM open if a caller forgets to close.
 *
 * <p><strong>Threads.</strong> Share one freely. A server holds nothing a call changes, its transport
 * is thread-safe by contract, and the record of what was typed into each pane is concurrent; calls
 * from several threads run side by side, bounded by the transport's own admission. The same goes
 * for every {@link Session}, {@link Window} and {@link Pane} it hands out: each is an immutable view
 * of one capture, and a method that changes tmux changes tmux rather than the handle. Close it once,
 * after the last call on any thread.
 *
 * <h2>What is on here</h2>
 *
 * <p>A tmux server does a great many things, so this class has a great many methods. They fall into
 * a few groups:
 *
 * <p><strong>Connecting.</strong> Open a server over a transport it owns or one the caller keeps;
 * closing releases only what it owns, and never kills tmux. A {@link Builder} configures either, and
 * a built server starts a new builder from its own choices. A derived server bounds every command by
 * a deadline of the caller's choosing, and a control client attaches through a session this server
 * captured.
 *
 * <ul>
 *   <li>Open: {@link #open}, {@link #using}, {@link #builder}, {@link #toBuilder}
 *   <li>Describe: {@link #config()}, {@link #identity}, {@link #admissionBound}
 *   <li>Derive and attach: {@link #within}, {@link #control}
 *   <li>Release: {@link #close}
 * </ul>
 *
 * <p><strong>Checking the server.</strong> Ask whether the server answers, or require it and get a
 * {@link ServerUnavailableException} when no daemon is running. The boolean form answers false when
 * tmux refuses the probe, though a transport failure still throws, and a probe can take a deadline of
 * its own. Report which tmux the running server is, or require a compatible tmux, which starts no
 * daemon.
 *
 * <p>{@link #isAlive}, {@link #requireAlive}, {@link #version}, {@link #requireCompatibleTmux}
 *
 * <p><strong>Finding one thing.</strong> Look up a session by name, id, or filter, a pane by id or
 * filter, and a window by filter or by its {@link WindowContext}. Each returns an {@link Optional}
 * that is empty when tmux does not have it; a name is matched exactly, and a filter that matches
 * several throws. A session can also be checked for by name without fetching it.
 *
 * <p>{@link #session}, {@link #pane}, {@link #window}, {@link #hasSession}
 *
 * <p><strong>Listing everything.</strong> List every session, window, pane, or client, or only the
 * sessions a client is attached to, each captured now and in tmux's order. A failed read throws, so
 * an outage does not read as an empty server. Listing windows by window id returns every link of a
 * window shared between sessions, and a snapshot captures the whole tree as a {@link ServerSnapshot}
 * with one listing per kind of object rather than one command per object.
 *
 * <p>{@link #sessions}, {@link #windows}, {@link #panes}, {@link #clients},
 * {@link #attachedSessions}, {@link #snapshot}
 *
 * <p><strong>Querying things and getting around.</strong> Hand a listing method, or a finder that
 * returns one match, a filter built from the typed fields of {@link Session_}, {@link Window_}, and
 * {@link Pane_}, and tmux does the filtering through {@code -f} when it can.
 * {@link io.github.libtmux.query.Selections} takes exactly one, or one-or-none, from a list, and
 * throws when several match. Moving between levels is a pure read of the capture, so none of it asks
 * tmux again.
 *
 * <ul>
 *   <li>Narrow: {@link Session_}, {@link Window_}, {@link Pane_},
 *       {@link io.github.libtmux.query.FilterExpr}, {@link io.github.libtmux.query.Selections}
 *   <li>Down: {@link Session#windows}, {@link Window#panes}
 *   <li>Focused: {@link Session#activeWindow}, {@link Session#activePane}, {@link Window#activePane}
 *   <li>Up: {@link Pane#window}, {@link Window#session}
 * </ul>
 *
 * <p><strong>Changing things.</strong> Create a detached session from a name, from a callback that
 * fills in a builder, or from a {@link SessionSpec} that can be reused across servers, and get back
 * exactly the one tmux made. Killing a session matches its name exactly, where tmux would take a
 * prefix, and throws when no session carries it. Killing the server ends every session on it, which
 * closing deliberately does not, and a lock reaches every attached client.
 *
 * <p>{@link #newSession}, {@link #killSession}, {@link #killServer}, {@link #lock}
 *
 * <p><strong>Running a program.</strong> Run an executable and its arguments, which no shell reads,
 * in a session made for it, and get back its exit status or signal and what it drew. One call runs
 * it to its end and removes its pane; the other returns a {@link Program} to wait on, read, send
 * input to and stop, which removes the pane when closed. The session goes with the pane, unless
 * something else has put a window or a pane there.
 *
 * <p>{@link #runProgram}, {@link #startProgram}
 *
 * <p><strong>Options, hooks, and environment.</strong> These return a handle on what tmux keeps for
 * the whole server: the options it keeps once per server, the session options every session inherits
 * unless it sets its own, the hooks every session inherits, and the environment every new process is
 * given. Setting the environment changes what a pane opened later sees; a pane already running has
 * its own copy.
 *
 * <p>{@link #options}, {@link #globalOptions}, {@link #hooks}, {@link #environment}
 *
 * <p><strong>Everything else tmux keeps.</strong> Paste buffers, key bindings, the command list, the
 * message log, and the command prompt's history each have a handle of their own, as do the shell
 * commands tmux runs and its wait-for channels. A file of tmux commands can be run as a configuration
 * file would be. A format expands against the server, whether as one expression, as named variables
 * in one expansion, or as chosen fields of every pane from one listing.
 *
 * <ul>
 *   <li>Kept by tmux: {@link #buffers}, {@link #keys}, {@link #commands}, {@link #messageLog},
 *       {@link #prompt}
 *   <li>Shell and channels: {@link #shell}, {@link #channel}
 *   <li>Configuration: {@link #sourceFile}
 *   <li>Formats: {@link #expand}, {@link #variables}, {@link #paneFields}
 * </ul>
 *
 * <p><strong>Running a command.</strong> Anything tmux can do that is not above is reachable by
 * running a command directly. Run one command and get its result back, with a nonzero exit as data,
 * or run one that is expected to work and get an exception on a nonzero exit. Several commands can be
 * collected to run in one tmux invocation, each with its own outcome, or chained so each acts on what
 * the last one made.
 *
 * <p>{@link #cmd}, {@link #run}, {@link #batch}, {@link #chain}
 */
public final class Server implements AutoCloseable {

    private static final Pattern VARIABLE_NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_]*");

    private final ServerConfig config;
    private final TmuxTransport transport;
    private final boolean owned;
    private final @Nullable PrivateDaemon daemon;
    private final AtomicBoolean closed = new AtomicBoolean();

    private final IncarnationFence fence;
    private final SnapshotCapture capture;

    /**
     * What this library last typed into each pane, so a wait can tell the pane's answer from its
     * own question. Shared with every server derived from this one, because {@link Pane#awaitText}
     * reads through a derived server and has to see what the original typed.
     */
    private final PaneEcho echo;

    private Server(ServerConfig config, TmuxTransport transport, boolean owned) {
        this(config, transport, owned, new PaneEcho());
    }

    private Server(ServerConfig config, TmuxTransport transport, boolean owned, PaneEcho echo) {
        this(config, transport, owned, echo, null);
    }

    private Server(
            ServerConfig config,
            TmuxTransport transport,
            boolean owned,
            PaneEcho echo,
            @Nullable PrivateDaemon daemon) {
        this.daemon = daemon;
        this.config = config;
        this.transport = transport;
        this.owned = owned;
        this.fence = new IncarnationFence(this, ServerIdentity.of(transport.realm(), config.endpoint()));
        this.capture = new SnapshotCapture(this);
        this.echo = echo;
    }

    /** What this library last typed into each of this server's panes. */
    PaneEcho echo() {
        return echo;
    }

    /** How this server's own hierarchy is read back, for helpers that need one listing directly. */
    SnapshotCapture capture() {
        return capture;
    }

    /**
     * Creates a detached session and returns that exact session.
     *
     * <p>tmux reports which session it made, so the result is exact even when another session
     * already carries the same name.
     *
     * <p>Keep {@code :} and {@code .} out of the name. tmux decides what to do with them and changes
     * its mind across the supported range: 3.3a through 3.6 rewrite each one to {@code _}, 3.7
     * refuses the name, and 3.7a onwards keeps it — where a bare {@code -t} target still misreads the
     * delimiter, so {@link #hasSession} and {@link #killSession} resolve the id by comparing names
     * instead of building one. {@link Session#name()} reports what tmux settled on.
     */
    @Operation(Kind.MUTATION)
    public Session newSession(String name) {
        return newSession(SessionSpec.builder().named(name).build());
    }

    /**
     * Creates a session as described.
     *
     * <pre>{@code
     * // Given: Server server
     * Session build = server.newSession(s -> s.named("build").sized(new Dimensions(120, 40)));
     * }</pre>
     *
     * @param configure receives a builder holding tmux's defaults
     * @throws UnsupportedFeatureException if the spec asks for something this server does not have
     */
    @Operation(Kind.MUTATION)
    public Session newSession(Consumer<SessionSpec.Builder> configure) {
        SessionSpec.Builder builder = SessionSpec.builder();
        configure.accept(builder);
        return newSession(builder.build());
    }

    /**
     * Creates a session according to a spec, which may be reused across servers.
     *
     * @throws UnsupportedFeatureException if the spec asks for something this server does not have
     */
    @Operation(Kind.MUTATION)
    public Session newSession(SessionSpec spec) {
        CommandResult result = run(spec.argv("#{session_id}"));
        List<String> reported = result.stdout();
        if (reported.isEmpty()) {
            throw new MalformedResponseException(SessionCreation.failureMessage(config, result));
        }
        SessionId created = new SessionId(reported.getFirst());
        ServerSnapshot fresh = snapshot();
        return fresh.session(created)
                .map(session -> new Session(this, fresh, session))
                .orElseThrow(() -> new TargetGoneException("the session just created is already gone"));
    }

    /**
     * Whether a session with this name exists.
     *
     * @throws ServerUnavailableException if no daemon is running
     */
    @Operation(Kind.READ)
    public boolean hasSession(String name) {
        Objects.requireNonNull(name, "name");
        return SessionLookup.named(this, name).isPresent();
    }

    /**
     * Ends the session with this name, and everything in it.
     *
     * <p>The name is matched exactly. tmux would otherwise take a prefix, so asking to kill
     * {@code build} could end {@code build-cache} instead.
     *
     * @throws LibTmuxException if no session carries the name
     */
    @Operation(Kind.MUTATION)
    public void killSession(String name) {
        Objects.requireNonNull(name, "name");
        SessionId id =
                SessionLookup.named(this, name).orElseThrow(() -> new TargetGoneException("no session named " + name));
        run(List.of("kill-session", "-t", id.value()));
    }

    /**
     * Starts a program in a new session that the returned handle owns.
     *
     * <p>The session is detached and holds one pane, which runs the program and nothing else. tmux
     * keeps that pane when the program ends, so its exit status is there for a wait that starts
     * late. Sessions, windows and clients already on the server are not touched.
     *
     * <p>A start fails where the option {@code destroy-unattached} is {@code on}, which has tmux
     * remove every session that no client is attached to. So does a start or a read whose answer a
     * user's hook spoils: one on {@code display-message}, {@code capture-pane} or a {@code list-}
     * command that runs a job that fails or, from tmux 3.8, prints.
     *
     * <pre>{@code
     * // Given: Server server
     * try (Program program = server.startProgram(ProgramSpec.builder("cat").build())) {
     *     program.pane().sendLine("hello");
     *     ProgramExit exit = program.terminate(Duration.ofSeconds(5));
     * }
     * }</pre>
     *
     * @param spec the executable, its arguments, and where and how it runs
     * @return the program's owner; close it to remove the program's pane, and its session with it
     *     when nothing else is there
     * @throws ServerUnavailableException if no daemon is running, since a program's session is not
     *     what starts one
     * @throws UnsupportedFeatureException if the server is older than {@link TmuxVersion#MINIMUM}; no
     *     session is made
     * @throws LibTmuxException if tmux refuses to make the session or to start the program in it, or
     *     this thread is interrupted, which stays set; what the start had made is removed again, or
     *     named by a suppressed exception when tmux does not let it or a user's hook has made it
     *     impossible to tell from a pane of the user's
     * @since 0.1.6
     */
    @Operation(Kind.LIFECYCLE)
    public Program startProgram(ProgramSpec spec) {
        return Program.start(this, spec);
    }

    /**
     * Runs a program to its end, and returns how it ended and what it drew.
     *
     * <p>As {@link #startProgram}, then a wait, a read of the screen, and {@link Program#close}. A
     * program still running at the deadline is reported as {@link ProgramExit.TimedOut} with the
     * screen it had drawn, and closing it hangs up its terminal. An interrupt closes it as well. A
     * program that ignores {@code SIGHUP} runs on after that, with nothing left here to stop it: run
     * one with {@link #startProgram}, whose {@link Program#terminate} sends {@code SIGTERM}.
     *
     * <p>The exit status and the signal are exact. The screen can lack the end of what the program
     * wrote just before it exited, as {@link ProgramScreen} describes, so this example reads the
     * answer from the exit status: {@code git diff --quiet} exits 1 when there are changes.
     *
     * <pre>{@code
     * // Given: Server server
     * ProgramSpec spec = ProgramSpec.builder("git").args("diff", "--quiet").build();
     * ProgramResult result = server.runProgram(spec, Duration.ofSeconds(30));
     * boolean changed = result.exit() instanceof ProgramExit.Exited exited && exited.status() == 1;
     * }</pre>
     *
     * @param spec the executable, its arguments, and where and how it runs
     * @param timeout how long to wait for the program to end
     * @throws IllegalArgumentException if the timeout is negative; nothing is started
     * @throws InterruptedException if this thread is interrupted while waiting
     * @throws ServerUnavailableException if no daemon is running
     * @throws UnsupportedFeatureException if the server is older than {@link TmuxVersion#MINIMUM}; no
     *     session is made
     * @throws LibTmuxException if tmux refuses to start the program, or to read or remove its pane
     * @since 0.1.6
     */
    @Operation(Kind.WAIT)
    public ProgramResult runProgram(ProgramSpec spec, Duration timeout) throws InterruptedException {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(timeout, "timeout");
        if (timeout.isNegative()) {
            throw new IllegalArgumentException("timeout is negative: " + timeout);
        }
        try (Program program = startProgram(spec)) {
            ProgramExit exit = program.awaitExit(timeout);
            ProgramScreen unread = new ProgramScreen(List.of(), false);
            if (exit instanceof ProgramExit.Unavailable gone
                    && gone.reason() != ProgramExit.Unavailable.Reason.STATUS_MISSING) {
                return new ProgramResult(exit, unread);
            }
            try {
                return new ProgramResult(exit, program.screen());
            } catch (TargetGoneException replaced) {
                // Something else took the pane after the program's end was read, which stays exact.
                return new ProgramResult(exit, unread);
            }
        } catch (LibTmuxException failure) {
            throw unlessInterrupted("a program", failure);
        }
    }

    /**
     * Whether the server is running and answering.
     *
     * <p>Returns false when tmux refuses the probe. Transport failures still throw.
     */
    @Operation(Kind.READ)
    public boolean isAlive() {
        return isAlive(config.defaultTimeout());
    }

    /**
     * Whether the server is running and answering, within a deadline of the caller's choosing.
     *
     * <p>The deadline is per call rather than per handle, because a probe that has to finish — a
     * test fixture confirming its server is gone, a shutdown path that cannot hang — is not bound
     * by the same budget as ordinary work through the same {@code Server}.
     *
     * @param timeout how long to wait for an answer before treating the server as unreachable
     */
    @Operation(Kind.READ)
    public boolean isAlive(Duration timeout) {
        try {
            return cmd(List.of("display-message", "-p", "#{pid}"), timeout).succeeded();
        } catch (CommandRejectedException refused) {
            // The version check asks tmux for its version first, and tmux refusing that is the same answer.
            // A daemon that exits under the probe is the common case.
            return false;
        }
    }

    /**
     * Requires a running tmux daemon that answers the liveness probe.
     *
     * @throws ServerUnavailableException if no daemon is there to answer
     * @throws LibTmuxException if one is, and could not be reached — a socket this user cannot
     *     open, or a binary that is not tmux, which starting a server would not fix
     */
    @Operation(Kind.READ)
    public void requireAlive() {
        CommandResult result = cmd(List.of("display-message", "-p", "#{pid}"), config.defaultTimeout());
        if (result.succeeded()) {
            return;
        }
        // Not simply !isAlive(): that answers false for every refusal, so a socket this user cannot
        // open, or a binary that is not tmux, was reported as a server that is not running — which
        // sends a caller to start one when starting one is not the problem. failed() tells the two
        // apart from what tmux said.
        throw failed("display-message", result);
    }

    /**
     * One sentence for a tmux command that did not succeed.
     *
     * <p>Built in one place because a message that omits the exit status, or says nothing at all
     * when tmux printed nothing, is how a misconfigured binary reads as a tmux that simply refused:
     * pointing a server at {@code /bin/false} used to raise "tmux display-message failed: " and
     * stop there.
     */
    LibTmuxException failed(String command, CommandResult result) {
        return failed(command, result.exitCode(), "exit " + result.exitCode(), result.stderr());
    }

    /** As {@link #failed(String, CommandResult)}, for an outcome no exit code describes. */
    LibTmuxException failed(String command, String status, List<String> stderr) {
        return failed(command, -1, status, stderr);
    }

    /**
     * Both command failures end here, so "no daemon" is decided once and reported as {@link
     * ServerUnavailableException} — the one thing {@code MIGRATION.md} tells a caller it can catch
     * instead of matching on a message.
     */
    private LibTmuxException failed(String command, int exitCode, String status, List<String> stderr) {
        String message = failure(command, config.binary(), status, stderr);
        return stderr.stream().anyMatch(Server::serverAbsent)
                ? new ServerUnavailableException(message, command, exitCode, stderr)
                : new CommandRejectedException(message, command, exitCode, stderr);
    }

    /**
     * @param status how the command ended, as an exit code or, inside a group, tmux's own outcome
     *     for it — a batch reports which of its commands never ran, which no single exit code says
     */
    static String failure(String command, String binary, String status, List<String> stderr) {
        String reported = ErrorText.suffix(stderr);
        return "tmux " + command + " failed (" + status + ")"
                + (reported.isEmpty() ? "; it printed no error, so check that " + binary + " is tmux" : reported);
    }

    /** Whether a failed command's stderr says the daemon itself is gone, rather than refusing the request. */
    static boolean serverAbsent(String message) {
        return message.contains("no server running")
                || message.contains("server exited unexpectedly")
                || message.contains("(No such file or directory)");
    }

    /**
     * Ends the tmux server and every session on it.
     *
     * <p>Deliberately explicit and deliberately not what {@link #close()} does: closing a client is
     * not a reason to end everyone else's sessions.
     *
     * <p>Killing a server that has already gone is not a failure. Which is harder to detect than it
     * sounds: tmux answers a doomed request with {@code no server running} most of the time, but
     * with {@code server exited unexpectedly} when it reaches a socket whose server is still
     * exiting — on every release from 3.3a onwards, and on one in five attempts on 3.7. So the
     * postcondition is checked rather than the wording, which has changed before and says nothing
     * a second look cannot answer better.
     */
    @Operation(Kind.MUTATION)
    public void killServer() {
        killServer(config.defaultTimeout());
    }

    /**
     * Ends the tmux server and every session on it, within a deadline of the caller's choosing.
     *
     * <p>Bounds both halves — the kill and the second look that confirms it — because a teardown
     * that hangs is worse than one that reports it could not finish.
     *
     * @param timeout how long to allow for each of the two commands
     */
    @Operation(Kind.MUTATION)
    public void killServer(Duration timeout) {
        CommandResult result = execute(
                request(List.of(List.of("display-message", "-p", "#{pid}"), List.of("kill-server")), timeout, ""));
        if (result.succeeded()) {
            // Only a process transport runs tmux on this host; another transport's pid belongs to
            // whatever it talks to.
            if (transport instanceof ProcessTransport) {
                awaitExit(result.stdout(), timeout);
            }
            return;
        }
        if (Versions.absent(result)) {
            return;
        }
        if (!isAlive(timeout)) {
            return;
        }
        throw new CommandRejectedException(
                "could not kill the server" + ErrorText.suffix(result.stderr()),
                "kill-server",
                result.exitCode(),
                result.stderr());
    }

    /**
     * tmux answers {@code kill-server} before its daemon exits, and the daemon keeps its socket
     * until every client has gone, so a server started straight afterwards could reach the dying
     * one. Waits only for a process of this user that is tmux, or is already exiting.
     */
    private static void awaitExit(List<String> reported, Duration timeout) {
        if (reported.size() != 1) {
            return;
        }
        long pid;
        try {
            pid = Long.parseLong(reported.getFirst().strip());
        } catch (NumberFormatException notAPid) {
            return;
        }
        // A daemon already exiting has no readable command and still has to be waited for; its
        // user stays readable. Another user's process never has a readable command, so the user
        // is what keeps an unrelated pid from being waited on.
        Optional<String> me = ProcessHandle.current().info().user();
        Optional<ProcessHandle> daemon = ProcessHandle.of(pid)
                .filter(handle -> me.isPresent() && handle.info().user().equals(me))
                .filter(handle -> handle.info()
                        .command()
                        .map(command -> command.contains("tmux"))
                        .orElse(true));
        if (daemon.isEmpty()) {
            return;
        }
        try {
            daemon.get().onExit().get(timeout.toNanos(), java.util.concurrent.TimeUnit.NANOSECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new DispatchException.Failed(
                    "interrupted waiting for tmux server " + pid + " to exit", DispatchOutcome.COMPLETE, interrupted);
        } catch (java.util.concurrent.TimeoutException late) {
            throw new DispatchException.TimedOut(
                    "tmux server " + pid + " was still running " + timeout + " after kill-server",
                    DispatchOutcome.COMPLETE,
                    late);
        } catch (java.util.concurrent.ExecutionException unexpected) {
            throw new DispatchException.Failed(
                    "could not wait for tmux server " + pid + " to exit",
                    DispatchOutcome.COMPLETE,
                    unexpected.getCause());
        }
    }

    /**
     * Collects several commands to run in one tmux invocation.
     *
     * <p>Each operation gets its own outcome. tmux discards a group after the first failure, so a
     * single exit status cannot say which command failed or which never ran.
     *
     * <p>Nested tmux command strings ({@code if-shell}, {@code run-shell -C}, hooks, brace blocks,
     * {@code source-file}) are not checked; do not nest a command this library refuses.
     */
    @Operation(Kind.CAPTURED)
    public Batch batch() {
        return new Batch(commands -> execute(request(commands, config.defaultTimeout(), "")));
    }

    /**
     * Collects a group that may wait for a release through this server's transport.
     *
     * <p>The transport reserves admission capacity for ordinary release commands. Encoding and
     * positional attribution match {@link #batch()}.
     */
    @Operation(Kind.CAPTURED)
    public Batch batchReservingCapacity() {
        return new Batch(commands -> executeWaiting(request(commands, config.defaultTimeout(), "")));
    }

    /**
     * Starts a chain of commands where each one acts on what the last one made.
     *
     * <p>tmux moves its own current target as a group runs, so a chain needs no round trip to learn
     * the id of a window or pane it just created.
     *
     * <p>Nested tmux command strings ({@code if-shell}, {@code run-shell -C}, hooks, brace blocks,
     * {@code source-file}) are not checked; do not nest a command this library refuses.
     */
    @Operation(Kind.CAPTURED)
    public CommandChain chain() {
        return new CommandChain(batch(), this::versionForCreation);
    }

    /** Starts an implicit-target chain while reserving transport capacity for its release. */
    @Operation(Kind.CAPTURED)
    public CommandChain chainReservingCapacity() {
        return new CommandChain(batchReservingCapacity(), this::versionForCreation);
    }

    /**
     * Expands a tmux format against the server, and answers with what it came to.
     *
     * <p>The server-wide counterpart to {@link Pane#expand}: fields such as {@code #{pid}} and
     * {@code #{version}} that belong to no session in particular.
     *
     * @param format a tmux format, usually of the shape {@code #{name}}
     * @return the expansion, whole when it spans lines and empty when the format expanded to
     *     nothing
     */
    @Operation(Kind.READ)
    public String expand(String format) {
        Objects.requireNonNull(format, "format");
        return PrintedText.printed(run(List.of("display-message", "-p", "--", PrintedText.expansion(format)))
                .stdout());
    }

    /**
     * Runs one read with the server's version printed first in the same invocation, and answers
     * with its output as tmux held the text, and without that version line. Line breaks at
     * the end of the output are kept.
     */
    CommandResult printed(@Nullable ServerSnapshot snapshot, List<String> argv) {
        List<List<String>> group = PrintedText.framed(argv);
        CommandResult result = snapshot == null
                ? execute(request(group, config.defaultTimeout(), ""))
                : fence.guarded(snapshot, CommandStrings.group(group), "", TmuxFeatures.Intent.literal(group));
        return PrintedText.unwrap(result);
    }

    /** Shell commands run by tmux, and tmux commands chosen by a shell exit status. */
    @Operation(Kind.CAPTURED)
    public Shell shell() {
        return new Shell(this);
    }

    /** The commands this tmux knows. */
    @Operation(Kind.CAPTURED)
    public Commands commands() {
        return new Commands(this);
    }

    /** Locks every client attached to this server. */
    @Operation(Kind.MUTATION)
    public void lock() {
        run(List.of("lock-server"));
    }

    /** The server's message log. */
    @Operation(Kind.CAPTURED)
    public MessageLog messageLog() {
        return new MessageLog(this);
    }

    /** The command prompt's history. */
    @Operation(Kind.CAPTURED)
    public Prompt prompt() {
        return new Prompt(this);
    }

    /**
     * Runs a read that tmux would otherwise answer by starting a daemon.
     *
     * <p>{@code list-keys} and {@code list-commands} are answered from the binary's own tables, and
     * tmux starts a server to do it rather than reporting that there is none — so reading the key
     * bindings of an endpoint nothing serves left a daemon behind, which is the opposite of a read.
     * {@code -N} says not to, on every supported release, and tmux then reports the absent server
     * the way every other read does.
     */
    CommandResult withoutStartingServer(List<String> command) {
        List<String> argv = new ArrayList<>(config.endpointCommand());
        argv.add(1, "-N");
        CommandResult result = execute(new CommandRequest(argv, List.of(command), config.defaultTimeout(), ""));
        if (result.succeeded()) {
            return result;
        }
        throw failed(command.getFirst(), result);
    }

    /** One of this server's wait-for channels, which is where a signal is sent and waited for. */
    @Operation(Kind.CAPTURED)
    public Channel channel(String name) {
        return new Channel(this, name);
    }

    /** Reads only validated tmux variable names, never caller-authored format syntax. */
    @ReadOnly
    @Operation(Kind.READ)
    public Map<String, String> variables(List<String> names) {
        return variables(names, this::expand);
    }

    Map<String, String> variables(List<String> names, Function<String, String> expand) {
        Objects.requireNonNull(expand, "expand");
        RowFormat format = RowFormat.of(requireVariableNames(names).toArray(String[]::new));
        // One expansion for every name, not one per name: they are read at the same moment, and a
        // caller asking for eight fields no longer pays for eight tmux processes.
        List<RowFormat.Row> rows =
                format.rows(List.of(expand.apply(format.template()).split("\n", -1)));
        if (rows.size() != 1) {
            throw new MalformedResponseException("tmux answered " + rows.size() + " rows for one set of variables");
        }
        Map<String, String> values = new LinkedHashMap<>();
        for (String name : names) {
            values.put(name, rows.getFirst().text(name));
        }
        return Collections.unmodifiableMap(values);
    }

    /**
     * Chosen fields for every pane on the server, from one listing.
     *
     * <p>For what a capture does not carry — {@code pane_tty}, {@code pane_dead_status}, {@code
     * pane_start_command}, any of tmux's pane formats. Asking each pane is a tmux process per pane
     * and a view no single moment held; this is one {@code list-panes}, so every value is from the
     * same instant.
     *
     * <pre>{@code
     * // Given: Server server
     * Map<PaneId, Map<String, String>> ttys = server.paneFields(List.of("pane_tty", "pane_dead"));
     * }</pre>
     *
     * @param names tmux format variable names, at most 32
     * @return each pane's values keyed by the names asked for, in tmux's pane order
     * @throws IllegalArgumentException if a name is not a tmux variable name
     * @throws ServerUnavailableException if no daemon is running
     * @throws LibTmuxException if the listing otherwise fails
     */
    @ReadOnly
    @Operation(Kind.READ)
    public Map<PaneId, Map<String, String>> paneFields(List<String> names) {
        List<String> fields = new ArrayList<>(List.of("pane_id"));
        fields.addAll(requireVariableNames(names));
        RowFormat format = RowFormat.of(fields.toArray(String[]::new));
        Map<PaneId, Map<String, String>> panes = new LinkedHashMap<>();
        for (RowFormat.Row row : format.rows(
                PrintedText.printedRows(run(List.of("list-panes", "-a", "-F", PrintedText.versioned(format.template())))
                        .stdout()))) {
            Map<String, String> values = new LinkedHashMap<>();
            for (String name : names) {
                values.put(name, row.text(name));
            }
            panes.put(new PaneId(row.text("pane_id")), Collections.unmodifiableMap(values));
        }
        return Collections.unmodifiableMap(panes);
    }

    private static List<String> requireVariableNames(List<String> names) {
        Objects.requireNonNull(names, "names");
        if (names.isEmpty()) {
            throw new IllegalArgumentException("variable names are empty");
        }
        if (names.size() > 32) {
            throw new IllegalArgumentException("at most 32 tmux variables may be read at once");
        }
        for (String name : names) {
            if (!VARIABLE_NAME.matcher(name).matches()) {
                throw new IllegalArgumentException(
                        "invalid tmux variable '" + name + "'; expected [A-Za-z][A-Za-z0-9_]*");
            }
        }
        return names;
    }

    WakeReason awaitChannel(String channel, Duration timeout, boolean reserveSignalCapacity)
            throws InterruptedException {
        try {
            CommandRequest request = request(List.of("wait-for", "--", channel), timeout);
            if (reserveSignalCapacity) {
                executeWaiting(request);
            } else {
                execute(request);
            }
        } catch (DispatchException.TimedOut e) {
            if (Thread.interrupted()) {
                throw cancelled("channel " + channel, e);
            }
            if (reserveSignalCapacity && e.outcome() == DispatchOutcome.NOT_DISPATCHED) {
                throw e;
            }
            // The transport killed the waiting client at the deadline; nothing signalled it.
            return isAlive() ? WakeReason.TIMED_OUT : WakeReason.SERVER_GONE;
        } catch (DispatchException e) {
            if (Thread.interrupted()) {
                throw cancelled("channel " + channel, e);
            }
            throw e;
        }
        return isAlive() ? WakeReason.SIGNALLED : WakeReason.SERVER_GONE;
    }

    /**
     * A cancelled wait, told from a wait that failed.
     *
     * <p>A transport cannot raise {@link InterruptedException}: its one method does not declare one.
     * So it re-sets the flag and reports the failure the interrupt caused, and the flag is what says
     * which of the two happened. Reported the way {@link Pane#awaitText} reports it, because a caller
     * cancelling one wait and cancelling the other is doing the same thing.
     */
    private static InterruptedException cancelled(String what, Throwable cause) {
        InterruptedException interrupted = new InterruptedException("interrupted while waiting on " + what);
        interrupted.initCause(cause);
        return interrupted;
    }

    /**
     * That failure, unless it is how the transport reported an interrupt.
     *
     * @since 0.1.6
     */
    static LibTmuxException unlessInterrupted(String what, LibTmuxException failure) throws InterruptedException {
        if (Thread.interrupted()) {
            throw cancelled(what, failure);
        }
        return failure;
    }

    /** The server's key bindings: {@code prefix} when binding, every table when listing. */
    @Operation(Kind.CAPTURED)
    public Keys keys() {
        return new Keys(this, null);
    }

    /** The server's paste buffers, which every session shares. */
    @Operation(Kind.CAPTURED)
    public Buffers buffers() {
        return new Buffers(this);
    }

    /**
     * Runs a file of tmux commands, as a configuration file would be run.
     *
     * @throws LibTmuxException if tmux could not read or run it
     */
    @Operation(Kind.MUTATION)
    public void sourceFile(Path file) {
        run(List.of("source-file", "--", file.toString()));
    }

    /** The server-wide options, the ones tmux keeps once per server. */
    @Operation(Kind.CAPTURED)
    public Options options() {
        return Options.server(this);
    }

    /** The global session options every session inherits unless it sets its own. */
    @Operation(Kind.CAPTURED)
    public Options globalOptions() {
        return Options.global(this);
    }

    /**
     * The server's environment, which every session inherits and every new process is given.
     *
     * <p>Set here to change what a pane opened later sees — a refreshed {@code SSH_AUTH_SOCK} after
     * reconnecting, say. A pane already running has its own copy and is not affected.
     */
    @Operation(Kind.CAPTURED)
    public Environment environment() {
        return Environment.global(this);
    }

    /** The global hooks every session inherits. */
    @Operation(Kind.CAPTURED)
    public Hooks hooks() {
        return Hooks.global(this);
    }

    /**
     * Which tmux this server is running.
     *
     * <p>Asked of the running server rather than of the binary, because the server may have been
     * started by a different build than the one this client is invoking.
     *
     * @throws ServerUnavailableException if no daemon is running
     */
    @Operation(Kind.READ)
    public TmuxVersion version() {
        return capture.process()
                .map(SnapshotCapture.ServerProcess::version)
                .orElseThrow(() -> new ServerUnavailableException("no tmux server is answering on this endpoint"));
    }

    /**
     * Requires a compatible daemon, or a compatible executable when this endpoint is unused.
     *
     * <p>Starts no daemon. This checks compatibility at call time; every later operation checks
     * the daemon's version again.
     *
     * @throws UnsupportedFeatureException if the selected tmux is older than the core minimum
     * @throws MalformedResponseException if tmux reports an unrecognized version
     */
    @Operation(Kind.READ)
    public void requireCompatibleTmux() {
        versionForCreation();
    }

    TmuxVersion versionForCreation() {
        return Versions.versionForCreation(transport, request(List.of("-V"), config.defaultTimeout()));
    }

    TmuxVersion version(ServerSnapshot snapshot) {
        return snapshot.serverVersion().orElseGet(this::version);
    }

    /** Which server this is. Every handle taken from it is scoped by this. */
    @Operation(Kind.CAPTURED)
    public ServerIdentity identity() {
        return fence.identity();
    }

    void requireSameServer(Server other) {
        fence.requireSameServer(other);
    }

    void requireSameIncarnation(ServerSnapshot snapshot, Server other, ServerSnapshot otherSnapshot) {
        fence.requireSameIncarnation(snapshot, other, otherSnapshot);
    }

    ServerIdentity identity(ServerSnapshot snapshot) {
        return fence.identity(snapshot);
    }

    /** A server over a transport it owns and closes. */
    @Operation(Kind.LIFECYCLE)
    public static Server open(ServerConfig config) {
        Objects.requireNonNull(config, "config");
        ProcessTransport transport = new ProcessTransport(config.maxConcurrentCommands());
        transport.observe(config.observer());
        return new Server(config, transport, true);
    }

    /**
     * Starts a private tmux server that this handle owns, and returns a client of it.
     *
     * <p>The server has a directory of its own, reads an empty config unless the launch names one,
     * and gets none of the caller's {@code TMUX}, {@code TMUX_PANE} or {@code LIBTMUX_SOCKET*}. It has
     * no session, and keeps running with none. Unlike any other server, closing this one ends the
     * tmux server: {@link #close()} waits until it no longer answers, removes the directory, and
     * throws if the server still answers or a program left another one under the directory.
     *
     * @param launch which tmux to run, and where
     * @throws io.github.libtmux.exception.ServerUnavailableException if tmux could not be started or
     *     did not answer in time; nothing is left behind
     */
    @Operation(Kind.LIFECYCLE)
    public static Server start(ServerLaunch launch) {
        Objects.requireNonNull(launch, "launch");
        PrivateDaemon daemon = PrivateDaemon.start(launch);
        try {
            ServerConfig config = daemon.config();
            ProcessTransport transport = new ProcessTransport(config.maxConcurrentCommands());
            transport.observe(config.observer());
            return new Server(config, transport, true, new PaneEcho(), daemon);
        } catch (RuntimeException failure) {
            try {
                daemon.close();
            } catch (RuntimeException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    /** As {@link #start(ServerLaunch)}, with tmux from {@code PATH} and the default root. */
    @Operation(Kind.LIFECYCLE)
    public static Server start() {
        return start(ServerLaunch.builder().build());
    }

    /** A server over a transport the caller owns. Closing this server never closes it. */
    @Operation(Kind.LIFECYCLE)
    public static Server using(ServerConfig config, TmuxTransport transport) {
        return using(config, transport, new PaneEcho());
    }

    /** As {@link #using(ServerConfig, TmuxTransport)}, with the echo record a gate wants to control. */
    static Server using(ServerConfig config, TmuxTransport transport, PaneEcho echo) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(transport, "transport");
        if (!config.observer().equals(OperationObserver.NONE)) {
            transport.observe(config.observer());
        }
        return new Server(config, transport, false, echo);
    }

    /**
     * This server, with every command bounded by a deadline of the caller's choosing.
     *
     * <p>The per-call deadline. Every read and change made through the result, and through every
     * handle taken from it, gives tmux this long rather than the server's default:
     *
     * <pre>{@code
     * // Given: Server server
     * List<String> screen = server.within(Duration.ofMillis(500)).panes().getFirst().capture();
     * }</pre>
     *
     * <p>Shares this server's transport, so it has the same identity and its handles compare equal
     * to this server's; closing it releases nothing. {@link #toBuilder} is not how to spell this: a
     * server that owns its transport hands a derived server a transport of its own, which a caller
     * bounding many calls would multiply.
     *
     * @throws IllegalArgumentException if the timeout is not positive
     */
    @Operation(Kind.LIFECYCLE)
    public Server within(Duration timeout) {
        Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout is not positive: " + timeout);
        }
        return new Server(config.toBuilder().defaultTimeout(timeout).build(), transport, false, echo);
    }

    /** A builder holding the documented defaults. */
    @Operation(Kind.LIFECYCLE)
    public static Builder builder() {
        return new Builder(ServerConfig.builder(), null);
    }

    /** How this server was configured. */
    @Operation(Kind.CAPTURED)
    public ServerConfig config() {
        return config;
    }

    /**
     * Runs one tmux command against this server.
     *
     * <p>A command this release of tmux mishandles is refused with {@link UnsupportedFeatureException}
     * before it is sent. Nested tmux command strings ({@code if-shell}, {@code run-shell -C},
     * hooks, brace blocks, {@code source-file}) are not checked; do not nest a command this library
     * refuses.
     *
     * @param argv the tmux command and its arguments, each already a separate element
     * @return the result, in which a nonzero exit is data rather than a failure
     */
    @Operation(Kind.MUTATION)
    public CommandResult cmd(String... argv) {
        return cmd(List.of(argv), config.defaultTimeout());
    }

    /**
     * Runs one tmux command against this server.
     *
     * <p>Nested tmux command strings ({@code if-shell}, {@code run-shell -C}, hooks, brace blocks,
     * {@code source-file}) are not checked; do not nest a command this library refuses.
     */
    @Operation(Kind.MUTATION)
    public CommandResult cmd(List<String> argv) {
        return cmd(argv, config.defaultTimeout());
    }

    /**
     * Runs one tmux command against this server, overriding the configured deadline.
     *
     * <p>Nested tmux command strings ({@code if-shell}, {@code run-shell -C}, hooks, brace blocks,
     * {@code source-file}) are not checked; do not nest a command this library refuses.
     */
    @Operation(Kind.MUTATION)
    public CommandResult cmd(List<String> argv, Duration timeout) {
        return cmd(argv, timeout, "");
    }

    /** Package-private so {@link IncarnationFence} can send its guard with the caller's input. */
    CommandResult cmd(List<String> argv, Duration timeout, String input) {
        return execute(request(List.of(argv), timeout, input));
    }

    CommandResult cmd(List<String> argv, Duration timeout, String input, TmuxFeatures.Intent intent) {
        requireOpen();
        return Versions.execute(transport, request(List.of(argv), timeout, input), false, intent);
    }

    private CommandResult execute(CommandRequest request) {
        requireOpen();
        return Versions.execute(transport, request, false);
    }

    private CommandResult executeWaiting(CommandRequest request) {
        requireOpen();
        return Versions.execute(transport, request, true);
    }

    private CommandRequest request(List<String> argv, Duration timeout) {
        return request(List.of(argv), timeout, "");
    }

    private CommandRequest request(List<List<String>> commands, Duration timeout, String input) {
        requireOpen();
        return new CommandRequest(config.endpointCommand(), commands, timeout, input);
    }

    private void requireOpen() {
        if (closed.get()) {
            throw new ServerClosedException("server is closed", DispatchOutcome.NOT_DISPATCHED);
        }
    }

    /**
     * Attaches a control client to this session's server, and only to the process this capture
     * named.
     *
     * <p>The client is started by this server's transport. A transport that cannot start processes
     * fails here rather than attaching on the local machine. The process id is checked before the
     * client starts and again on the client itself; a server that has taken over the socket is
     * detached before this client changes it.
     *
     * @param session a session captured from this server
     * @throws TargetGoneException if that process is no longer the one on this socket
     * @throws IllegalArgumentException if the session belongs to another server
     * @throws IllegalStateException if this server is closed, or its transport starts no control client
     */
    @Operation(Kind.LIFECYCLE)
    public ControlClient control(Session session) {
        return control(session, config.defaultTimeout());
    }

    /**
     * As {@link #control(Session)}, with the caller's deadline for the attach and the identity read.
     *
     * @param timeout how long to wait for the client to become ready
     */
    @Operation(Kind.LIFECYCLE)
    public ControlClient control(Session session, Duration timeout) {
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(timeout, "timeout");
        if (!session.server().identity().equals(identity())) {
            throw new IllegalArgumentException("session belongs to another server");
        }
        requireOpen();
        ServerSnapshot captured = session.snapshot();
        // Before the identity read below, so an unsupported daemon is refused without running anything on it.
        // The hook-free probe, not version(captured): an unversioned capture would read it with display-message.
        TmuxVersion daemon = captured.serverVersion().orElseGet(this::versionForCreation);
        io.github.libtmux.internal.ControlAcquisition.requireSupported(daemon);
        long pid = captured.serverPid()
                .orElseThrow(() -> new IllegalStateException("a live handle has no server process identity"));
        ControlCarrier carrier = transport
                .controlCarrier()
                .orElseThrow(() -> new IllegalStateException("this transport does not start control clients"));
        return ControlClient.attach(
                carrier, config, session.id(), pid, captured.serverStartTime(), daemon.toString(), timeout);
    }

    /**
     * Captures the whole hierarchy in at most four listings, retrying once if the server is
     * replaced.
     *
     * <p>One server-wide listing per kind of object, so ordering and membership stay tmux's decision
     * rather than being re-derived from another listing's rows.
     *
     * <p>A failed read throws, including when no daemon is running. An empty graph means a live
     * server successfully reported no sessions.
     *
     * @throws ServerUnavailableException if no daemon is running
     * @throws LibTmuxException if a listing otherwise fails or the listings cannot form one valid
     *     snapshot
     */
    @Operation(Kind.READ)
    public ServerSnapshot snapshot() {
        requireOpen();
        return capture.attempt()
                .or(capture::attempt)
                .orElseThrow(() ->
                        new TargetGoneException("the tmux server was replaced twice while one snapshot was captured"));
    }

    private ServerSnapshot captured(FilterExpr<?> expression, String... listing) {
        return TmuxFilters.format(expression)
                .map(format -> capture.sessionsWhere(format, listing))
                .orElseGet(this::snapshot);
    }

    /**
     * The sessions this expression matches, captured now.
     *
     * <p>A safe expression is sent as {@code list-sessions -f}. The sessions that come back are still
     * tested with the expression. A relation, or an expression tmux cannot apply, reads the whole server and
     * filters that capture; a filtered read that finds nothing is the answer.
     *
     * @return an immutable list in tmux order
     * @throws ServerUnavailableException if no daemon is running
     * @throws LibTmuxException if the capture otherwise fails
     */
    @ReadOnly
    @Operation(Kind.READ)
    public List<Session> sessions(FilterExpr<Session> expression) {
        Objects.requireNonNull(expression, "expression");
        ServerSnapshot captured = captured(expression, "list-sessions");
        return captured.sessions().stream()
                .map(session -> new Session(this, captured, session))
                .filter(expression)
                .toList();
    }

    /**
     * Captures metadata and entity handles from one observed hierarchy.
     *
     * <p>Accessing the returned view or its captured relations issues no commands. Acquisition
     * uses the same consistency checks and replacement retry as {@link #snapshot()}.
     *
     * @throws ServerUnavailableException if no daemon is running
     * @throws LibTmuxException if the capture otherwise fails
     */
    @Operation(Kind.READ)
    public CapturedServer captureServer() {
        return new CapturedServer(this, snapshot());
    }

    /**
     * Every session, captured now.
     *
     * <p>Returns an immutable list in tmux order. Empty means a live server reported no sessions.
     *
     * @throws ServerUnavailableException if no daemon is running
     * @throws LibTmuxException if the capture otherwise fails
     */
    @ReadOnly
    @Operation(Kind.READ)
    public List<Session> sessions() {
        ServerSnapshot captured = snapshot();
        return captured.sessions().stream()
                .map(session -> new Session(this, captured, session))
                .toList();
    }

    /**
     * Captures every winlink, preserving each session and index placement.
     *
     * @return an immutable list in tmux order
     * @throws ServerUnavailableException if no daemon is running
     * @throws LibTmuxException if the capture otherwise fails
     */
    @ReadOnly
    @Operation(Kind.READ)
    public List<Window> windows() {
        ServerSnapshot captured = snapshot();
        return captured.windows().stream()
                .map(window -> new Window(this, captured, window))
                .toList();
    }

    /**
     * The winlinks this expression matches, captured now.
     *
     * <p>A safe expression is sent as {@code list-windows -f}. The winlinks that come back are still
     * tested with the expression. A relation, or an expression tmux cannot apply, reads the whole server and
     * filters that capture; a filtered read that finds nothing is the answer.
     *
     * @return an immutable list in tmux order
     * @throws ServerUnavailableException if no daemon is running
     * @throws LibTmuxException if the capture otherwise fails
     */
    @ReadOnly
    @Operation(Kind.READ)
    public List<Window> windows(FilterExpr<Window> expression) {
        Objects.requireNonNull(expression, "expression");
        ServerSnapshot captured = captured(expression, "list-windows", "-a");
        return captured.windows().stream()
                .map(window -> new Window(this, captured, window))
                .filter(expression)
                .toList();
    }

    /**
     * Captures every pane on the server.
     *
     * @return an immutable list in tmux order
     * @throws ServerUnavailableException if no daemon is running
     * @throws LibTmuxException if the capture otherwise fails
     */
    @ReadOnly
    @Operation(Kind.READ)
    public List<Pane> panes() {
        ServerSnapshot captured = snapshot();
        return captured.panes().stream()
                .map(pane -> new Pane(this, captured, pane))
                .toList();
    }

    /**
     * The panes this expression matches, captured now.
     *
     * <p>A safe expression is sent as {@code list-panes -f}. The panes that come back are still
     * tested with the expression. An expression tmux cannot apply reads the whole server and filters that
     * capture; a filtered read that finds nothing is the answer.
     *
     * @return an immutable list in tmux order
     * @throws ServerUnavailableException if no daemon is running
     * @throws LibTmuxException if the capture otherwise fails
     */
    @ReadOnly
    @Operation(Kind.READ)
    public List<Pane> panes(FilterExpr<Pane> expression) {
        Objects.requireNonNull(expression, "expression");
        ServerSnapshot captured = captured(expression, "list-panes", "-a");
        return captured.panes().stream()
                .map(pane -> new Pane(this, captured, pane))
                .filter(expression)
                .toList();
    }

    /**
     * The one session this expression matches, captured now, or empty when none does.
     *
     * <p>Reads as {@link #sessions(FilterExpr)} does.
     *
     * @throws CardinalityException.MultipleMatches if more than one session matches; its count is
     *     exact, since the whole capture is in hand
     * @throws ServerUnavailableException if no daemon is running
     */
    @Operation(Kind.READ)
    public Optional<Session> session(FilterExpr<Session> expression) {
        return atMostOne("session", sessions(expression));
    }

    /**
     * The one window link this expression matches, captured now, or empty when none does.
     *
     * <p>Reads as {@link #windows(FilterExpr)} does. A window linked into two sessions is two links,
     * so an expression naming it matches twice.
     *
     * @throws CardinalityException.MultipleMatches if more than one link matches
     * @throws ServerUnavailableException if no daemon is running
     */
    @Operation(Kind.READ)
    public Optional<Window> window(FilterExpr<Window> expression) {
        return atMostOne("window", windows(expression));
    }

    /**
     * The one pane this expression matches, captured now, or empty when none does.
     *
     * <p>Reads as {@link #panes(FilterExpr)} does.
     *
     * @throws CardinalityException.MultipleMatches if more than one pane matches
     * @throws ServerUnavailableException if no daemon is running
     */
    @Operation(Kind.READ)
    public Optional<Pane> pane(FilterExpr<Pane> expression) {
        return atMostOne("pane", panes(expression));
    }

    private static <T> Optional<T> atMostOne(String what, List<T> matches) {
        return switch (matches.size()) {
            case 0 -> Optional.empty();
            case 1 -> Optional.of(matches.getFirst());
            default ->
                throw new CardinalityException.MultipleMatches(
                        "expected at most one " + what + ", found " + matches.size() + ", starting with "
                                + matches.get(0) + " and " + matches.get(1),
                        matches.size());
        };
    }

    /**
     * How many tmux commands this server's transport runs at once, from {@link
     * ServerConfig#maxConcurrentCommands()} for a server {@link #open}ed here.
     *
     * @return the bound, or {@link Integer#MAX_VALUE} for a transport that sets none
     */
    @Operation(Kind.CAPTURED)
    public int admissionBound() {
        return transport.admissionBound();
    }

    /**
     * The session with this name, captured now.
     *
     * <p>A name tmux can compare as a format is read with {@code list-sessions -f} and then only that
     * session's windows and panes. A name containing {@code ,}, {@code #}, <code>{</code>,
     * <code>}</code>, {@code :}, or a backslash falls back to a whole-server capture. The name is
     * matched exactly; tmux would otherwise take a prefix, so asking for {@code build} could answer
     * with {@code build-cache}. It is matched as tmux stores it, which can differ from how it was
     * given: every release doubles a backslash, and releases before 3.7 store {@code .} and
     * {@code :} as {@code _}. The name {@link Session#name} reports is found as well.
     *
     * <p>Empty means a successful capture did not contain that name. Capture failures throw.
     *
     * @throws ServerUnavailableException if no daemon is running
     * @throws LibTmuxException if the capture otherwise fails
     */
    @Operation(Kind.READ)
    public Optional<Session> session(String name) {
        Objects.requireNonNull(name, "name");
        ServerSnapshot captured = capture.sessionsNamed(name).orElseGet(this::snapshot);
        return TmuxFormats.storedNames(name, version(captured)).stream()
                .flatMap(stored -> captured.session(stored).stream())
                .findFirst()
                .map(session -> new Session(this, captured, session));
    }

    /**
     * The session with this id, captured now.
     *
     * @return empty only when a successful capture contains no match
     * @throws ServerUnavailableException if no daemon is running
     * @throws LibTmuxException if the capture otherwise fails
     */
    @Operation(Kind.READ)
    public Optional<Session> session(SessionId id) {
        Objects.requireNonNull(id, "id");
        return one(id.value(), "session_id");
    }

    private Optional<Session> one(String target, String field) {
        if (!TmuxFilters.literal(target)) {
            ServerSnapshot captured = snapshot();
            return field.equals("session_id")
                    ? captured.session(new SessionId(target)).map(session -> new Session(this, captured, session))
                    : captured.session(target).map(session -> new Session(this, captured, session));
        }
        return capture.oneSession(target, field)
                .flatMap(captured -> field.equals("session_id")
                        ? captured.session(new SessionId(target)).map(session -> new Session(this, captured, session))
                        : captured.session(target).map(session -> new Session(this, captured, session)));
    }

    /**
     * The pane with this id, captured now.
     *
     * @return empty only when a successful capture contains no match
     * @throws ServerUnavailableException if no daemon is running
     * @throws LibTmuxException if the capture otherwise fails
     */
    @Operation(Kind.READ)
    public Optional<Pane> pane(PaneId id) {
        Objects.requireNonNull(id, "id");
        if (!TmuxFilters.literal(id.value())) {
            return paneFrom(snapshot(), id);
        }
        return capture.sessionsHolding(id).flatMap(captured -> paneFrom(captured, id));
    }

    private Optional<Pane> paneFrom(ServerSnapshot captured, PaneId id) {
        return captured.panes().stream()
                .filter(pane -> pane.id().equals(id))
                .findFirst()
                .map(pane -> new Pane(this, captured, pane));
    }

    /**
     * The winlink at this exact position, captured now.
     *
     * @return empty only when a successful capture contains no match
     * @throws ServerUnavailableException if no daemon is running
     * @throws LibTmuxException if the capture otherwise fails
     */
    @Operation(Kind.READ)
    public Optional<Window> window(WindowContext context) {
        Objects.requireNonNull(context, "context");
        ServerSnapshot captured = snapshot();
        return captured.window(context).map(window -> new Window(this, captured, window));
    }

    /**
     * Every winlink of the window with this id, captured now.
     *
     * <p>A list, not an {@link Optional}, and that is the whole point. One window can be linked into
     * several sessions, and each link is a separate handle with its own index and its own active
     * flag. A finder that answered with the first would quietly act on whichever link tmux happened
     * to list first — so this hands back all of them and lets the caller say which it meant, or use
     * {@link #window(WindowContext)} to name one exactly.
     *
     * @return an immutable list in tmux order, empty if the window was not found
     * @throws ServerUnavailableException if no daemon is running
     * @throws LibTmuxException if the capture otherwise fails
     */
    @ReadOnly
    @Operation(Kind.READ)
    public List<Window> windows(WindowId id) {
        Objects.requireNonNull(id, "id");
        ServerSnapshot captured = snapshot();
        return captured.windows().stream()
                .filter(window -> window.context().window().equals(id))
                .map(window -> new Window(this, captured, window))
                .toList();
    }

    /**
     * Captures every attached client.
     *
     * @return an immutable list in tmux order
     * @throws ServerUnavailableException if no daemon is running
     * @throws LibTmuxException if the capture otherwise fails
     */
    @ReadOnly
    @Operation(Kind.READ)
    public List<Client> clients() {
        ServerSnapshot captured = snapshot();
        return captured.clients().stream()
                .map(client -> new Client(this, captured, client))
                .toList();
    }

    /**
     * Captures every session a client is attached to.
     *
     * @return an immutable list in tmux order
     * @throws ServerUnavailableException if no daemon is running
     * @throws LibTmuxException if the capture otherwise fails
     */
    @ReadOnly
    @Operation(Kind.READ)
    public List<Session> attachedSessions() {
        return sessions().stream().filter(Session::attached).toList();
    }

    /**
     * Runs a command that is expected to work, and raises when it did not.
     *
     * <p>The counterpart to {@link #cmd}: use this when a nonzero exit means the thing you asked for
     * did not happen, and {@code cmd} when a nonzero exit is an answer you want to inspect. tmux
     * reports an ordinary miss and a real problem the same way, so only the caller knows which it is.
     *
     * @throws LibTmuxException if tmux reported a nonzero exit
     */
    @Operation(Kind.MUTATION)
    public CommandResult run(List<String> argv) {
        CommandResult result = cmd(argv);
        if (!result.succeeded()) {
            throw failed(argv.getFirst(), result);
        }
        return result;
    }

    CommandResult cmd(ServerSnapshot snapshot, List<String> argv) {
        return fence.guarded(snapshot, CommandStrings.stringify(argv), "", TmuxFeatures.Intent.literal(List.of(argv)));
    }

    /** A batch whose every command is refused once this handle's server has been replaced. */
    Batch batch(ServerSnapshot snapshot) {
        return new Batch(commands ->
                fence.guarded(snapshot, CommandStrings.group(commands), "", TmuxFeatures.Intent.literal(commands)));
    }

    /**
     * As {@link #batch(ServerSnapshot)}, fenced against an identity read separately.
     *
     * <p>Both halves, because a pid alone is reusable: a tmux started on the pid of the one just
     * probed, as a container's first processes often are, would answer as if it were the server the
     * rows are being read from. Its start time is not the same.
     */
    Batch batch(long pid, long startTime) {
        String condition = IncarnationFence.incarnation(pid, java.util.OptionalLong.of(startTime));
        return new Batch(commands -> fence.guarded(
                pid, condition, CommandStrings.group(commands), "", TmuxFeatures.Intent.literal(commands)));
    }

    CommandResult run(ServerSnapshot snapshot, List<String> argv) {
        CommandResult result = cmd(snapshot, argv);
        if (!result.succeeded()) {
            throw failed(argv.getFirst(), result);
        }
        return result;
    }

    /**
     * Runs several commands in one invocation, so nothing of this caller's happens between them.
     *
     * <p>tmux carries a group to its server as one message and runs it there, so a caller that stops
     * partway cannot leave the group half applied. That is what an operation whose second command
     * cleans up after its first needs.
     */
    CommandResult runTogether(ServerSnapshot snapshot, List<List<String>> commands) {
        return runTogether(snapshot, "", commands);
    }

    /** As {@link #runTogether}, with {@code input} on tmux's standard input for the group to read. */
    CommandResult runTogether(ServerSnapshot snapshot, String input, List<List<String>> commands) {
        return runTogether(snapshot, input, commands, false);
    }

    CommandResult runTogether(
            ServerSnapshot snapshot, String input, List<List<String>> commands, boolean namedBufferCleanup) {
        CommandResult result = fence.guarded(
                snapshot,
                CommandStrings.group(commands),
                input,
                new TmuxFeatures.Intent(commands, false, namedBufferCleanup));
        if (!result.succeeded()) {
            throw failedTogether(commands, result);
        }
        return result;
    }

    /**
     * As {@link #runTogether}, for a caller that can tell from the answer whether the group ran.
     *
     * @since 0.1.6
     */
    CommandResult tryTogether(ServerSnapshot snapshot, List<List<String>> commands) {
        return fence.guarded(
                snapshot, CommandStrings.group(commands), "", new TmuxFeatures.Intent(commands, false, false));
    }

    /**
     * As {@link #tryTogether(ServerSnapshot, List)}, while a condition is true of {@code target}, and
     * {@code otherwise} in the group's place while it is not.
     *
     * @since 0.1.6
     */
    CommandResult tryTogether(
            ServerSnapshot snapshot,
            String target,
            String condition,
            List<List<String>> commands,
            List<String> otherwise) {
        return fence.guardedWhile(snapshot, target, condition, commands, otherwise);
    }

    /**
     * The failure of a group, which names every command in it because tmux does not say which failed.
     *
     * @since 0.1.6
     */
    LibTmuxException failedTogether(List<List<String>> commands, CommandResult result) {
        return failed(commands.stream().map(List::getFirst).collect(Collectors.joining(" then ")), result);
    }

    CommandResult runBreak(ServerSnapshot snapshot, List<List<String>> commands, TmuxVersion version, boolean named) {
        long pid = snapshot.serverPid().orElseThrow();
        String condition = "#{&&:" + IncarnationFence.incarnation(pid, snapshot.serverStartTime()) + ",#{==:#{version},"
                + version + "}}";
        CommandResult result = fence.guarded(
                pid, condition, CommandStrings.group(commands), "", new TmuxFeatures.Intent(commands, named, false));
        if (!result.succeeded()) throw failed(commands.getFirst().getFirst(), result);
        return result;
    }

    /** As {@link #run(ServerSnapshot, List)}, refused as well once the window has been replaced. */
    CommandResult run(ServerSnapshot snapshot, WindowContext expected, List<String> argv) {
        return fence.run(snapshot, expected, argv);
    }

    CommandResult runAtLink(
            ServerSnapshot snapshot, WindowContext expected, PaneId paneId, List<List<String>> commands) {
        return fence.runAtLink(snapshot, expected, paneId, commands, TmuxFeatures.Intent.literal(commands));
    }

    CommandResult runAtLinkUnsynchronized(
            ServerSnapshot snapshot, WindowContext expected, PaneId paneId, List<List<String>> commands) {
        return fence.runAtLinkUnsynchronized(
                snapshot, expected, paneId, commands, TmuxFeatures.Intent.literal(commands));
    }

    ServerSnapshot refresh(ServerSnapshot previous) {
        ServerSnapshot fresh = snapshot();
        if (!identity(previous).equals(identity(fresh))) {
            throw new TargetGoneException("the tmux server this handle belonged to has ended");
        }
        return fresh;
    }

    /** A builder holding every configuration and ownership choice this server made. */
    @Operation(Kind.CAPTURED)
    public Builder toBuilder() {
        // An owned transport is not shared: this server will close it, so a derived server gets its own.
        return new Builder(config.toBuilder(), owned ? null : transport);
    }

    /**
     * Releases an owned transport. Idempotent, and never kills tmux, except on a server made by
     * {@link #start(ServerLaunch)}, whose close ends the tmux server it owns.
     *
     * @throws IllegalStateException on a started server, if it still answers afterwards or a program
     *     left another tmux server under its directory
     */
    @Operation(Kind.LIFECYCLE)
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        if (owned) {
            transport.close();
        }
        if (daemon != null) {
            daemon.close();
        }
    }

    /** Collects configuration and the ownership choice, then builds a server. */
    public static final class Builder {

        private final ServerConfig.Builder config;
        private @Nullable TmuxTransport transport;

        private Builder(ServerConfig.Builder config, @Nullable TmuxTransport transport) {
            this.config = config;
            this.transport = transport;
        }

        /** Sets the tmux executable. */
        public Builder binary(String binary) {
            config.binary(binary);
            return this;
        }

        /** Sets which server to talk to. */
        public Builder endpoint(ServerEndpoint endpoint) {
            config.endpoint(endpoint);
            return this;
        }

        /** Pins the config file tmux reads. */
        public Builder configFile(Path configFile) {
            config.configFile(configFile);
            return this;
        }

        /** Sets the deadline a request gets when the caller does not supply one. */
        public Builder defaultTimeout(Duration defaultTimeout) {
            config.defaultTimeout(defaultTimeout);
            return this;
        }

        /** Forces 256-color client support; false preserves terminal detection. */
        public Builder force256Colors(boolean force256Colors) {
            config.force256Colors(force256Colors);
            return this;
        }

        /** Borrows a caller-owned transport, which the built server will never close. */
        public Builder transport(TmuxTransport transport) {
            this.transport = Objects.requireNonNull(transport, "transport");
            return this;
        }

        /** Builds the server, owning a new transport unless one was borrowed. */
        public Server build() {
            return build(System.getenv());
        }

        /** {@link #build()} with the environment passed in, so a test needs no process of its own. */
        Server build(Map<String, String> environment) {
            ServerConfig built = config.build(environment);
            return transport == null ? open(built) : using(built, transport);
        }
    }
}
