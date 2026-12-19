package io.github.libtmux;

import io.github.libtmux.batch.Batch;
import io.github.libtmux.batch.BatchResult;
import io.github.libtmux.catalog.Kind;
import io.github.libtmux.catalog.Operation;
import io.github.libtmux.exception.UnsupportedFeatureException;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * A sequence of tmux commands where each one acts on what the last one made.
 *
 * <p>tmux moves its own current target as a group runs: a {@code new-window} makes the new window
 * current, a following {@code split-window} splits that window, and a following {@code send-keys}
 * types into the pane that split produced. None of these steps names a target, and that is the
 * point — the alternative is a round trip per step to learn the id of the thing just created.
 *
 * <p>The whole chain is one tmux invocation, and every step is attributed individually, so a chain
 * that fails halfway says which step failed and which never ran.
 */
public final class CommandChain {

    private final Batch batch;
    private final Supplier<TmuxVersion> running;

    CommandChain(Batch batch, Supplier<TmuxVersion> running) {
        this.batch = batch;
        this.running = running;
    }

    /** Creates a window and makes it the one following steps act on. */
    @Operation(Kind.CAPTURED)
    public CommandChain newWindow(String name) {
        return then("new-window", "-n", TmuxFormats.literal(name));
    }

    /** Renames the current window. */
    @Operation(Kind.CAPTURED)
    public CommandChain renameWindow(String name) {
        return then("rename-window", "--", TmuxFormats.literal(name));
    }

    /**
     * Splits the current pane into a left and a right one.
     *
     * <p>Named for what it produces rather than for tmux's {@code -h}, which reads as though it
     * described the divider.
     */
    @Operation(Kind.CAPTURED)
    public CommandChain splitLeftRight() {
        return then("split-window", "-h");
    }

    /** Splits the current pane into a top and a bottom one. */
    @Operation(Kind.CAPTURED)
    public CommandChain splitTopBottom() {
        return then("split-window", "-v");
    }

    /** Types a line into the current pane and presses Enter, which is how a command gets run. */
    @Operation(Kind.CAPTURED)
    public CommandChain sendLine(String command) {
        return then("send-keys", "-l", "--", Objects.requireNonNull(command, "command") + "\r");
    }

    /**
     * Arranges the current window using a built-in layout.
     *
     * @throws UnsupportedFeatureException if the layout arrived after the running release
     */
    @Operation(Kind.READ)
    public CommandChain arrange(Layout layout) {
        Objects.requireNonNull(layout, "layout");
        layout.requireSupported(running.get());
        return then("select-layout", layout.tmuxName());
    }

    /**
     * Arranges the current window using a previously captured layout.
     *
     * @throws IllegalArgumentException if the layout string is malformed
     * @throws UnsupportedFeatureException if the layout format arrived after the running release
     */
    @Operation(Kind.READ)
    public CommandChain arrange(WindowLayout layout) {
        Objects.requireNonNull(layout, "layout");
        return then("select-layout", Layouts.requireSerialized(layout.value(), running.get()));
    }

    /**
     * Arranges the current window.
     *
     * @throws IllegalArgumentException if tmux would not recognise the layout, which on some
     *     versions ends the whole server rather than the command
     * @throws UnsupportedFeatureException if the layout name arrived after this release, which
     *     tmux cannot tell from any other name it does not know
     */
    @Operation(Kind.READ)
    public CommandChain arrange(String layout) {
        return then("select-layout", Layouts.require(layout, running.get()));
    }

    /** Adds any tmux command, for whatever this class does not name. */
    @Operation(Kind.CAPTURED)
    public CommandChain then(String... argv) {
        batch.add(argv);
        return this;
    }

    /** Adds any tmux command. */
    @Operation(Kind.CAPTURED)
    public CommandChain then(List<String> argv) {
        batch.add(argv);
        return this;
    }

    /** Runs the whole chain in one tmux invocation, attributing each step. */
    @Operation(Kind.MUTATION)
    public BatchResult run() {
        return batch.run();
    }
}
