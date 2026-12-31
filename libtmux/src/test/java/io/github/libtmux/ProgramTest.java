package io.github.libtmux;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.libtmux.ProgramExit.Unavailable;
import io.github.libtmux.ProgramExit.Unavailable.Reason;
import io.github.libtmux.exception.MalformedResponseException;
import java.nio.file.Path;
import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** What a program's spec refuses and how a pane's answer is read, where no tmux is needed to say. */
final class ProgramTest {

    private static final PaneId PANE = new PaneId("%3");

    @Test
    void aDeadPaneReportsAnExitStatusOrASignal() {
        assertEquals(new ProgramExit.Exited(7), Program.exitOf(PANE, "42", "%3,1,42,7,,,."));
        assertEquals(new ProgramExit.Exited(0), Program.exitOf(PANE, "42", "%3,1,42,0,,,."));
        assertEquals(new ProgramExit.Signalled("15"), Program.exitOf(PANE, "42", "%3,1,42,,15,,."));
        assertEquals(new ProgramExit.Signalled("TERM"), Program.exitOf(PANE, "42", "%3,1,42,,TERM,,."));
    }

    /**
     * tmux 3.8 names no process for a dead pane, where up to 3.7c the last one is still named. The
     * last field is what the pane's hook recorded when the process that ended was started.
     */
    @Test
    void aDeadPaneThatNamesNoProcessIsTheProgramWhenThePaneRecordedItsProcess() {
        assertEquals(new ProgramExit.Exited(7), Program.exitOf(PANE, "42", "%3,1,,7,,42,."));
        assertEquals(new ProgramExit.Signalled("15"), Program.exitOf(PANE, "42", "%3,1,,,15,42,."));
        assertEquals(new Unavailable(Reason.STATUS_MISSING), Program.exitOf(PANE, "42", "%3,1,,,,42,."));
    }

    /**
     * tmux 3.8 names no process either for a pane whose program closed its terminal and goes on, and
     * does not call that pane dead until the program has exited.
     */
    @Test
    void aLivePaneThatNamesNoProcessIsStillTheProgramWhenThePaneRecordedItsProcess() {
        assertNull(Program.exitOf(PANE, "42", "%3,0,,,,42,."));
        assertEquals(new Unavailable(Reason.PROCESS_REPLACED), Program.exitOf(PANE, "42", "%3,0,,,,43,."));
        assertEquals(new Unavailable(Reason.PROCESS_REPLACED), Program.exitOf(PANE, "42", "%3,0,,,,,."));
    }

    /** A replacement that has ended left its own exit status in the pane, and its own process in the record. */
    @Test
    void aDeadPaneThatRecordedAnotherProcessOrNoneIsNotTheProgram() {
        Unavailable replaced = new Unavailable(Reason.PROCESS_REPLACED);
        assertEquals(replaced, Program.exitOf(PANE, "42", "%3,1,,9,,43,."));
        assertEquals(replaced, Program.exitOf(PANE, "42", "%3,1,,,15,43,."));
        assertEquals(replaced, Program.exitOf(PANE, "42", "%3,1,,7,,,."));
        assertEquals(replaced, Program.exitOf(PANE, "42", "%3,1,,7,,42,43,."));
    }

    @Test
    void aLivePaneIsStillRunningAndADeadOneWithNoRecordSaysSo() {
        assertNull(Program.exitOf(PANE, "42", "%3,0,42,,,,."));
        assertNull(Program.exitOf(PANE, "42", "%3,0,42,,,42,."));
        assertEquals(new Unavailable(Reason.STATUS_MISSING), Program.exitOf(PANE, "42", "%3,1,42,,,,."));
    }

    @Test
    void anotherPaneOrAnotherProcessIsNotTheProgram() {
        assertEquals(new Unavailable(Reason.PANE_GONE), Program.exitOf(PANE, "42", ",,,,,,."));
        assertEquals(new Unavailable(Reason.PROCESS_REPLACED), Program.exitOf(PANE, "42", "%3,1,43,93,,,."));
        assertEquals(new Unavailable(Reason.PROCESS_REPLACED), Program.exitOf(PANE, "42", "%3,0,43,,,43,."));
    }

    /** On 3.8 a dead pane names no process, so without its end this answer reads as another process's. */
    @Test
    void anAnswerThatTmuxCutShortSaysNothing() {
        assertNull(Program.exitOf(PANE, "42", "%3,1,,7,,"));
        assertNull(Program.exitOf(PANE, "42", "%3,1,,"));
        assertNull(Program.exitOf(PANE, "42", ""));
        assertEquals(new ProgramExit.Exited(7), Program.exitOf(PANE, "42", "%3,1,,7,,42,."));
    }

    @Test
    void anAnswerThatIsNotTheSixFieldsIsMalformed() {
        assertThrows(MalformedResponseException.class, () -> Program.exitOf(PANE, "42", "%3,1,42,."));
        assertThrows(MalformedResponseException.class, () -> Program.exitOf(PANE, "42", "%3,1,42,7,,."));
        assertThrows(MalformedResponseException.class, () -> Program.exitOf(PANE, "42", "%3,1,42,seven,,,."));
    }

    /** tmux prints the number on Linux and the name where the platform lists names, in either case. */
    @ParameterizedTest
    @CsvSource({"15,15", "TERM,15", "term,15", "SIGTERM,15", "9,9", "KILL,9", "HUP,1", "2,2", "31,31"})
    void aSignalsNumberIsReadFromEitherSpelling(String reported, int number) {
        assertEquals(OptionalInt.of(number), new ProgramExit.Signalled(reported).number());
    }

    /** USR1 is 10 on Linux and 30 on the BSDs, so its name alone does not say. */
    @Test
    void aNameWhoseNumberDependsOnThePlatformHasNoNumber() {
        assertEquals(OptionalInt.empty(), new ProgramExit.Signalled("USR1").number());
        assertEquals(OptionalInt.empty(), new ProgramExit.Signalled("").number());
    }

    @Test
    void aScreenKeepsItsNewestWholeRowsWithinBothBounds() {
        List<String> captured = List.of("one", "two", "three", "four");

        assertEquals(new ProgramScreen(captured, false), ProgramScreen.bounded(captured, 4, 100));
        assertEquals(new ProgramScreen(List.of("three", "four"), true), ProgramScreen.bounded(captured, 2, 100));
        // "four\n" is 5 bytes and "three\n" 6: 11 fit, 10 do not.
        assertEquals(new ProgramScreen(List.of("three", "four"), true), ProgramScreen.bounded(captured, 4, 11));
        assertEquals(new ProgramScreen(List.of("four"), true), ProgramScreen.bounded(captured, 4, 10));
        assertEquals(new ProgramScreen(List.of(), true), ProgramScreen.bounded(captured, 4, 4));
        assertEquals(new ProgramScreen(List.of(), false), ProgramScreen.bounded(List.of(), 4, 4));
    }

    /** A bound in bytes counts what the row encodes to, not its characters. */
    @Test
    void aScreensByteBoundCountsUtf8() {
        assertEquals(new ProgramScreen(List.of(), true), ProgramScreen.bounded(List.of("雪雪"), 4, 6));
        assertEquals(new ProgramScreen(List.of("雪雪"), false), ProgramScreen.bounded(List.of("雪雪"), 4, 7));
    }

    @Test
    void aSpecRefusesWhatNoArgumentCanCarryBeforeTmuxIsAsked() {
        assertThrows(IllegalArgumentException.class, () -> ProgramSpec.builder(""));
        assertThrows(IllegalArgumentException.class, () -> ProgramSpec.builder("-worker"));
        assertThrows(IllegalArgumentException.class, () -> ProgramSpec.builder("worker\0"));
        ProgramSpec.Builder worker = ProgramSpec.builder("./-worker");
        assertThrows(IllegalArgumentException.class, () -> worker.args("fine", "bad\0argument"));
        assertThrows(IllegalArgumentException.class, () -> worker.in(Path.of("relative")));
        assertThrows(IllegalArgumentException.class, () -> worker.env("A=B", "value"));
        assertThrows(IllegalArgumentException.class, () -> worker.env("", "value"));
        assertThrows(IllegalArgumentException.class, () -> worker.sized(new Dimensions(0, 24)));
        assertThrows(IllegalArgumentException.class, () -> worker.screenRows(0));
        assertThrows(IllegalArgumentException.class, () -> worker.screenBytes(0));
        assertEquals(List.of(), worker.build().arguments(), "a refused argument list adds none of its arguments");
    }

    @Test
    void aSpecKeepsArgumentsExactlyAsGiven() {
        ProgramSpec spec = ProgramSpec.builder("printf")
                .args("%s", "")
                .args(List.of("two words", "ends;"))
                .build();

        assertEquals(List.of("%s", "", "two words", "ends;"), spec.arguments());
        assertEquals(
                spec,
                ProgramSpec.builder("printf")
                        .args("%s", "", "two words", "ends;")
                        .build());
    }

    /** From 3.8 tmux counts what it discarded; before, a history that lost rows is at least nine tenths full. */
    @ParameterizedTest
    @CsvSource({
        "2000, 2000, '', true",
        "1800, 2000, '', true",
        "1799, 2000, '', false",
        "4, 5, '', true",
        "3, 5, '', false",
        "0, 1, '', true",
        "0, 0, '', true",
        "1900, 2000, 0, false",
        "1800, 2000, 200, true",
        "0, 0, 0, true"
    })
    void rowsTmuxDiscardedAreToldFromAShortHistory(String size, String limit, String collected, boolean discarded) {
        assertEquals(discarded, ProgramScreen.discarded(size, limit, collected));
    }
}
