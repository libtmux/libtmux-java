package io.github.libtmux;

import java.util.List;
import java.util.Objects;
import kotlin.annotations.jvm.ReadOnly;

/**
 * Reports an owning run's exit observation and last visible screen.
 *
 * <p>Standard output and standard error written to the terminal share the same rows.
 * Terminal wrapping, cursor updates, and scrolling affect those rows.
 *
 * @param exit the outcome of the exit observation
 * @param screen immutable rows of the last visible screen, in terminal order, or empty when lost
 */
public record ProgramResult(ProgramExit exit, @ReadOnly List<String> screen) {
    public ProgramResult {
        Objects.requireNonNull(exit, "exit");
        screen = List.copyOf(screen);
    }
}
