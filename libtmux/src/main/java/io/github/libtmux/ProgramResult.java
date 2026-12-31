package io.github.libtmux;

import java.util.Objects;

/**
 * What {@link Server#runProgram} learned before it removed the program's session.
 *
 * @param exit how the wait for the program ended
 * @param screen what the program had drawn when the wait ended; empty when the pane could no longer
 *     be read, or ran a process other than the program
 * @since 0.1.6
 */
public record ProgramResult(ProgramExit exit, ProgramScreen screen) {

    public ProgramResult {
        Objects.requireNonNull(exit, "exit");
        Objects.requireNonNull(screen, "screen");
    }
}
