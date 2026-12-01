package io.github.libtmux;

/** Tells what tmux reported about the original process in a terminal application. */
public sealed interface ProgramExit
        permits ProgramExit.Exited, ProgramExit.Signalled, ProgramExit.TimedOut, ProgramExit.Unavailable {

    /**
     * Carries a normal shell or application exit observed by tmux.
     *
     * @param status the numeric exit status
     */
    record Exited(int status) implements ProgramExit {}

    /**
     * Carries the signal that ended the process, when tmux reported it.
     *
     * @param signal the name or decimal number reported by tmux, such as {@code TERM} or {@code 15}
     */
    record Signalled(String signal) implements ProgramExit {}

    /** Indicates that the application did not report an exit within the observation deadline. */
    record TimedOut() implements ProgramExit {}

    /**
     * Indicates that tmux could no longer report the original process's outcome.
     *
     * @param reason why the original process's outcome could not be recovered
     */
    record Unavailable(Reason reason) implements ProgramExit {
        /** Describes why an exit is unavailable. */
        public enum Reason {
            /** The server ended or was replaced. */
            SERVER_GONE,
            /** The private pane ended before its status could be read. */
            PANE_GONE,
            /** Another process was started in the pane. */
            PROCESS_REPLACED,
            /** The pane was dead and tmux supplied neither an exit status nor a signal. */
            STATUS_MISSING
        }
    }
}
