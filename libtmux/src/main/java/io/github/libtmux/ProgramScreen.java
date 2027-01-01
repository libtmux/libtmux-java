package io.github.libtmux;

import io.github.libtmux.exception.MalformedResponseException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import kotlin.annotations.jvm.ReadOnly;

/**
 * What a {@link Program} had drawn, bounded by its {@link ProgramSpec}.
 *
 * <p>These are terminal rows, not a byte stream: standard output and standard error share them, a
 * line longer than the terminal is wide is several rows, and a program that redraws leaves only what
 * it drew last.
 *
 * <p>The end of a program's output can be missing when the program exits right after writing it,
 * on every supported tmux. tmux closes the terminal when it learns of the exit, and can learn of it
 * before it has read everything the program wrote. The exit status and the signal are exact all the
 * same. A program whose last lines matter writes them to a file, or stays until they have been
 * read.
 *
 * @param rows the rows from oldest to newest, scrollback first, trailing blank rows dropped
 * @param truncated whether older rows are missing: left out to stay within
 *     {@link ProgramSpec#screenRows()} or {@link ProgramSpec#screenBytes()}, or discarded by tmux at
 *     its {@code history-limit}. Always true while the program is on the alternate screen, which hides
 *     the rows that were on the normal one. Before 3.8 tmux does not say whether it discarded any, so there this
 *     is also true while the history is within a tenth of that limit. A server whose limit is 0 keeps
 *     no history to judge by, and this is always true
 * @since 0.1.6
 */
public record ProgramScreen(@ReadOnly List<String> rows, boolean truncated) {

    public ProgramScreen {
        rows = List.copyOf(rows);
    }

    /**
     * Whether tmux discarded rows at its history limit, or can have.
     *
     * <p>A history that reaches its limit loses its oldest tenth, at least one row, before the next
     * row is added, so one that has lost any is never shorter than what that leaves: "Rows past the
     * history limit go in silence before 3.8" in {@code docs/internals/tmux-behaviour.md}.
     *
     * @param collected how many rows tmux discarded, empty before 3.8
     */
    static boolean discarded(String size, String limit, String collected) {
        try {
            long most = Long.parseLong(limit);
            if (most == 0) {
                return true;
            }
            return collected.isEmpty()
                    ? Long.parseLong(size) >= most - Math.max(1, most / 10)
                    : Long.parseLong(collected) > 0;
        } catch (NumberFormatException notACount) {
            throw new MalformedResponseException("tmux reported a history that is not a number", notACount);
        }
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
