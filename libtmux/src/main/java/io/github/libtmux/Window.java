package io.github.libtmux;

import com.google.errorprone.annotations.CheckReturnValue;
import io.github.libtmux.catalog.Kind;
import io.github.libtmux.catalog.Operation;
import io.github.libtmux.exception.CommandRejectedException;
import io.github.libtmux.exception.LibTmuxException;
import io.github.libtmux.exception.MalformedResponseException;
import io.github.libtmux.exception.ServerUnavailableException;
import io.github.libtmux.exception.TargetGoneException;
import io.github.libtmux.exception.UnsupportedFeatureException;
import io.github.libtmux.snapshot.ServerSnapshot;
import io.github.libtmux.snapshot.WindowContext;
import io.github.libtmux.snapshot.WindowState;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import kotlin.annotations.jvm.ReadOnly;

/**
 * One tmux window at one of its positions, as one capture saw it.
 *
 * <p>Identity is the winlink: the server, the session, the index and the window. A window linked
 * into two sessions is one window and two handles, because tmux orders and addresses those
 * positions separately. {@link #id()} stays available for asking whether two links are the same
 * underlying window.
 *
 * <p>A method named for a captured field returns what {@link #info()} holds and does no I/O;
 * {@link #refresh()} reads again. Every other method asks tmux now.
 *
 * <h2>What is on here</h2>
 *
 * <p>The methods fall into a few groups:
 *
 * <p><strong>Reading the capture.</strong> Read what this capture stored about the window, and the
 * {@link Server} and {@link Session} it sits in, with no call to tmux. The id names the underlying
 * window and the index names this link, so a window linked into two sessions has one id and two
 * handles. A rename or a resize after the capture does not show in it.
 *
 * <p>{@link #info}, {@link #id}, {@link #index}, {@link #context}, {@link #name}, {@link #active},
 * {@link #linked}, {@link #size}, {@link #layout}, {@link #server()}, {@link #session()}
 *
 * <p><strong>Panes.</strong> List this link's panes in tmux's order, or ask for the one tmux had
 * active, as an {@link Optional}; both are pure reads of the capture and issue no command. Splitting
 * divides the active pane in half, from a callback that fills in a builder or from a
 * {@link SplitSpec} that can be reused across windows, and returns the pane that appeared. It throws
 * {@link io.github.libtmux.exception.UnsupportedFeatureException} when the spec asks for something
 * this server does not have.
 *
 * <ul>
 *   <li>Read: {@link #panes}, {@link #activePane}
 *   <li>Split: {@link #split}
 * </ul>
 *
 * <p><strong>Layout and size.</strong> Rearrange the panes into one of tmux's built-in layouts, step
 * to the next or previous one, or rotate them. Read the arrangement with {@link #layout()} and hand it
 * back to {@link #applyLayout}, which checks the string before tmux sees it and throws
 * {@link IllegalArgumentException} for one tmux did not write. Resizing takes terminal cells.
 * Synchronizing panes copies input typed into one pane into every pane of the window until it is
 * stopped.
 *
 * <ul>
 *   <li>Arrange: {@link #selectLayout}, {@link #nextLayout}, {@link #previousLayout},
 *       {@link #applyLayout}, {@link #rotate}
 *   <li>Size: {@link #resizeTo}
 *   <li>Input: {@link #synchronizePanes}, {@link #stopSynchronizingPanes}
 * </ul>
 *
 * <p><strong>Moving and linking.</strong> Make the window the active one in its session, link it
 * into another session so one window sits in both, move it to another session or to an exact index
 * there, or remove one link. {@link #unlink} throws {@link LibTmuxException} when this is the
 * window's only link, which tmux refuses to remove.
 *
 * <p>{@link #select}, {@link #linkTo}, {@link #unlink}, {@link #moveTo}
 *
 * <p><strong>Changing the window.</strong> Rename it, which returns a replacement capture because
 * this handle keeps its original state; kill what is running in it and start it again; show a popup
 * over it, which needs an attached client; or close it.
 *
 * <p>{@link #rename}, {@link #respawn}, {@link #displayPopup}, {@link #kill}
 *
 * <p><strong>Options and hooks.</strong> These reach what is set on this window alone, and every link
 * to the window shares them.
 *
 * <p>{@link #options}, {@link #hooks}
 *
 * <p><strong>Formats and refreshing.</strong> Expand a tmux format in this window's context, or take
 * a new capture to see the window as it is now. Refreshing leaves this handle unchanged and returns
 * the new one, and throws {@link TargetGoneException} if the window is no longer linked here, from a
 * server that still answers.
 *
 * <p>{@link #expand}, {@link #refresh}
 */
public final class Window {

    private final Server server;
    private final ServerSnapshot snapshot;
    private final WindowState state;

    Window(Server server, ServerSnapshot snapshot, WindowState state) {
        this.server = server;
        this.snapshot = snapshot;
        this.state = state;
    }

    /** The fields this capture stored. A later rename is not visible here. */
    @Operation(Kind.CAPTURED)
    public WindowState info() {
        return state;
    }

    /** The underlying window, shared by every link to it. */
    @Operation(Kind.CAPTURED)
    public WindowId id() {
        return state.context().window();
    }

    /** Where this link sits in its session. */
    @Operation(Kind.CAPTURED)
    public WindowIndex index() {
        return state.context().index();
    }

    /** The winlink this handle addresses. */
    @Operation(Kind.CAPTURED)
    public WindowContext context() {
        return state.context();
    }

    /** The window name. */
    @Operation(Kind.CAPTURED)
    public String name() {
        return state.name();
    }

    /** Whether this was its session's active window when captured. */
    @Operation(Kind.CAPTURED)
    public boolean active() {
        return state.active();
    }

    /** Whether the underlying window is linked into more than one session. */
    @Operation(Kind.CAPTURED)
    public boolean linked() {
        return state.linked();
    }

    /** How large the window was when captured, in terminal cells. */
    @Operation(Kind.CAPTURED)
    public Dimensions size() {
        return state.size();
    }

    /**
     * tmux's own layout for this window, in whichever form this server writes it.
     *
     * <p>Classic before tmux 3.8 and JSON from it, and the type says which. Hand it back with {@link
     * #applyLayout(WindowLayout)}.
     */
    @Operation(Kind.CAPTURED)
    public WindowLayout layout() {
        return WindowLayout.of(state.layout());
    }

    /**
     * The pane tmux had active here. A pure read of the capture.
     *
     * <p>Empty only when the capture holds no pane marked active for this window, which a complete
     * capture of a live window does not.
     */
    @Operation(Kind.CAPTURED)
    public Optional<Pane> activePane() {
        return panes().stream().filter(Pane::active).findFirst();
    }

    /** Makes this the active window of its session. */
    @Operation(Kind.MUTATION)
    public void select() {
        server.run(snapshot, state.context(), List.of("select-window", "-t", linkTarget()));
    }

    /** The server this window lives on. */
    @Operation(Kind.CAPTURED)
    public Server server() {
        return server;
    }

    ServerSnapshot snapshot() {
        return snapshot;
    }

    /** The session this link belongs to. A pure read of the capture. */
    @Operation(Kind.CAPTURED)
    public Session session() {
        return snapshot.session(state.context().session())
                .map(session -> new Session(server, snapshot, session))
                .orElseThrow(
                        () -> new MalformedResponseException("the capture holds a window whose session it never saw"));
    }

    /** This window's own hooks, which every link to it shares. */
    @Operation(Kind.CAPTURED)
    public Hooks hooks() {
        return Hooks.window(server, snapshot, id());
    }

    /** This window's own options, which every link to it shares. */
    @Operation(Kind.CAPTURED)
    public Options options() {
        return Options.window(server, snapshot, id());
    }

    /** This link's panes, in tmux's order. A pure read of the capture. */
    @ReadOnly
    @Operation(Kind.CAPTURED)
    public List<Pane> panes() {
        return snapshot.panesOf(state.context()).stream()
                .map(pane -> new Pane(server, snapshot, pane))
                .toList();
    }

    /**
     * Splits this window's active pane in half, putting the new one below it.
     *
     * @return the pane that appeared
     */
    @Operation(Kind.MUTATION)
    public Pane split() {
        return split(SplitSpec.builder().build());
    }

    /**
     * Splits this window's active pane as described.
     *
     * @param configure receives a builder holding tmux's defaults
     * @return the pane that appeared
     * @throws UnsupportedFeatureException if the spec asks for something this server does not have
     */
    @Operation(Kind.MUTATION)
    public Pane split(Consumer<SplitSpec.Builder> configure) {
        SplitSpec.Builder builder = SplitSpec.builder();
        configure.accept(builder);
        return split(builder.build());
    }

    /**
     * Splits this window's active pane according to a spec, which may be reused across windows.
     *
     * @return the pane that appeared
     * @throws UnsupportedFeatureException if the spec asks for something this server does not have
     */
    @Operation(Kind.MUTATION)
    public Pane split(SplitSpec spec) {
        return Pane.created(server, snapshot, splitId(spec));
    }

    /**
     * Splits this window's active pane and returns the ID from the creating command.
     *
     * @param spec the pane to create
     * @return the reported pane ID, even if its program has already exited
     * @throws CommandRejectedException if tmux refuses the creation
     * @throws TargetGoneException if the server captured by this handle was replaced
     * @throws MalformedResponseException if tmux creates a pane without reporting its ID
     * @throws UnsupportedFeatureException if the spec needs a newer tmux
     * @since 0.1.3
     */
    @Operation(Kind.MUTATION)
    public PaneId splitId(SplitSpec spec) {
        return Pane.splitId(server, snapshot, target(), spec);
    }

    /**
     * Expands a tmux format in this window's context, and answers with what it came to.
     *
     * <p>The same escape hatch {@link Pane#expand} gives, resolved against this window.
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
                        state.context(),
                        List.of("display-message", "-p", "-t", linkTarget(), "--", PrintedText.expansion(format)))
                .stdout());
    }

    /**
     * Renames this window and returns its replacement capture.
     *
     * <p>Retain the result to read the changed name. This handle keeps its original captured state.
     *
     * <p>A {@code :} or {@code .} is kept as written on every supported release but 3.7, which
     * refuses the name. A kept delimiter cannot then address the window, since a target splits on
     * both. Unlike a session name, a window name is never rewritten.
     */
    @CheckReturnValue
    @Operation(Kind.MUTATION)
    public Window rename(String name) {
        server.run(snapshot, List.of("rename-window", "-t", target(), "--", TmuxFormats.literal(name)));
        return refresh();
    }

    /** Links this window into another session, so one window sits in both. */
    @Operation(Kind.MUTATION)
    public void linkTo(Session session) {
        Objects.requireNonNull(session, "session");
        server.requireSameIncarnation(snapshot, session.server(), session.snapshot());
        server.run(
                snapshot,
                List.of("link-window", "-s", target(), "-t", session.id().value()));
    }

    /**
     * Removes this link, leaving the window wherever else it is linked.
     *
     * @throws LibTmuxException if this is the window's only link, which tmux refuses to remove
     */
    @Operation(Kind.MUTATION)
    public void unlink() {
        server.run(snapshot, state.context(), List.of("unlink-window", "-t", linkTarget()));
    }

    /** Moves this window into another session. */
    @Operation(Kind.MUTATION)
    public void moveTo(Session session) {
        Objects.requireNonNull(session, "session");
        server.requireSameIncarnation(snapshot, session.server(), session.snapshot());
        server.run(
                snapshot,
                state.context(),
                List.of("move-window", "-s", linkTarget(), "-t", session.id().value()));
    }

    /** Moves this window to an exact index in another session. */
    @Operation(Kind.MUTATION)
    public void moveTo(Session session, int index) {
        if (index < 0) {
            throw new IllegalArgumentException("window index is negative: " + index);
        }
        Objects.requireNonNull(session, "session");
        server.requireSameIncarnation(snapshot, session.server(), session.snapshot());
        server.run(
                snapshot,
                state.context(),
                List.of("move-window", "-s", linkTarget(), "-t", session.id().value() + ":" + index));
    }

    /** Resizes this window in terminal cells. */
    @Operation(Kind.MUTATION)
    public void resizeTo(Dimensions size) {
        Objects.requireNonNull(size, "size");
        server.run(
                snapshot,
                List.of(
                        "resize-window",
                        "-t",
                        target(),
                        "-x",
                        Integer.toString(size.width()),
                        "-y",
                        Integer.toString(size.height())));
    }

    /**
     * Copies input to one pane into every pane in this window, until {@link #stopSynchronizingPanes}.
     *
     * <p>A verb pair rather than a boolean parameter, so a call site says which it means — as
     * {@link Pane#pipeTo} and {@link Pane#stopPiping} already do for the other state a window
     * carries.
     */
    @Operation(Kind.MUTATION)
    public void synchronizePanes() {
        options().set("synchronize-panes", "on");
    }

    /** Stops copying input between this window's panes. */
    @Operation(Kind.MUTATION)
    public void stopSynchronizingPanes() {
        options().set("synchronize-panes", "off");
    }

    /** Rotates the panes within this window. */
    @Operation(Kind.MUTATION)
    public void rotate() {
        server.run(snapshot, List.of("rotate-window", "-t", target()));
    }

    /**
     * Rearranges this window's panes into one of tmux's built-in layouts.
     *
     * @throws UnsupportedFeatureException if the layout arrived after the release this server runs
     */
    @Operation(Kind.MUTATION)
    public void selectLayout(Layout layout) {
        Objects.requireNonNull(layout, "layout");
        layout.requireSupported(server.version(snapshot));
        server.run(snapshot, List.of("select-layout", "-t", target(), layout.tmuxName()));
    }

    /** Moves to the next built-in layout, as tmux's own binding does. */
    @Operation(Kind.MUTATION)
    public void nextLayout() {
        server.run(snapshot, List.of("next-layout", "-t", target()));
    }

    /** Moves to the previous built-in layout, as tmux's own binding does. */
    @Operation(Kind.MUTATION)
    public void previousLayout() {
        server.run(snapshot, List.of("previous-layout", "-t", target()));
    }

    /**
     * Restores an exact arrangement previously read from {@link #layout()}.
     *
     * <p>The string is checked here rather than by tmux, because tmux 3.3a does not survive being
     * handed one it cannot parse: it ends the server and every session on the socket. Every other
     * supported release answers {@code invalid layout}. The classic form carries tmux's own
     * checksum, so a wrong one is detectable without asking; since 3.8 tmux may instead hand back
     * JSON, which carries no checksum, so that shape is only trusted from a server new enough to
     * have written it.
     *
     * <p>"Exact" holds in full only for a JSON layout, since that is the one form carrying each
     * pane's id. A classic string — every release before 3.8, or an older reader against a newer
     * server — restores the geometry but names no pane, so which process lands in which cell can
     * differ from where it started; whether it does depends on whether the pane list still happens
     * to match the order the layout was saved in. Confirmed by hand on 3.7c.
     *
     * @throws IllegalArgumentException if the string is not a layout tmux wrote
     * @throws UnsupportedFeatureException if it is JSON-shaped but this server predates JSON
     *     layouts
     */
    @Operation(Kind.MUTATION)
    public void applyLayout(WindowLayout layout) {
        Objects.requireNonNull(layout, "layout");
        applyLayout(layout.value());
    }

    /**
     * As {@link #applyLayout(WindowLayout)}, for a layout held as text — one saved to a file, say.
     *
     * @throws IllegalArgumentException if the string is not a layout tmux wrote
     * @throws UnsupportedFeatureException if it is JSON-shaped but this server predates JSON
     *     layouts
     */
    @Operation(Kind.MUTATION)
    public void applyLayout(String layout) {
        Objects.requireNonNull(layout, "layout");
        server.run(
                snapshot,
                List.of("select-layout", "-t", target(), Layouts.requireSerialized(layout, server.version(snapshot))));
    }

    /** Kills what is running in this window and starts it again. */
    @Operation(Kind.MUTATION)
    public void respawn() {
        server.run(snapshot, List.of("respawn-window", "-k", "-t", target()));
    }

    /**
     * Shows a popup over this window, running a command in it.
     *
     * <p>tmux draws a popup for a client, so this needs one attached; on a detached session tmux
     * reports that it has no current client.
     *
     * <p>tmux expands {@code #(...)} in this command before a shell sees it, and shell quoting does
     * not prevent that. Pass any interpolated value through {@link TmuxFormats#literal} unless you
     * mean it to be expanded.
     */
    @Operation(Kind.MUTATION)
    public void displayPopup(String shellCommand) {
        server.run(snapshot, List.of("display-popup", "-E", "-t", target(), "--", shellCommand));
    }

    /** Closes this window. */
    @Operation(Kind.MUTATION)
    public void kill() {
        server.run(snapshot, List.of("kill-window", "-t", target()));
    }

    /**
     * Takes a new capture and returns this winlink as it is now.
     *
     * @throws TargetGoneException if this window is no longer linked here, from a server
     *     that still answers
     * @throws ServerUnavailableException if no daemon is running
     */
    @CheckReturnValue
    @Operation(Kind.READ)
    public Window refresh() {
        ServerSnapshot fresh = server.refresh(snapshot);
        return fresh.window(state.context())
                .map(window -> new Window(server, fresh, window))
                .orElseThrow(() -> new TargetGoneException("window " + id() + " no longer exists here"));
    }

    /** Addresses the underlying window, which every link to it shares. */
    private String target() {
        return state.context().window().value();
    }

    /** Addresses this exact link, even when its underlying window appears twice in one session. */
    private String linkTarget() {
        return state.context().session().value() + ":" + state.context().index().value();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Window that
                && server.identity(snapshot).equals(that.server.identity(that.snapshot))
                && state.context().equals(that.state.context());
    }

    @Override
    public int hashCode() {
        return Objects.hash(server.identity(snapshot), state.context());
    }

    @Override
    public String toString() {
        return "Window[" + state.context().session() + ":" + state.context().index() + " " + state.name() + "]";
    }
}
