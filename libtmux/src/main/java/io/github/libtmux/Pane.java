package io.github.libtmux;

import com.google.errorprone.annotations.CheckReturnValue;
import io.github.libtmux.batch.Batch;
import io.github.libtmux.catalog.Kind;
import io.github.libtmux.catalog.Operation;
import io.github.libtmux.exception.DispatchException;
import io.github.libtmux.exception.LibTmuxException;
import io.github.libtmux.exception.MalformedResponseException;
import io.github.libtmux.exception.ServerUnavailableException;
import io.github.libtmux.exception.TargetGoneException;
import io.github.libtmux.exception.UnencodableTextException;
import io.github.libtmux.exception.UnsupportedFeatureException;
import io.github.libtmux.format.RowFormat;
import io.github.libtmux.internal.support.Capabilities;
import io.github.libtmux.snapshot.PaneState;
import io.github.libtmux.snapshot.ServerSnapshot;
import io.github.libtmux.snapshot.WindowContext;
import io.github.libtmux.transport.DispatchOutcome;
import io.github.libtmux.transport.Idempotence;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import kotlin.annotations.jvm.ReadOnly;

/**
 * One tmux pane, as one capture saw it.
 *
 * <p>Identity is the server and the pane id. An index is state: panes renumber as neighbours come
 * and go.
 *
 * <p>A method named for a captured field returns what {@link #info()} holds and does no I/O;
 * {@link #refresh()} reads again. Every other method asks tmux now.
 *
 * <h2>What is on here</h2>
 *
 * <p>The methods fall into a few groups:
 *
 * <p><strong>Reading the capture.</strong> Read what this capture stored about the pane, and the
 * {@link Server} and {@link Window} it sits in, with no call to tmux. The id is stable and the index
 * is state, since panes renumber as neighbours come and go. {@link #floating} is empty when the
 * running tmux cannot say, which before 3.7 is always, and {@link #pid} is empty when tmux reported no
 * process. {@link #currentPath} throws {@link LibTmuxException} when this JVM cannot represent the
 * directory's name; {@link #currentPathText} is what tmux reported and never throws.
 *
 * <p>{@link #info}, {@link #id}, {@link #index}, {@link #active}, {@link #currentCommand},
 * {@link #floating}, {@link #size}, {@link #position}, {@link #edges}, {@link #title},
 * {@link #currentPath}, {@link #currentPathText}, {@link #pid}, {@link #server()}, {@link #window()}
 *
 * <p><strong>Sending input.</strong> {@link #send} types keys without pressing Enter and
 * {@link #sendLine} presses it, which is how a command gets run. {@link #sendKeys} resolves each entry
 * through tmux's key table and types an unknown name as text; {@link #sendLiteral} types every entry
 * as the characters it spells, so {@code C-c} is three characters. {@link #paste} delivers text as one
 * block through a private buffer that is removed afterwards, throws {@link IllegalArgumentException}
 * for text containing NUL, and throws {@link io.github.libtmux.exception.UnsupportedFeatureException}
 * before tmux 3.4. {@link #noteTyped} tells a later wait about text that reached the pane without
 * passing through this handle.
 *
 * <ul>
 *   <li>Keys and lines: {@link #send}, {@link #sendLine}, {@link #sendKeys}, {@link #sendLiteral}
 *   <li>Pasting: {@link #paste}, {@link #pasteBuffer}
 *   <li>Outside input: {@link #noteTyped}
 * </ul>
 *
 * <p><strong>Reading output.</strong> {@link #capture()} returns the visible content, one element per
 * line, read from tmux now rather than from the capture. Hand it a builder callback or a
 * {@link CaptureSpec}, which may be reused across panes, to read part of the history; that throws
 * {@link io.github.libtmux.exception.UnsupportedFeatureException} when the spec asks for something
 * this server does not have. {@link #pipeTo} sends everything the pane prints to a shell command
 * until {@link #stopPiping}.
 *
 * <p>{@link #capture}, {@link #pipeTo}, {@link #stopPiping}, {@link #clearHistory}
 *
 * <p><strong>Running and waiting.</strong> {@link #run} runs a shell command to its end and answers
 * with its exit status and output, and throws {@link IllegalStateException} when the pane is not
 * running a POSIX shell. Reach for it first when the command is yours. When it is not, the waits poll
 * the screen or the pane's state on a timer and answer with why they ended, which tells text that
 * appeared from text that was already there; a pane killed mid-wait ends {@link #watchText} as an
 * answer rather than an exception. A signal on a {@link Server#channel} is the one exact wait.
 * {@link #dead} reads fresh whether the pane's process has exited, and throws
 * {@link TargetGoneException} when the pane is gone from a server that still answers.
 *
 * <ul>
 *   <li>Run: {@link #run}
 *   <li>Wait: {@link #awaitText}, {@link #watchText}, {@link #await}
 *   <li>Process state: {@link #dead}
 * </ul>
 *
 * <p><strong>Splitting and arranging.</strong> Splitting divides this pane in half, from a builder
 * callback or a reusable {@link SplitSpec}, and returns the pane that appeared. Break the pane out
 * into a window of its own, join it into another window, swap it with another pane, resize it by a
 * number of cells in one direction or to exact dimensions, or make it the active pane. An unnamed
 * {@link #breakOut()} throws {@link io.github.libtmux.exception.UnsupportedFeatureException} on exact
 * tmux 3.7, which a named break or 3.7a avoids.
 *
 * <ul>
 *   <li>Divide: {@link #split}
 *   <li>Move: {@link #breakOut}, {@link #joinTo}, {@link #swapWith}, {@link #select}
 *   <li>Size: {@link #resize}, {@link #resizeTo}
 * </ul>
 *
 * <p><strong>Modes.</strong> Put the pane into copy mode, read live which mode it is in, as an
 * {@link Optional} that is empty when it is showing its program, or leave whichever mode it is in.
 *
 * <p>{@link #copyMode}, {@link #mode}, {@link #exitMode}
 *
 * <p><strong>Changing the pane.</strong> Retitle it, which returns a replacement capture because this
 * handle keeps its original state; kill what runs here and start the pane's default command, a
 * command in a directory, or a command you give; or close it.
 *
 * <p>{@link #retitle}, {@link #respawn}, {@link #respawnIn}, {@link #kill}
 *
 * <p><strong>Options and hooks.</strong> These reach what is set on this pane alone.
 *
 * <p>{@link #options}, {@link #hooks}
 *
 * <p><strong>Formats and refreshing.</strong> Expand a tmux format, or read several named variables,
 * in this pane's context; or take a new capture to see the pane as it is now. Refreshing leaves this
 * handle unchanged and returns the new one, and throws {@link TargetGoneException} if the pane is
 * gone from a server that still answers.
 *
 * <p>{@link #expand}, {@link #variables}, {@link #refresh}
 */
public final class Pane {

    private static final RowFormat BROKEN_OUT = RowFormat.of("session_id", "window_id", "window_index");

    private static final RowFormat CREATED = RowFormat.of("pane_id");

    private final Server server;
    private final ServerSnapshot snapshot;
    private final PaneState state;

    Pane(Server server, ServerSnapshot snapshot, PaneState state) {
        this.server = server;
        this.snapshot = snapshot;
        this.state = state;
    }

    /** The fields this capture stored. A later title change is not visible here. */
    @Operation(Kind.CAPTURED)
    public PaneState info() {
        return state;
    }

    /** The pane's stable id. */
    @Operation(Kind.CAPTURED)
    public PaneId id() {
        return state.id();
    }

    /** The pane's position, which shifts as neighbours come and go. */
    @Operation(Kind.CAPTURED)
    public int index() {
        return state.index();
    }

    /** Whether this was its window's active pane when captured. */
    @Operation(Kind.CAPTURED)
    public boolean active() {
        return state.active();
    }

    /** The command tmux reported running here. */
    @Operation(Kind.CAPTURED)
    public String currentCommand() {
        return state.currentCommand();
    }

    /**
     * Whether this pane floats, or empty when the running tmux cannot say.
     *
     * <p>Empty is not "no". tmux before 3.7 expands the format to nothing, and answering {@code false}
     * there would be indistinguishable from a tmux that looked and found the pane was not floating.
     */
    @Operation(Kind.CAPTURED)
    public Optional<Boolean> floating() {
        return state.floating();
    }

    /** How large the pane was when captured, in terminal cells. */
    @Operation(Kind.CAPTURED)
    public Dimensions size() {
        return state.size();
    }

    /** Where the pane's top-left corner sat in its window when captured, in terminal cells. */
    @Operation(Kind.CAPTURED)
    public PanePosition position() {
        return state.position();
    }

    /** The pane title, which a program running inside it can change. */
    @Operation(Kind.CAPTURED)
    public String title() {
        return state.title();
    }

    /**
     * The working directory tmux reported for the pane.
     *
     * <p>Converted on request rather than when the pane was captured, because a directory name is
     * bytes to tmux and this JVM cannot always represent one: converting at capture time would lose
     * every pane on the server over a single pane's directory. {@link #currentPathText()} is the
     * value tmux actually reported, and never throws.
     *
     * @throws LibTmuxException if this JVM's encoding cannot represent the name, which a UTF-8
     *     locale fixes
     */
    @Operation(Kind.CAPTURED)
    public Path currentPath() {
        String reported = state.currentPath();
        try {
            return Path.of(reported);
        } catch (InvalidPathException unrepresentable) {
            throw new UnencodableTextException(
                    "this JVM cannot represent the directory of pane " + state.id()
                            + " as a path; start the JVM in a UTF-8 locale (LC_ALL=C.UTF-8), or read"
                            + " currentPathText()",
                    unrepresentable);
        }
    }

    /** The working directory tmux reported for the pane, exactly as tmux reported it. */
    @Operation(Kind.CAPTURED)
    public String currentPathText() {
        return state.currentPath();
    }

    /**
     * The process id of the program running in the pane, captured at the time of the read this
     * handle came from.
     *
     * <p>Empty means tmux reported no process — never a literal {@code 0}, which would be
     * indistinguishable from a real pid. That covers two different situations this capture cannot
     * tell apart: a pane that never ran one ({@link SplitSpec.Builder#empty()}) and, from tmux 3.8, a
     * pane that ran one and it has since died. Before 3.8 a dead pane still reports its stale pid.
     * {@link #dead()} is the live read that tells a caller which.
     */
    @Operation(Kind.CAPTURED)
    public OptionalLong pid() {
        return state.pid();
    }

    /**
     * Whether this pane's process has exited, read fresh rather than from the capture.
     *
     * <p>Dying is something that happens between reads, so a cached answer would report a pane that
     * died after this handle was captured as alive forever — the trap a snapshot-backed {@code
     * isDead()} would set, which is why there is no such accessor on the capture itself. This asks
     * tmux directly instead, every time.
     *
     * <p>A dead pane is not necessarily a gone one: {@code remain-on-exit} keeps it around, still
     * listed, to be read. A pane with no {@code remain-on-exit} is simply removed once its process
     * exits — {@link #refresh()} on this handle then throws {@link TargetGoneException}, and
     * this method throws too. Unlike every other command {@code Pane} sends, {@code display-message
     * -t} does not error on a target it cannot resolve — it exits 0 with nothing on stdout — so a
     * gone pane looks like a live one that answered nothing rather than like a failure. That empty
     * read, and not a "can't find pane" from tmux, is what this method throws on: a real pane always
     * answers {@code 0} or {@code 1} for this format, never nothing.
     *
     * @throws TargetGoneException if the pane is gone from a server that still answers
     */
    @Operation(Kind.READ)
    public boolean dead() {
        String value = expand("#{pane_dead}");
        if (value.isEmpty()) {
            throw new TargetGoneException("pane " + state.id() + " no longer exists");
        }
        return "1".equals(value);
    }

    /**
     * Grows this pane by a number of cells in one direction.
     *
     * @param direction which way to grow, named rather than flagged
     * @param cells how many terminal cells to grow by
     */
    @Operation(Kind.MUTATION)
    public void resize(Direction direction, int cells) {
        if (cells < 1) {
            throw new IllegalArgumentException("cells is not positive: " + cells);
        }
        server.run(
                snapshot, List.of("resize-pane", "-t", state.id().value(), direction.flag(), Integer.toString(cells)));
    }

    /** Which sides of its window the pane touches. */
    @Operation(Kind.CAPTURED)
    public PaneEdges edges() {
        return state.edges();
    }

    /** Puts this pane into copy mode, where its scrollback can be navigated. */
    @Operation(Kind.MUTATION)
    public void copyMode() {
        server.run(snapshot, List.of("copy-mode", "-t", state.id().value()));
    }

    /**
     * Which mode this pane is in at this moment, or empty when it is in none.
     *
     * <p>Read live rather than from the capture, because entering a mode is something this library
     * does and a caller wants to see the result of.
     *
     * @return the mode, or empty when the pane is showing its program
     * @throws LibTmuxException if this tmux named a mode outside the supported range
     */
    @Operation(Kind.READ)
    public Optional<PaneMode> mode() {
        String reported = expand("#{pane_mode}");
        return reported.isEmpty() ? Optional.empty() : Optional.of(PaneMode.of(reported));
    }

    /**
     * Leaves whichever mode this pane is in.
     *
     * <p>tmux spells this {@code copy-mode -q}, which quits any mode and not only copy mode — a clock
     * and a chooser go the same way. The name is tmux's history rather than its behaviour, so it is
     * not the one exposed here.
     */
    @Operation(Kind.MUTATION)
    public void exitMode() {
        server.run(snapshot, List.of("copy-mode", "-q", "-t", state.id().value()));
    }

    /** Makes this the active pane of its window. */
    @Operation(Kind.MUTATION)
    public void select() {
        server.run(snapshot, List.of("select-pane", "-t", state.id().value()));
    }

    /**
     * Retitles this pane and returns its replacement capture.
     *
     * <p>Retain the result to read the changed title. This handle keeps its original captured state.
     *
     * <p>A program running in the pane can set its own title through an escape sequence, and tmux
     * reports that one instead. This says what the title is now, not what it will stay.
     */
    @CheckReturnValue
    @Operation(Kind.MUTATION)
    public Pane retitle(String title) {
        Objects.requireNonNull(title, "title");
        server.run(snapshot, List.of("select-pane", "-t", state.id().value(), "-T", TmuxFormats.literal(title)));
        return refresh();
    }

    /** Resizes this pane. */
    @Operation(Kind.MUTATION)
    public void resizeTo(Dimensions size) {
        server.run(
                snapshot,
                List.of(
                        "resize-pane",
                        "-t",
                        state.id().value(),
                        "-x",
                        Integer.toString(size.width()),
                        "-y",
                        Integer.toString(size.height())));
    }

    /** The server this pane lives on. */
    @Operation(Kind.CAPTURED)
    public Server server() {
        return server;
    }

    /**
     * Collects commands fenced to the server incarnation that produced this pane.
     *
     * <p>Nested tmux command strings ({@code if-shell}, {@code run-shell -C}, hooks, brace blocks,
     * {@code source-file}) are not checked; do not nest a command this library refuses.
     */
    @Operation(Kind.CAPTURED)
    public Batch batch() {
        return server.batch(snapshot);
    }

    ServerSnapshot snapshot() {
        return snapshot;
    }

    /** The window link this pane was reached through. A pure read of the capture. */
    @Operation(Kind.CAPTURED)
    public Window window() {
        return snapshot.window(state.context())
                .map(window -> new Window(server, snapshot, window))
                .orElseThrow(
                        () -> new MalformedResponseException("the capture holds a pane whose window it never saw"));
    }

    /** This pane's own hooks. */
    @Operation(Kind.CAPTURED)
    public Hooks hooks() {
        return Hooks.pane(server, snapshot, state.id());
    }

    /** This pane's own options. */
    @Operation(Kind.CAPTURED)
    public Options options() {
        return Options.pane(server, snapshot, state.id());
    }

    /** This pane's visible content, one element per line. */
    @ReadOnly
    @Operation(Kind.READ)
    public List<String> capture() {
        return capture(CaptureSpec.builder().build());
    }

    /**
     * Notes text that reached this pane without going through this handle, so a wait discounts its
     * echo the way it discounts text sent through {@link #sendLiteral}.
     *
     * <p>Use this for input delivered outside this handle. Input sent through {@link #sendKeys}
     * or {@link #sendLiteral} already records synchronized recipients. Include a trailing line break
     * when the external write submitted its line; otherwise the text remains pending.
     */
    @Operation(Kind.MUTATION)
    public void noteTyped(String text) {
        Objects.requireNonNull(text, "text");
        server.echo().recordLiteral(identity(), state.id(), text).confirm();
    }

    /**
     * Waits until this pane's text contains something, and says why the wait ended.
     *
     * <p><strong>Reach for this last.</strong> It reads the screen on a timer, which is a heuristic
     * about a program's output rather than a fact about it, and the cheaper waits are exact:
     *
     * <ol>
     *   <li>If you wrote the command, append {@code ; tmux wait-for -S name} to it and block on
     *       {@link Server#channel}. tmux blocks server-side and returns on the signal itself, so
     *       nothing is inferred from the screen and one tmux process covers the whole wait. That is
     *       the only deterministic wait here, and it is the right one whenever the command is yours.
     *   <li>If you did not write the command — a daemon printing that it is ready, a build somebody
     *       else started — this is the case polling is for.
     * </ol>
     *
     * <p>The timeout bounds the whole wait, reads included. Each read is given only what is left of
     * it, so a slow tmux cannot stretch a short wait out to the server's default deadline, and text
     * that first appears after the deadline is not reported. The first read alone is allowed at least
     * a quarter of a second, so a timeout shorter than one read can still answer
     * {@link TextOutcome#PRESENT_AT_ENTRY}.
     *
     * <p>Waiting longer is also less reliable, not more: tmux frees the oldest scrollback once
     * {@code history-limit} is reached, so a long wait on a productive pane can end up reading past
     * the lines it was watching for.
     *
     * @param text the text to wait for, matched anywhere in a captured line
     * @param timeout how long to keep looking
     * @return why the wait ended, which tells text that appeared from text that was already there
     * @throws LibTmuxException if a read fails for a reason of the caller's while the server is still
     *     answering and still lists this pane. A pane killed mid-wait is not one: that ends the wait
     *     as {@link TextOutcome#PANE_GONE}, and {@link #watchText} also returns what it had shown
     * @throws InterruptedException if the waiting thread is interrupted, which is a cancellation
     *     rather than a timeout and so is not reported as one
     */
    @Operation(Kind.WAIT)
    public TextOutcome awaitText(String text, Duration timeout) throws InterruptedException {
        return awaitText(text, timeout, PaneWait.POLL);
    }

    /**
     * As {@link #awaitText(String, Duration)}, looking every {@code every} rather than every 50 ms.
     *
     * <p>Each look is a tmux process, so the interval is a trade the caller can see: a wait for a
     * ten-minute build looking every 50 ms starts twelve thousand of them, and one looking every two
     * seconds starts three hundred and notices up to two seconds late.
     *
     * @param every how long to leave between looks, at least 10 ms
     * @throws IllegalArgumentException if {@code every} is shorter than 10 ms
     */
    @Operation(Kind.WAIT)
    public TextOutcome awaitText(String text, Duration timeout, Duration every) throws InterruptedException {
        return watchText(text, timeout, every).outcome();
    }

    /**
     * As {@link #awaitText(String, Duration)}, and also returns what the pane showed.
     *
     * <p>The output is the pane at the wait's last successful read, so a pane that was killed, or a
     * server that went away, mid-wait still leaves the caller what had been printed. Ending as
     * {@link TextOutcome#PANE_GONE} or {@link TextOutcome#SERVER_GONE} is an answer, not an
     * exception, and neither is decided by a timer: the server answers a probe now or it does not,
     * and lists the pane now or does not, with or without another client attached to it.
     *
     * @return the outcome and the output so far
     * @throws LibTmuxException if a read fails for a reason of the caller's while the server is still
     *     answering and still lists this pane
     * @throws InterruptedException if the waiting thread is interrupted
     */
    @Operation(Kind.WAIT)
    public TextWait watchText(String text, Duration timeout) throws InterruptedException {
        return watchText(text, timeout, PaneWait.POLL);
    }

    /**
     * As {@link #watchText(String, Duration)}, looking every {@code every} rather than every 50 ms.
     *
     * @param every how long to leave between looks, at least 10 ms
     * @throws IllegalArgumentException if {@code every} is shorter than 10 ms
     */
    @Operation(Kind.WAIT)
    public TextWait watchText(String text, Duration timeout, Duration every) throws InterruptedException {
        Objects.requireNonNull(text, "text");
        return PaneWait.awaitText(this, text, timeout, every);
    }

    /**
     * Runs a shell command in this pane to its end, and answers with its exit status and output.
     *
     * <p><strong>Reach for this first</strong> whenever the command is yours. Nothing is inferred from
     * the screen: the command runs in a subshell of the pane's own shell, whose trap reports {@code $?}
     * and signals a private {@code wait-for} channel, so the wait is tmux's and the status is the
     * shell's. The trap covers interrupt and terminate as well as exit, so a command someone stops at
     * the pane ends this call with the status it was stopped with rather than leaving it waiting. The output is what the command printed and nothing else — not the typed line,
     * not the prompt — cut out between two markers the plumbing prints around it.
     *
     * <pre>{@code
     * // Given: Pane pane
     * PaneRun built = pane.run("make test", Duration.ofMinutes(5));
     * if (!built.succeeded()) {
     *     System.err.println(String.join("\n", built.output()));
     * }
     * }</pre>
     *
     * <p>It runs in the shell a person set up — its directory, its environment, a virtualenv someone
     * activated — which is the reason to type it there rather than start a process of your own. The
     * pane has to be running a POSIX shell for the typed line to mean what it says. A pane created a
     * moment ago, whose shell has not started yet, is waited for briefly.
     *
     * <p>A command still running at the deadline keeps running; the answer carries what it had printed
     * by then, and {@link PaneRun#exact()} is false.
     *
     * @param command a line of shell, run as {@code eval} would run it
     * @param timeout how long to wait for it to end
     * @throws IllegalArgumentException if {@code timeout} is zero or negative
     * @throws IllegalStateException if the pane is not running a POSIX shell
     * @throws InterruptedException if the waiting thread is interrupted
     */
    @Operation(Kind.WAIT)
    public PaneRun run(String command, Duration timeout) throws InterruptedException {
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout is not positive: " + timeout);
        }
        try (PaneInput.Lease input = PaneInput.hold(this)) {
            Objects.requireNonNull(input, "input");
            // What the pane is running and where its server listens, read together: one command, and the
            // same moment, so the shell checked is the shell the line is typed into.
            List<String> read = List.of("pane_current_command", "socket_path");
            Map<String, String> here = variables(read);
            String running = here.getOrDefault("pane_current_command", "");
            if (PaneCommand.awaitShellStart(this, running)) {
                here = variables(read);
                running = here.getOrDefault("pane_current_command", "");
            }
            PaneCommand.requirePosixShell(running.isEmpty() ? state.currentCommand() : running);
            PaneCommand frame = PaneCommand.fresh();
            List<String> tmux = List.of(server.config().binaryPath(), "-S", here.getOrDefault("socket_path", ""));
            sendLine(frame.typed(tmux, command));

            WakeReason woke = server.channel(frame.channel()).await(timeout);
            if (woke == WakeReason.SERVER_GONE) {
                return new PaneRun(PaneRun.Outcome.SERVER_GONE, OptionalInt.empty(), List.of(), false);
            }
            // Rows rejoined, so a line the command printed wider than the pane comes back as it printed it,
            // and the typed line — which wraps — is one line that holds the markers without equalling one.
            PaneCommand.Framed framed =
                    frame.frame(capture(spec -> spec.fromStartOfHistory().joiningWrappedLines()));
            return woke == WakeReason.SIGNALLED
                    ? new PaneRun(PaneRun.Outcome.FINISHED, framed.status(), framed.lines(), framed.exact())
                    : new PaneRun(PaneRun.Outcome.TIMED_OUT, OptionalInt.empty(), framed.lines(), false);
        }
    }

    /**
     * Runs {@code command} in this pane's shell only while the pane remains at its captured window
     * link and {@code synchronize-panes} is off.
     *
     * <p>The literal command and {@code Enter} are dispatched together behind a server-side guard
     * checking daemon incarnation, session id, window index, window id, pane membership, and {@code
     * pane_synchronized}. Once dispatch begins, transport or readback failures are wrapped as
     * non-idempotent {@link DispatchException.Failed} with {@link DispatchOutcome#UNKNOWN}.
     *
     * @param command a line of shell, run as {@code eval} would run it
     * @param timeout how long to wait for it to end
     * @return the command's outcome, exit status, and captured output
     * @throws IllegalArgumentException if {@code timeout} is zero or negative
     * @throws IllegalStateException if the pane is not running an idle POSIX shell, {@code
     *     synchronize-panes} is enabled, or synchronization state is unavailable
     * @throws TargetGoneException if the pane moved, unlinked, or disappeared before dispatch
     * @throws DispatchException if dispatch or post-send readback fails
     * @throws InterruptedException if the waiting thread is interrupted
     */
    @Operation(Kind.WAIT)
    public PaneRun runHere(String command, Duration timeout) throws InterruptedException {
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout is not positive: " + timeout);
        }
        WindowContext expected = window().context();
        try (PaneInput.Lease input = PaneInput.hold(this)) {
            Objects.requireNonNull(input, "input");
            List<String> read = List.of("pane_current_command", "socket_path", "pane_synchronized");
            Map<String, String> here = variables(read);
            String running = here.getOrDefault("pane_current_command", "");
            if (PaneCommand.awaitShellStart(this, running)) {
                here = variables(read);
                running = here.getOrDefault("pane_current_command", "");
            }
            String sync = here.get("pane_synchronized");
            if ("1".equals(sync)) {
                throw new IllegalStateException(
                        "pane " + state.id() + " has synchronize-panes enabled; refusing to run command");
            }
            if (!"0".equals(sync)) {
                throw new IllegalStateException(
                        "pane " + state.id() + " did not report pane_synchronized; refusing to run command");
            }
            PaneCommand.requirePosixShell(running.isEmpty() ? state.currentCommand() : running);
            PaneCommand frame = PaneCommand.fresh();
            List<String> tmux = List.of(server.config().binaryPath(), "-S", here.getOrDefault("socket_path", ""));
            String typed = frame.typed(tmux, command);
            List<String> literalArgv = sendKeysArgv(List.of(typed), true);
            List<String> enterArgv = sendKeysArgv(List.of("Enter"), false);
            PaneEcho.Recorded recorded = server.echo().recordLiteral(identity(), state.id(), typed);
            try {
                server.runAtLinkUnsynchronized(snapshot, expected, state.id(), List.of(literalArgv, enterArgv));
            } catch (RuntimeException failure) {
                settleFailure(recorded, failure);
                throw failure;
            }
            recorded.confirm();

            WakeReason woke;
            try {
                woke = server.channel(frame.channel()).await(timeout);
            } catch (RuntimeException failure) {
                throw new DispatchException.Failed(
                        "command was sent, but waiting for completion failed",
                        DispatchOutcome.UNKNOWN,
                        Idempotence.NOT_IDEMPOTENT,
                        failure);
            }
            if (woke == WakeReason.SERVER_GONE) {
                return new PaneRun(PaneRun.Outcome.SERVER_GONE, OptionalInt.empty(), List.of(), false);
            }
            PaneCommand.Framed framed;
            try {
                framed = frame.frame(capture(spec -> spec.fromStartOfHistory().joiningWrappedLines()));
            } catch (RuntimeException failure) {
                throw new DispatchException.Failed(
                        "command was sent, but capturing output failed",
                        DispatchOutcome.UNKNOWN,
                        Idempotence.NOT_IDEMPOTENT,
                        failure);
            }
            return woke == WakeReason.SIGNALLED
                    ? new PaneRun(PaneRun.Outcome.FINISHED, framed.status(), framed.lines(), framed.exact())
                    : new PaneRun(PaneRun.Outcome.TIMED_OUT, OptionalInt.empty(), framed.lines(), false);
        }
    }

    /**
     * Waits until a condition holds for this pane as tmux reports it, and says why the wait ended.
     *
     * <p>The pane is captured again before each test, so the condition reads fresh state rather than
     * the capture this handle was built from. What the condition receives is an ordinary handle on
     * this pane's server and can be kept. The ordering {@link #awaitText} describes applies here too —
     * a signal on a {@link Server#channel} is exact, and this is for when nothing signals — and so do
     * its deadline rules.
     *
     * <pre>{@code
     * // Given: Pane pane
     * pane.await(fresh -> !fresh.currentCommand().equals("zsh"), Duration.ofSeconds(5));
     * }</pre>
     *
     * @param settled receives this pane as it is now
     * @param timeout how long to keep looking
     * @return why the wait ended
     * @throws TargetGoneException if this pane is killed while its server stays up, which is not a
     *     timeout
     * @throws InterruptedException if the waiting thread is interrupted
     */
    @Operation(Kind.WAIT)
    public WakeReason await(Predicate<Pane> settled, Duration timeout) throws InterruptedException {
        return await(settled, timeout, PaneWait.POLL);
    }

    /**
     * As {@link #await(Predicate, Duration)}, looking every {@code every} rather than every 50 ms.
     *
     * @param every how long to leave between looks, at least 10 ms
     * @throws IllegalArgumentException if {@code every} is shorter than 10 ms
     */
    @Operation(Kind.WAIT)
    public WakeReason await(Predicate<Pane> settled, Duration timeout, Duration every) throws InterruptedException {
        Objects.requireNonNull(settled, "settled");
        return PaneWait.await(this, settled, timeout, every);
    }

    /** This pane's captured state, addressed through another view of the same server. */
    Pane through(Server via) {
        return new Pane(via, snapshot, state);
    }

    /**
     * Reads part of this pane, described by a lambda.
     *
     * <pre>{@code
     * // Given: Pane pane
     * List<String> everything = pane.capture(c -> c.fromStartOfHistory());
     * List<String> lastTen = pane.capture(c -> c.from(-10));
     * }</pre>
     *
     * @param configure receives a builder that reads the visible area and nothing else
     * @throws UnsupportedFeatureException if the spec asks for something this server does not have
     */
    @ReadOnly
    @Operation(Kind.READ)
    public List<String> capture(Consumer<CaptureSpec.Builder> configure) {
        CaptureSpec.Builder builder = CaptureSpec.builder();
        configure.accept(builder);
        return capture(builder.build());
    }

    /**
     * Reads part of this pane according to a spec, which may be reused across panes.
     *
     * @throws UnsupportedFeatureException if the spec asks for something this server does not have
     */
    @ReadOnly
    @Operation(Kind.READ)
    public List<String> capture(CaptureSpec spec) {
        return server.run(snapshot, spec.argv(state.id().value(), server.version(snapshot)))
                .stdout();
    }

    /**
     * Sends keys to this pane without pressing Enter.
     *
     * <p>Separate from {@link #sendLine} rather than a boolean, so a call site says which it means.
     *
     * <p>Recorded as an echo before dispatch, through the same key model {@link #sendKeys} uses,
     * because tmux types anything here that is not one of its key names and a terminal echoes what
     * is typed.
     */
    @Operation(Kind.MUTATION)
    public void send(String keys) {
        sendKeys(List.of(keys));
    }

    /**
     * Sends an ordered group of key names to this pane, as tmux resolves them.
     *
     * <p>Each entry is resolved through tmux's key table; an unknown name is typed as text.
     * Recorded input includes effective synchronized recipients. Known dispatch failures undo the
     * record; uncertain delivery retains it. {@link #sendLiteral} types every entry literally.
     */
    @Operation(Kind.MUTATION)
    public void sendKeys(List<String> keys) {
        sendKeys(keys, () -> {});
    }

    /** Package-private guarded dispatch called by {@link PaneInput#sendKeys}. */
    void sendKeys(List<String> keys, Runnable beforeSend) {
        try (PaneInput.Lease input = PaneInput.hold(this)) {
            Objects.requireNonNull(input, "input");
            Objects.requireNonNull(beforeSend, "beforeSend");
            List<String> argv = sendKeysArgv(keys, false);
            List<PaneId> recipients = keyRecipients();
            beforeSend.run();
            List<PaneEcho.Recorded> recorded = recipients.stream()
                    .map(id -> server.echo().recordKeys(identity(), id, keys))
                    .toList();
            try {
                server.run(snapshot, argv);
            } catch (RuntimeException failure) {
                recorded.forEach(record -> settleFailure(record, failure));
                throw failure;
            }
            recorded.forEach(PaneEcho.Recorded::confirm);
        }
    }

    /**
     * Sends an ordered group of strings to this pane as the characters they spell.
     *
     * <p>Nothing is resolved as a key name, so {@code C-c} types those three characters. Recorded
     * before dispatch, with a line break in the joined text treated as tmux treats it: a submit the
     * instant it reaches the pane, whether or not the caller also presses Enter afterward.
     */
    @Operation(Kind.MUTATION)
    public void sendLiteral(List<String> keys) {
        sendLiteral(keys, () -> {});
    }

    /** Package-private guarded dispatch called by {@link PaneInput#sendLiteral}. */
    void sendLiteral(List<String> keys, Runnable beforeSend) {
        try (PaneInput.Lease input = PaneInput.hold(this)) {
            Objects.requireNonNull(input, "input");
            Objects.requireNonNull(beforeSend, "beforeSend");
            List<String> argv = sendKeysArgv(keys, true);
            String joined = String.join("", keys);
            List<PaneId> recipients = keyRecipients();
            beforeSend.run();
            List<PaneEcho.Recorded> recorded = recipients.stream()
                    .map(id -> server.echo().recordLiteral(identity(), id, joined))
                    .toList();
            try {
                server.run(snapshot, argv);
            } catch (RuntimeException failure) {
                recorded.forEach(record -> settleFailure(record, failure));
                throw failure;
            }
            recorded.forEach(PaneEcho.Recorded::confirm);
        }
    }

    private List<String> sendKeysArgv(List<String> keys, boolean literal) {
        Objects.requireNonNull(keys, "keys");
        if (keys.isEmpty()) {
            throw new IllegalArgumentException("keys are empty");
        }
        List<String> argv = new ArrayList<>(List.of("send-keys"));
        if (literal) {
            argv.add("-l");
        }
        argv.addAll(List.of("-t", state.id().value(), "--"));
        argv.addAll(keys);
        return argv;
    }

    /** Sends a line to this pane and presses Enter, which is how a command gets run. */
    @Operation(Kind.MUTATION)
    public void sendLine(String command) {
        Objects.requireNonNull(command, "command");
        sendLiteral(List.of(command + "\r"));
    }

    private List<PaneId> keyRecipients() {
        if (!"1".equals(expand("#{pane_synchronized}"))) {
            return List.of(state.id());
        }
        RowFormat format = RowFormat.of(
                "pane_id",
                "pane_synchronized",
                "pane_in_mode",
                "pane_dead",
                "pane_input_off",
                "window_zoomed_flag",
                "pane_active");
        List<String> rows = server.run(
                        snapshot, List.of("list-panes", "-t", state.id().value(), "-F", format.template()))
                .stdout();
        return format.rows(rows).stream()
                .filter(row -> row.text("pane_id").equals(state.id().value())
                        || (row.flag("pane_synchronized")
                                && !row.flag("pane_in_mode")
                                && !row.flag("pane_dead")
                                && !row.flag("pane_input_off")
                                && (!row.flag("window_zoomed_flag") || row.flag("pane_active"))))
                .map(row -> new PaneId(row.text("pane_id")))
                .sorted(java.util.Comparator.comparing(PaneId::value))
                .toList();
    }

    private static void settleFailure(PaneEcho.Recorded recorded, RuntimeException failure) {
        if (failure instanceof DispatchException transportFailure
                && transportFailure.outcome() != DispatchOutcome.NOT_DISPATCHED) {
            recorded.confirm();
        } else {
            recorded.rollback();
        }
    }

    /** Returns the captured server identity for this pane, including its process ID. */
    @Operation(Kind.CAPTURED)
    public ServerIdentity serverIdentity() {
        return server.identity(snapshot);
    }

    /** Which server incarnation this pane belongs to: its echo record and its input hold. */
    ServerIdentity identity() {
        return serverIdentity();
    }

    /**
     * Moves this pane into a window of its own, leaving tmux to name it.
     *
     * @throws UnsupportedFeatureException on exact tmux 3.7, whose unnamed break can end the server;
     *     use {@link #breakOut(String)} or tmux 3.7a or newer
     */
    @Operation(Kind.MUTATION)
    public Window breakOut() {
        return breakNamed(Optional.empty());
    }

    /**
     * Expands a tmux format in this pane's context, and answers with what it came to.
     *
     * <p>The way out of this library. Snapshots carry the fields worth carrying; a format reaches
     * everything else tmux knows, including fields added by a release this code has never heard of.
     *
     * <pre>{@code
     * // Given: Pane pane
     * String title = pane.expand("#{pane_title}");
     * String where = pane.expand("#{session_name}:#{window_index}.#{pane_index}");
     * }</pre>
     *
     * @param format a tmux format, usually of the shape {@code #{name}}
     * @return the expansion, whole when it spans lines and empty when the format expanded to
     *     nothing
     */
    @Operation(Kind.READ)
    public String expand(String format) {
        Objects.requireNonNull(format, "format");
        return PrintedText.printed(server.run(
                        snapshot,
                        List.of("display-message", "-p", "-t", state.id().value(), "--", PrintedText.expansion(format)))
                .stdout());
    }

    /** Reads validated tmux variables in this pane's format context. */
    @ReadOnly
    @Operation(Kind.READ)
    public Map<String, String> variables(List<String> names) {
        return server.variables(names, this::expand);
    }

    /**
     * Kills whatever runs here and starts the pane's default command again.
     *
     * <p>tmux refuses to respawn a pane that is still running something, on every supported release,
     * so what is asked for is always the killing form. Restarting a live process is the whole point
     * of the call.
     */
    @Operation(Kind.MUTATION)
    public void respawn() {
        server.run(snapshot, List.of("respawn-pane", "-k", "-t", state.id().value()));
    }

    /**
     * Restarts the configured pane process in a caller-supplied literal directory, resolved against
     * this process's working directory when relative.
     */
    @Operation(Kind.MUTATION)
    public void respawnIn(Path directory) {
        Objects.requireNonNull(directory, "directory");
        server.run(snapshot, respawnArgv(state.id(), directory));
    }

    static List<String> respawnArgv(PaneId pane, Path directory) {
        return List.of(
                "respawn-pane",
                "-k",
                "-c",
                TmuxFormats.literal(directory.toAbsolutePath().toString()),
                "-t",
                pane.value());
    }

    /**
     * Kills whatever runs here and starts the given command instead.
     *
     * @param command the command and its arguments
     */
    @Operation(Kind.MUTATION)
    public void respawn(String... command) {
        if (command.length == 0) {
            throw new IllegalArgumentException("command is empty");
        }
        List<String> argv =
                new ArrayList<>(List.of("respawn-pane", "-k", "-t", state.id().value(), "--"));
        argv.addAll(List.of(command));
        server.run(snapshot, argv);
    }

    /**
     * Sends everything this pane prints to a shell command, until {@link #stopPiping}.
     *
     * <p>A second call replaces the first: tmux keeps one pipe per pane, not a list.
     *
     * @param shellCommand run by the user's shell, so it may redirect and pipe
     *
     * <p>tmux expands {@code #(...)} in this command before a shell sees it, and shell quoting does
     * not prevent that. Pass any interpolated value through {@link TmuxFormats#literal} unless you
     * mean it to be expanded.
     */
    @Operation(Kind.MUTATION)
    public void pipeTo(String shellCommand) {
        Objects.requireNonNull(shellCommand, "shellCommand");
        server.run(snapshot, List.of("pipe-pane", "-O", "-t", state.id().value(), "--", shellCommand));
    }

    /** Stops sending this pane's output anywhere. Doing so twice is not an error. */
    @Operation(Kind.MUTATION)
    public void stopPiping() {
        server.run(snapshot, List.of("pipe-pane", "-t", state.id().value()));
    }

    /** Moves this pane into a window of its own with the given name. */
    @Operation(Kind.MUTATION)
    public Window breakOut(String windowName) {
        Objects.requireNonNull(windowName, "windowName");
        return breakNamed(Optional.of(windowName));
    }

    /**
     * Breaks the pane out. Exactly tmux 3.7 gets break-pane's naming wrong twice: it ends the whole
     * server when it has to choose the name itself, and it silently discards a name that is given. Both
     * are one inverted check in {@code cmd-break-pane.c}, fixed by {@code 84291b02}, which {@code git
     * tag --contains} places on 3.7a and nothing earlier. Not probeable: break-pane's args are unchanged
     * across the fix, so nothing in {@link Commands#list} distinguishes the two releases.
     */
    private Window breakNamed(Optional<String> wanted) {
        TmuxVersion running = server.version(snapshot);
        if (wanted.isEmpty() && Capabilities.BREAK_PANE_MISNAMES_WINDOWS.affects(running)) {
            throw new UnsupportedFeatureException(
                    "unnamed break-pane is unreliable on tmux 3.7; use breakOut(name) or tmux 3.7a+");
        }
        List<String> argv = new ArrayList<>(List.of("break-pane", "-d"));
        wanted.ifPresent(name -> argv.addAll(List.of("-n", name)));
        argv.addAll(List.of("-s", state.id().value()));
        List<List<String>> commands =
                List.of(argv, List.of("display-message", "-p", "-t", state.id().value(), BROKEN_OUT.template()));
        List<String> fields = BROKEN_OUT.split(server.runBreak(snapshot, commands, running, wanted.isPresent())
                .stdout()
                .getFirst());
        WindowContext created = new WindowContext(
                new SessionId(fields.get(0)),
                new WindowIndex(Integer.parseInt(fields.get(2))),
                new WindowId(fields.get(1)));
        if (Capabilities.BREAK_PANE_MISNAMES_WINDOWS.affects(running)) {
            // 3.7 took the name and ignored it, so the caller's choice is applied afterwards.
            wanted.ifPresent(name -> server.run(
                    snapshot, List.of("rename-window", "-t", fields.get(1), "--", TmuxFormats.literal(name))));
        }
        ServerSnapshot fresh = server.refresh(snapshot);
        return fresh.window(created)
                .map(window -> new Window(server, fresh, window))
                .orElseThrow(() -> new TargetGoneException("the window just broken out is already gone"));
    }

    /**
     * Splits this pane in half, putting the new one below it.
     *
     * @return the pane that appeared
     */
    @Operation(Kind.MUTATION)
    public Pane split() {
        return split(SplitSpec.builder().build());
    }

    /**
     * Splits this pane as described.
     *
     * <!-- snippet: compile-only: the harness binds no project directory -->
     * <pre>{@code
     * // Given: Pane pane, Path project
     * Pane side = pane.split(s -> s.toRight().percent(30));
     * Pane app = pane.split(s -> s.running("htop").in(project));
     * }</pre>
     *
     * @param configure receives a builder holding tmux's defaults
     * @return the pane that appeared
     * @throws UnsupportedFeatureException if the spec asks for something this server does not have
     * @throws TargetGoneException if a command with no {@link SplitSpec.Builder#keepOnExit}
     *     exits before the pane it ran in can be read back — see {@link SplitSpec.Builder#running}.
     *     tmux still made the pane and ran the command; only this confirming read lost the race.
     */
    @Operation(Kind.MUTATION)
    public Pane split(Consumer<SplitSpec.Builder> configure) {
        SplitSpec.Builder builder = SplitSpec.builder();
        configure.accept(builder);
        return split(builder.build());
    }

    /**
     * Splits this pane according to a spec, which may be reused across panes.
     *
     * @return the pane that appeared
     * @throws UnsupportedFeatureException if the spec asks for something this server does not have
     * @throws TargetGoneException if a command with no {@link SplitSpec.Builder#keepOnExit}
     *     exits before the pane it ran in can be read back — see {@link SplitSpec.Builder#running}.
     *     tmux still made the pane and ran the command; only this confirming read lost the race.
     */
    @Operation(Kind.MUTATION)
    public Pane split(SplitSpec spec) {
        return created(server, snapshot, spec.argv(state.id().value(), CREATED.template(), server.version(snapshot)));
    }

    /**
     * Splits this pane only while it remains at its captured window link on the same server
     * incarnation.
     *
     * <p>Checks daemon PID, start time, session id, window index, window id, and pane membership in
     * one server-side guard before running {@code split-window}, then confirms the returned pane
     * exists at the same {@link WindowContext}.
     *
     * <p>A {@link TargetGoneException} raised before {@code split-window} runs means no pane was
     * created, so retrying after re-reading state is safe. If confirmation throws {@link
     * TargetGoneException} after {@code split-window} returned a pane id, tmux already created that
     * pane and the exception message names its id; inspect the server before retrying.
     *
     * @param spec split configuration
     * @return the pane that appeared at the captured link
     * @throws UnsupportedFeatureException if the spec asks for something this server does not have
     * @throws TargetGoneException if the placement moved or disappeared before splitting, or the new
     *     pane disappeared before confirmation
     * @throws MalformedResponseException if tmux reported no or unreadable pane id
     * @throws DispatchException if confirmation fails after the split command was sent
     */
    @Operation(Kind.MUTATION)
    public Pane splitAtLink(SplitSpec spec) {
        Objects.requireNonNull(spec, "spec");
        WindowContext expected = window().context();
        List<String> argv = spec.argv(state.id().value(), CREATED.template(), server.version(snapshot));
        List<String> reported =
                server.runAtLink(snapshot, expected, state.id(), List.of(argv)).stdout();
        if (reported.isEmpty()) {
            throw new MalformedResponseException("tmux created a pane without reporting which");
        }
        String rawId = CREATED.split(reported.getFirst()).getFirst();
        if (rawId.isEmpty() || !rawId.startsWith("%")) {
            throw new MalformedResponseException("tmux reported an invalid pane id: " + rawId);
        }
        PaneId id = new PaneId(rawId);
        ServerSnapshot fresh;
        try {
            fresh = server.refresh(snapshot);
        } catch (TargetGoneException gone) {
            throw new TargetGoneException(
                    "the pane just created (" + id + ") could not be confirmed: " + gone.getMessage());
        } catch (RuntimeException failure) {
            throw new DispatchException.Failed(
                    "pane split was dispatched, but confirming the new pane failed",
                    DispatchOutcome.UNKNOWN,
                    Idempotence.NOT_IDEMPOTENT,
                    failure);
        }
        return fresh.panes().stream()
                .filter(pane -> pane.id().equals(id) && pane.context().equals(expected))
                .findFirst()
                .map(pane -> new Pane(server, fresh, pane))
                .orElseThrow(() -> new TargetGoneException("the pane just created (" + id + ") is no longer at "
                        + expected.session() + ":" + expected.index()));
    }

    /**
     * Runs a command that reports one new pane, and hands back a handle on it.
     *
     * <p>The creating command names the pane it made, so the result is exact rather than whichever
     * pane a fresh listing happens to put last — two splits racing would otherwise be
     * indistinguishable.
     */
    static Pane created(Server server, ServerSnapshot previous, List<String> argv) {
        List<String> reported = server.run(previous, argv).stdout();
        if (reported.isEmpty()) {
            throw new MalformedResponseException("tmux created a pane without reporting which");
        }
        PaneId id = new PaneId(CREATED.split(reported.getFirst()).getFirst());
        ServerSnapshot fresh = server.refresh(previous);
        return fresh.panes().stream()
                .filter(pane -> pane.id().equals(id))
                .findFirst()
                .map(pane -> new Pane(server, fresh, pane))
                .orElseThrow(() -> new TargetGoneException("the pane just created is already gone"));
    }

    /** The format a creating command reports its new pane through. */
    static String createdFormat() {
        return CREATED.template();
    }

    /** Pastes a named buffer into this pane, as though it had been typed. */
    @Operation(Kind.MUTATION)
    public void pasteBuffer(String name) {
        try (PaneInput.Lease input = PaneInput.hold(this)) {
            Objects.requireNonNull(input, "input");
            Objects.requireNonNull(name, "name");
            server.run(
                    snapshot,
                    List.of("paste-buffer", "-b", name, "-t", state.id().value()));
        }
    }

    /**
     * Pastes text into this pane as one block, leaving nothing behind on the server.
     *
     * <p>Nothing in the text is looked up as a key name, so a line containing {@code Enter} or a
     * bracket arrives as those characters. That is what an editor, a REPL, or anything reading a
     * here-document needs, and it is the difference from {@link #send}.
     *
     * <p>tmux needs a buffer to paste from, and this one travels in the same invocation as the paste
     * that consumes it. A caller that stops in between therefore cannot leave the text in the paste
     * history every session on the server can read.
     *
     * <p>The text goes to tmux on standard input rather than as an argument, so it is not bounded by
     * the size of a tmux command and never reaches tmux's parser.
     *
     * @throws IllegalArgumentException if the text contains NUL, which a terminal cannot receive and
     *     {@link #send} refuses too
     * @throws UnsupportedFeatureException before tmux 3.4, where deleting the buffer left by a failed
     *     paste can remove one this did not create
     */
    @Operation(Kind.MUTATION)
    public void paste(String text) {
        try (PaneInput.Lease input = PaneInput.hold(this)) {
            Objects.requireNonNull(input, "input");
            Objects.requireNonNull(text, "text");
            if (text.indexOf('\0') >= 0) {
                throw new IllegalArgumentException("pasted text cannot contain NUL");
            }
            String buffer = "libtmux-paste-" + UUID.randomUUID();
            // Recorded before dispatch: a wait already watching this pane must never see the pasted
            // content on screen before the record that discounts it exists. Rolled back below if the
            // paste never lands.
            PaneEcho.Recorded recorded = server.echo().recordLiteral(identity(), state.id(), text);
            try {
                server.runTogether(
                        snapshot,
                        text,
                        List.of(
                                List.of("load-buffer", "-b", buffer, "-"),
                                // -d removes the buffer as it pastes, so the success path leaves nothing
                                // even when this is the last thing the caller manages to run.
                                List.of(
                                        "paste-buffer",
                                        "-d",
                                        "-b",
                                        buffer,
                                        "-t",
                                        state.id().value())),
                        true);
            } catch (RuntimeException failure) {
                settleFailure(recorded, failure);
                try {
                    server.buffers().delete(buffer);
                } catch (RuntimeException _) {
                    // Already gone, or the server is; neither changes what the caller is told.
                }
                throw failure;
            }
            recorded.confirm();
        }
    }

    /** Package-private guarded dispatch called by {@link PaneInput#paste}. */
    void paste(String text, Runnable beforePaste) {
        try (PaneInput.Lease input = PaneInput.hold(this)) {
            Objects.requireNonNull(input, "input");
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(beforePaste, "beforePaste");
            if (text.indexOf('\0') >= 0) {
                throw new IllegalArgumentException("pasted text cannot contain NUL");
            }
            String buffer = "libtmux-paste-" + UUID.randomUUID();
            try {
                server.runTogether(snapshot, text, List.of(List.of("load-buffer", "-b", buffer, "-")), true);
                beforePaste.run();
                PaneEcho.Recorded recorded = server.echo().recordLiteral(identity(), state.id(), text);
                try {
                    server.runTogether(
                            snapshot,
                            "",
                            List.of(List.of(
                                    "paste-buffer",
                                    "-d",
                                    "-b",
                                    buffer,
                                    "-t",
                                    state.id().value())),
                            true);
                } catch (RuntimeException failure) {
                    settleFailure(recorded, failure);
                    throw failure;
                }
                recorded.confirm();
            } catch (RuntimeException failure) {
                try {
                    server.buffers().delete(buffer);
                } catch (RuntimeException _) {
                    // Already gone, or the server is; neither changes what the caller is told.
                }
                throw failure;
            }
        }
    }

    /** Discards this pane's scrollback. */
    @Operation(Kind.MUTATION)
    public void clearHistory() {
        server.run(snapshot, List.of("clear-history", "-t", state.id().value()));
    }

    /** Swaps this pane's position with another's. */
    @Operation(Kind.MUTATION)
    public void swapWith(Pane other) {
        Objects.requireNonNull(other, "other");
        server.requireSameIncarnation(snapshot, other.server(), other.snapshot());
        server.run(
                snapshot,
                List.of("swap-pane", "-s", state.id().value(), "-t", other.id().value()));
    }

    /** Moves this pane into another window, splitting it. */
    @Operation(Kind.MUTATION)
    public void joinTo(Window window) {
        Objects.requireNonNull(window, "window");
        server.requireSameIncarnation(snapshot, window.server(), window.snapshot());
        server.run(
                snapshot,
                List.of("join-pane", "-s", state.id().value(), "-t", window.id().value()));
    }

    /** Closes this pane. */
    @Operation(Kind.MUTATION)
    public void kill() {
        server.run(snapshot, List.of("kill-pane", "-t", state.id().value()));
        server.echo().forget(identity(), state.id());
    }

    /**
     * Takes a new capture and returns this pane as it is now.
     *
     * <p>This handle remains unchanged. Use the returned handle for subsequent state reads.
     *
     * @throws TargetGoneException if the pane is gone from a server that still answers
     * @throws ServerUnavailableException if no daemon is running
     */
    @CheckReturnValue
    @Operation(Kind.READ)
    public Pane refresh() {
        ServerSnapshot fresh = server.refresh(snapshot);
        return fresh.panes().stream()
                .filter(pane -> pane.id().equals(state.id()))
                .findFirst()
                .map(pane -> new Pane(server, fresh, pane))
                .orElseThrow(() -> new TargetGoneException("pane " + state.id() + " no longer exists"));
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Pane that
                && server.identity(snapshot).equals(that.server.identity(that.snapshot))
                && state.id().equals(that.state.id());
    }

    @Override
    public int hashCode() {
        return Objects.hash(server.identity(snapshot), state.id());
    }

    @Override
    public String toString() {
        return "Pane[" + state.id() + " " + state.currentCommand() + "]";
    }
}
