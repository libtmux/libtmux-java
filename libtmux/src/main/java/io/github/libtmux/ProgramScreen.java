package io.github.libtmux;

import java.nio.charset.StandardCharsets;
import java.util.List;
import kotlin.annotations.jvm.ReadOnly;

/**
 * What a {@link Program} had drawn, bounded by its {@link ProgramSpec}.
 *
 * <p>These are terminal rows, not a byte stream: standard output and standard error share them, a
 * line longer than the terminal is wide is several rows, and a program that redraws leaves only what
 * it drew last. Captures omit tmux's {@code -e} flag, so SGR colours and text attributes are
 * dropped; OSC and DCS sequences are consumed by the terminal and do not appear in the rows; a bare
 * CR moves the cursor back to column 0 and overwrites earlier characters. Wide CJK characters,
 * combining marks and supplementary-plane code points are preserved as UTF-8. An invalid UTF-8 byte
 * written to the terminal is dropped by tmux on 3.3a through 3.5a and replaced with {@code U+FFFD}
 * from 3.6 onward; any raw malformed byte that still appears on tmux stdout is escaped as
 * {@code \xNN} by the transport. Whole rows are kept when applying byte bounds, so a multi-byte
 * scalar is never split.
 *
 * <p>The end of a program's output can be missing when the program exits right after writing it,
 * on every supported tmux. tmux closes the terminal when it learns of the exit, and can learn of it
 * before it has read everything the program wrote. The exit status and the signal are exact all the
 * same. A program whose last lines matter writes them to a file, or stays until they have been
 * read.
 *
 * @param rows the rows from oldest to newest, scrollback first, trailing blank rows dropped
 * @param truncated whether rows from before the end can be missing. True when some were left out to
 *     stay within {@link ProgramSpec#screenRows()} or {@link ProgramSpec#screenBytes()}, when tmux has
 *     discarded some at its {@code history-limit}, when the history has been cleared, and while the
 *     program is on the alternate screen, which hides the rows of the normal one. tmux also cuts rows
 *     below the cursor when a pane becomes lower, and does not say so. So this is true as well, with
 *     rows missing or not, once a client has attached to the program's session or
 *     {@code resize-window} has sized its window, and while the pane has another height than at the
 *     start, is in another window, or shares its window with another session. A height that changed in
 *     another way and changed back goes unnoticed (such as a closed split, a {@code swap-pane} with a
 *     shorter pane and back, {@code resize-pane -T}, or a client of another session that had the
 *     window for a while), as does {@code send-keys -R} with {@code scroll-on-clear} off
 * @since 0.1.6
 */
public record ProgramScreen(@ReadOnly List<String> rows, boolean truncated) {

    public ProgramScreen {
        rows = List.copyOf(rows);
    }

    /**
     * The newest rows of a capture that fit both bounds, whole rows only.
     *
     * @param bytes the most UTF-8 bytes to keep, counting one for each row's line break; a newest
     *     row longer than this leaves no rows
     */
    static ProgramScreen bounded(List<String> captured, int rows, int bytes) {
        int from = captured.size();
        long kept = 0;
        while (from > 0 && captured.size() - from < rows) {
            long next = kept + captured.get(from - 1).getBytes(StandardCharsets.UTF_8).length + 1;
            if (next > bytes) {
                break;
            }
            kept = next;
            from--;
        }
        return new ProgramScreen(captured.subList(from, captured.size()), from > 0);
    }
}
