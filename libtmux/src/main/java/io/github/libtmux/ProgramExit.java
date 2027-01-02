package io.github.libtmux;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;

/**
 * How a wait for a {@link Program} ended.
 *
 * <p>Sealed, so a {@code switch} over it is checked for the case it forgot. An exit status and a
 * signal are different answers: a program that calls {@code exit 143} is {@link Exited}, and one
 * ended by {@code SIGTERM} is {@link Signalled}, where a shell would report 143 for both.
 *
 * <table>
 *   <caption>Outcomes, meanings, and next steps</caption>
 *   <thead>
 *     <tr><th>Outcome</th><th>Meaning</th><th>Next step</th></tr>
 *   </thead>
 *   <tbody>
 *     <tr><td>{@code Exited(0)}</td><td>Program exited normally</td><td>Done</td></tr>
 *     <tr><td>{@code Exited(125/126/127)}</td><td>Program status, or wrapper shell could not enter directory, exec, or find executable</td><td>Check stderr/screen, directory, and {@code PATH}</td></tr>
 *     <tr><td>{@code Exited(other)}</td><td>Program returned a nonzero exit status</td><td>Handle program failure</td></tr>
 *     <tr><td>{@code Signalled(sig)}</td><td>A signal ended the program</td><td>Inspect {@code number()} or raw {@code signal()}</td></tr>
 *     <tr><td>{@code TimedOut}</td><td>Wait deadline passed first</td><td>Wait again, call {@link Program#terminate}, or close</td></tr>
 *     <tr><td>{@code Unavailable(SERVER_GONE)}</td><td>Server exited or another server answers at its socket</td><td>Restart or reconnect; do not reuse handle</td></tr>
 *     <tr><td>{@code Unavailable(PANE_GONE)}</td><td>Pane was closed externally or by {@link Program#close}</td><td>Stop waiting; no exit status remains</td></tr>
 *     <tr><td>{@code Unavailable(PROCESS_REPLACED)}</td><td>Another process took the pane (sticky for this handle)</td><td>Stop using this handle; {@code close()} leaves their pane alone</td></tr>
 *     <tr><td>{@code Unavailable(STATUS_MISSING)}</td><td>Pane is dead with no status yet (or closed its terminal on &lt;3.7)</td><td>Wait again or inspect screen</td></tr>
 *   </tbody>
 * </table>
 *
 * @since 0.1.6
 */
public sealed interface ProgramExit {

    /**
     * The program returned an exit status.
     *
     * <p>125, 126 and 127 can come from the shell that starts the program: it could not enter
     * {@link ProgramSpec#directory()}, or could not run or find the executable. It prints why.
     *
     * @param status the exit status, 0 to 255
     */
    record Exited(int status) implements ProgramExit {}

    /**
     * A signal ended the program.
     *
     * @param signal the signal as tmux reports it: its number where the platform does not name
     *     signals, as on Linux ({@code 15}), and its name where it does ({@code TERM})
     */
    record Signalled(String signal) implements ProgramExit {

        private static final Map<String, Integer> PORTABLE =
                Map.of("HUP", 1, "INT", 2, "QUIT", 3, "ABRT", 6, "KILL", 9, "ALRM", 14, "TERM", 15);

        public Signalled {
            Objects.requireNonNull(signal, "signal");
        }

        /**
         * The signal's number, when tmux reported one or named a signal POSIX numbers the same
         * everywhere: HUP, INT, QUIT, ABRT, KILL, ALRM and TERM.
         *
         * @return the number, or empty for a name whose number depends on the platform
         */
        public OptionalInt number() {
            if (!signal.isEmpty() && signal.chars().allMatch(c -> c >= '0' && c <= '9') && signal.length() <= 9) {
                return OptionalInt.of(Integer.parseInt(signal));
            }
            String name = signal.toUpperCase(Locale.ROOT);
            Integer portable = PORTABLE.get(name.startsWith("SIG") ? name.substring(3) : name);
            return portable == null ? OptionalInt.empty() : OptionalInt.of(portable);
        }
    }

    /**
     * The wait's deadline came first. The program was still running when tmux last answered this
     * wait, or tmux did not answer before the deadline.
     */
    record TimedOut() implements ProgramExit {}

    /**
     * The program's end cannot be read.
     *
     * @param reason what stands in the way
     */
    record Unavailable(Reason reason) implements ProgramExit {

        public Unavailable {
            Objects.requireNonNull(reason, "reason");
        }

        /** Why a program's end cannot be read. */
        public enum Reason {
            /** The tmux server is gone, or another one answers at its address. */
            SERVER_GONE,
            /** The pane is gone: something closed it, or the program was closed. */
            PANE_GONE,
            /**
             * Something else respawned the pane, so the process it holds, or the one that ended
             * in it, is not this program. Its exit status, signal and rows are not reported.
             */
            PROCESS_REPLACED,
            /**
             * tmux reports the pane dead and holds no exit status or signal for it. The screen can
             * still be read, and a later wait reports the status if tmux records one.
             *
             * <p>tmux before 3.7 also reports this for a program that closed its terminal and is
             * still running. A tmux before 3.6 built with utempter can miss a program's exit until
             * another of the server's children ends; the first wait that finds no status has such
             * a tmux run one, once for the program, and reads the status it then records.
             */
            STATUS_MISSING
        }
    }
}
