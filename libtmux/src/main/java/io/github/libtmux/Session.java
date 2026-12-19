package io.github.libtmux;

import com.google.errorprone.annotations.CheckReturnValue;
import io.github.libtmux.catalog.Kind;
import io.github.libtmux.catalog.Operation;
import io.github.libtmux.exception.CommandRejectedException;
import io.github.libtmux.exception.LibTmuxException;
import io.github.libtmux.exception.MalformedResponseException;
import io.github.libtmux.exception.ServerUnavailableException;
import io.github.libtmux.exception.TargetGoneException;
import io.github.libtmux.format.RowFormat;
import io.github.libtmux.snapshot.ServerSnapshot;
import io.github.libtmux.snapshot.SessionState;
import io.github.libtmux.snapshot.WindowContext;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import kotlin.annotations.jvm.ReadOnly;

/**
 * One tmux session, as one capture saw it.
 *
 * <p>Identity is the server and the session id. A name is state: a user can rename a session at any
 * time, and a handle whose equality included the name would stop matching itself the moment they
 * did.
 *
 * <p>{@link #windows()} reads the capture this handle came from and issues no command. To see newer
 * state, take a new capture.
 *
 * <p>A method named for a captured field returns what {@link #info()} holds and does no I/O;
 * {@link #refresh()} reads again. Every other method asks tmux now.
 *
 * <h2>What is on here</h2>
 *
 * <p>The methods fall into a few groups:
 *
 * <p><strong>Reading the capture.</strong> Read what this capture stored about the session, and the
 * {@link Server} it lives on, with no call to tmux. The id is stable, the name is state a user may
 * change at any time, and a rename or an attach after the capture does not show in it.
 *
 * <p>{@link #info}, {@link #id}, {@link #name}, {@link #attached}, {@link #server()}
 *
 * <p><strong>Windows and panes.</strong> List the session's windows in tmux's order, or ask for the
 * window tmux had active and the active pane of that window, each as an {@link Optional}. These are
 * pure reads of the capture and issue no command. Make a window the active one, step to the next or
 * previous with wrap-around, or go back to the one that was active before, which throws when nothing
 * else has been active yet.
 *
 * <ul>
 *   <li>Read: {@link #windows}, {@link #activeWindow}, {@link #activePane}
 *   <li>Move: {@link #selectWindow}, {@link #nextWindow}, {@link #previousWindow},
 *       {@link #lastWindow}
 * </ul>
 *
 * <p><strong>Changing the session.</strong> Create a window by name, from a callback that fills in a
 * builder, or from a {@link WindowSpec} that can be reused across sessions, and get back the window
 * made, from a fresh capture; a spec that reuses an existing window gets the one with that name,
 * found by a lookup. Renaming returns a replacement capture, because this handle keeps its original
 * state; setting the history limit sets the scrollback retained by panes created in this session.
 * Detaching clients leaves the session running, and killing it takes every window with it.
 *
 * <p>{@link #newWindow}, {@link #rename}, {@link #setHistoryLimit}, {@link #detachClients},
 * {@link #kill}
 *
 * <p><strong>Options, environment, and hooks.</strong> These reach what is set on this session alone:
 * its own options, its own hooks, and its own environment, which a process started in it is given on
 * top of the server's. The {@link Server} holds the global ones, which a session inherits.
 *
 * <p>{@link #options}, {@link #environment}, {@link #hooks}
 *
 * <p><strong>Formats and refreshing.</strong> Expand a tmux format in this session's context, or take
 * a new capture to see the session as it is now. Refreshing leaves this handle unchanged and returns
 * the new one, and throws {@link TargetGoneException} if the session is gone from a server that still
 * answers.
 *
 * <p>{@link #expand}, {@link #refresh}
 */
public final class Session {

    private static final RowFormat CREATED = RowFormat.of("session_id", "window_id", "window_index");

    private final Server server;
    private final ServerSnapshot snapshot;
    private final SessionState state;

    Session(Server server, ServerSnapshot snapshot, SessionState state) {
        this.server = server;
        this.snapshot = snapshot;
        this.state = state;
    }

    /** The fields this capture stored. A later rename is not visible here. */
    @Operation(Kind.CAPTURED)
    public SessionState info() {
        return state;
    }

    /** The session's stable id. */
    @Operation(Kind.CAPTURED)
    public SessionId id() {
        return state.id();
    }

    /** The session name, which a user may change at any time. */
    @Operation(Kind.CAPTURED)
    public String name() {
        return state.name();
    }

    /** Whether a client was attached when this was captured. */
    @Operation(Kind.CAPTURED)
    public boolean attached() {
        return state.attached();
    }

    /** The server this session lives on. */
    @Operation(Kind.CAPTURED)
    public Server server() {
        return server;
    }

    ServerSnapshot snapshot() {
        return snapshot;
    }

    /** The window tmux had active in this session. A pure read of the capture. */
    @Operation(Kind.CAPTURED)
    public Optional<Window> activeWindow() {
        return windows().stream().filter(Window::active).findFirst();
    }

    /** The active pane of the active window. A pure read of the capture. */
    @Operation(Kind.CAPTURED)
    public Optional<Pane> activePane() {
        return activeWindow().flatMap(Window::activePane);
    }

    /** Makes a window of this session the active one. */
    @Operation(Kind.MUTATION)
    public void selectWindow(Window window) {
        Objects.requireNonNull(window, "window");
        server.requireSameIncarnation(snapshot, window.server(), window.snapshot());
        if (!state.id().equals(window.context().session())) {
            throw new IllegalArgumentException("window does not belong to session " + state.id());
        }
        server.run(
                snapshot,
                window.context(),
                List.of(
                        "select-window",
                        "-t",
                        state.id().value() + ":" + window.index().value()));
    }

    /** Moves to the next window in this session, wrapping at the end. */
    @Operation(Kind.MUTATION)
    public void nextWindow() {
        server.run(snapshot, List.of("next-window", "-t", state.id().value()));
    }

    /** Moves to the previous window in this session, wrapping at the start. */
    @Operation(Kind.MUTATION)
    public void previousWindow() {
        server.run(snapshot, List.of("previous-window", "-t", state.id().value()));
    }

    /**
     * Returns to the window that was active before this one.
     *
     * @throws LibTmuxException if nothing else has been active yet, which tmux reports rather than
     *     silently staying put
     */
    @Operation(Kind.MUTATION)
    public void lastWindow() {
        server.run(snapshot, List.of("last-window", "-t", state.id().value()));
    }

    /** Detaches every client attached to this session, leaving the session running. */
    @Operation(Kind.MUTATION)
    public void detachClients() {
        server.run(snapshot, List.of("detach-client", "-s", state.id().value()));
    }

    /** This session's own options. */
    @Operation(Kind.CAPTURED)
    public Options options() {
        return Options.session(server, snapshot, state.id());
    }

    /**
     * This session's own environment, which a process started in it is given on top of the
     * server's.
     */
    @Operation(Kind.CAPTURED)
    public Environment environment() {
        return Environment.session(server, snapshot, state.id());
    }

    /** This session's own hooks. */
    @Operation(Kind.CAPTURED)
    public Hooks hooks() {
        return Hooks.session(server, snapshot, state.id());
    }

    /** Sets the scrollback retained by panes created in this session. */
    @Operation(Kind.MUTATION)
    public void setHistoryLimit(int lines) {
        if (lines < 0) {
            throw new IllegalArgumentException("history limit is negative: " + lines);
        }
        options().set("history-limit", Integer.toString(lines));
    }

    /** This session's windows, in tmux's order. A pure read of the capture. */
    @ReadOnly
    @Operation(Kind.CAPTURED)
    public List<Window> windows() {
        return snapshot.windowsOf(state.id()).stream()
                .map(window -> new Window(server, snapshot, window))
                .toList();
    }

    /**
     * Creates a window in this session and returns that exact window.
     *
     * <p>The creating command reports which window it made, rather than the name being looked up
     * afterwards: two windows may share a name, and then a lookup cannot say which one is new.
     *
     * @param name the window name
     * @return a handle on the created window, from a fresh capture
     */
    @Operation(Kind.MUTATION)
    public Window newWindow(String name) {
        return newWindow(WindowSpec.builder().named(name).build());
    }

    /**
     * Creates a window in this session as described.
     *
     * <pre>{@code
     * // Given: Session session
     * Window logs = session.newWindow(w -> w.named("logs").running("journalctl", "-f"));
     * }</pre>
     *
     * @param configure receives a builder holding tmux's defaults
     * @return a handle on the created window, from a fresh capture
     */
    @Operation(Kind.MUTATION)
    public Window newWindow(Consumer<WindowSpec.Builder> configure) {
        WindowSpec.Builder builder = WindowSpec.builder();
        configure.accept(builder);
        return newWindow(builder.build());
    }

    /**
     * Creates a window in this session according to a spec, which may be reused across sessions.
     *
     * @return a handle on the created window, from a fresh capture
     */
    @Operation(Kind.MUTATION)
    public Window newWindow(WindowSpec spec) {
        Optional<WindowContext> reported = createWindow(spec);
        ServerSnapshot fresh = server.refresh(snapshot);
        if (reported.isEmpty()) {
            // Only reuseExisting gets here: tmux selects the window it already had and reports
            // nothing, so the answer has to come from a lookup. See docs/internals/tmux-behaviour.md.
            return spec.name()
                    .flatMap(wanted -> new Session(server, fresh, state)
                            .windows().stream()
                                    .filter(window -> wanted.equals(window.name()))
                                    .findFirst())
                    .orElseThrow(() -> new TargetGoneException("tmux reported no window and none carries that name"));
        }
        WindowContext created = reported.orElseThrow();
        return fresh.window(created)
                .map(window -> new Window(server, fresh, window))
                .orElseThrow(() -> new TargetGoneException("the window just created is already gone"));
    }

    /**
     * Creates a window and returns the ID reported by tmux, without a follow-up lookup.
     *
     * <p>The window's program may already have exited when this call returns. When
     * {@link WindowSpec.Builder#reuseExisting()} selects an existing window, tmux prints no ID.
     *
     * @param spec the window to create or reuse
     * @return the reported window ID, or empty when tmux reuses a window without naming it
     * @throws CommandRejectedException if tmux refuses the creation
     * @throws TargetGoneException if the server captured by this handle was replaced
     * @throws MalformedResponseException if tmux creates a new window without reporting its ID
     * @since 0.1.3
     */
    @Operation(Kind.MUTATION)
    public Optional<WindowId> newWindowId(WindowSpec spec) {
        Optional<WindowContext> created = createWindow(spec);
        if (created.isEmpty() && !spec.reuseExisting()) {
            throw new MalformedResponseException("tmux created a window without reporting which");
        }
        return created.map(WindowContext::window);
    }

    private Optional<WindowContext> createWindow(WindowSpec spec) {
        List<String> reported = server.run(snapshot, spec.argv(state.id().value(), CREATED.template()))
                .stdout();
        if (reported.isEmpty()) {
            return Optional.empty();
        }
        List<String> fields = CREATED.split(reported.get(0));
        return Optional.of(new WindowContext(
                new SessionId(fields.get(0)),
                new WindowIndex(Integer.parseInt(fields.get(2))),
                new WindowId(fields.get(1))));
    }

    /**
     * Expands a tmux format in this session's context, and answers with what it came to.
     *
     * <p>The same escape hatch {@link Pane#expand} gives, resolved against this session.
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

    /**
     * Renames this session and returns its replacement capture.
     *
     * <p>Retain the result to read the changed name. This handle keeps its original captured state.
     */
    @CheckReturnValue
    @Operation(Kind.MUTATION)
    public Session rename(String name) {
        server.run(snapshot, List.of("rename-session", "-t", state.id().value(), "--", TmuxFormats.literal(name)));
        return refresh();
    }

    /** Ends this session. Every window in it goes with it. */
    @Operation(Kind.MUTATION)
    public void kill() {
        server.run(snapshot, List.of("kill-session", "-t", state.id().value()));
    }

    /**
     * Takes a new capture and returns this session as it is now.
     *
     * <p>This handle remains unchanged. Use the returned handle for subsequent state reads.
     *
     * @throws TargetGoneException if the session is gone from a server that still answers
     * @throws ServerUnavailableException if no daemon is running
     */
    @CheckReturnValue
    @Operation(Kind.READ)
    public Session refresh() {
        ServerSnapshot fresh = server.refresh(snapshot);
        return fresh.session(state.id())
                .map(session -> new Session(server, fresh, session))
                .orElseThrow(() -> new TargetGoneException("session " + state.id() + " no longer exists"));
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Session that
                && server.identity(snapshot).equals(that.server.identity(that.snapshot))
                && state.id().equals(that.state.id());
    }

    @Override
    public int hashCode() {
        return Objects.hash(server.identity(snapshot), state.id());
    }

    @Override
    public String toString() {
        return "Session[" + state.id() + " " + state.name() + "]";
    }
}
