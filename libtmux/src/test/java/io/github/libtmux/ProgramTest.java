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
        assertEquals(new ProgramExit.Exited(7), Program.exitOf(PANE, "%3,1,1,7,,."));
        assertEquals(new ProgramExit.Exited(0), Program.exitOf(PANE, "%3,1,1,0,,."));
        assertEquals(new ProgramExit.Signalled("15"), Program.exitOf(PANE, "%3,1,1,,15,."));
        assertEquals(new ProgramExit.Signalled("TERM"), Program.exitOf(PANE, "%3,1,1,,TERM,."));
    }

    @Test
    void aLivePaneIsStillRunningAndADeadOneWithNoRecordSaysSo() {
        assertNull(Program.exitOf(PANE, "%3,0,1,,,."));
        assertEquals(new Unavailable(Reason.STATUS_MISSING), Program.exitOf(PANE, "%3,1,1,,,."));
    }

    /** What the program started can hold its terminal open, and the pane is not dead until it closes. */
    @Test
    void anExitThatTmuxRecordedCountsWhileTheTerminalIsOpen() {
        assertEquals(new ProgramExit.Exited(7), Program.exitOf(PANE, "%3,0,1,7,,."));
        assertEquals(new ProgramExit.Signalled("15"), Program.exitOf(PANE, "%3,0,1,,15,."));
        assertEquals(new Unavailable(Reason.PROCESS_REPLACED), Program.exitOf(PANE, "%3,0,0,7,,."));
    }

    @Test
    void anotherPaneOrAnotherProcessIsNotTheProgram() {
        assertEquals(new Unavailable(Reason.PANE_GONE), Program.exitOf(PANE, ",,0,,,."));
        assertEquals(new Unavailable(Reason.PROCESS_REPLACED), Program.exitOf(PANE, "%3,1,0,93,,."));
        assertEquals(new Unavailable(Reason.PROCESS_REPLACED), Program.exitOf(PANE, "%3,0,0,,,."));
    }

    /** A user's hook can print the answer for a pane of the user's, and tmux nothing for this one. */
    @Test
    void anAnswerAboutAnotherPaneSaysNothing() {
        assertNull(Program.exitOf(PANE, "%0,1,1,0,,."));
        assertNull(Program.exitOf(PANE, "\n%0,0,0,,,."));
    }

    /** Without its end, an answer can lack the field that says how the program ended. */
    @Test
    void anAnswerThatTmuxCutShortSaysNothing() {
        assertNull(Program.exitOf(PANE, "%3,1,1,,"));
        assertNull(Program.exitOf(PANE, "%3,1,"));
        assertNull(Program.exitOf(PANE, ""));
        assertEquals(new ProgramExit.Exited(7), Program.exitOf(PANE, "%3,1,1,7,,."));
    }

    @Test
    void anAnswerThatIsNotTheFiveFieldsIsMalformed() {
        assertThrows(MalformedResponseException.class, () -> Program.exitOf(PANE, "%3,1,1,."));
        assertThrows(MalformedResponseException.class, () -> Program.exitOf(PANE, "%3,1,1,7,,,."));
        assertThrows(MalformedResponseException.class, () -> Program.exitOf(PANE, "%3,1,1,seven,,."));
    }

    /** A user's after-display-message hook can print lines around tmux's own reply. */
    @Test
    void stateLineIgnoresHookOutputAndRejectsAmbiguousRows() {
        assertEquals("%3,1,1,7,,.", Program.stateLine(PANE, List.of("%3,1,1,7,,.", "saved")));
        assertEquals("%3,1,1,7,,.", Program.stateLine(PANE, List.of("saved", "%3,1,1,7,,.")));
        assertEquals(",0,0,,,.", Program.stateLine(PANE, List.of(",0,0,,,.", "saved")));
        assertEquals(",0,0,,,.", Program.stateLine(PANE, List.of(",noise,.", ",0,0,,,.")));
        assertEquals("%3,1,1,7,,.", Program.stateLine(PANE, List.of("%0,1,1,0,,.", "%3,1,1,7,,.")));
        assertNull(Program.stateLine(PANE, List.of("%0,1,1,0,,.", "saved")));
        assertNull(Program.stateLine(PANE, List.of("%3,1,1,7,")));
        assertNull(Program.stateLine(PANE, List.of("%3,1,1,7,,.", "%3,0,1,,,.")));
        assertNull(Program.stateLine(PANE, List.of()));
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

    /** Half of a character has no UTF-8, and Java would send a question mark in its place. */
    @Test
    void aSpecRefusesAnUnpairedSurrogate() {
        String half = "half \ud83d of it";
        ProgramSpec.Builder worker = ProgramSpec.builder("worker");

        assertThrows(IllegalArgumentException.class, () -> ProgramSpec.builder(half));
        assertThrows(IllegalArgumentException.class, () -> worker.args(half));
        assertThrows(IllegalArgumentException.class, () -> worker.env("NAME", half));
        assertThrows(IllegalArgumentException.class, () -> worker.env(half, "value"));

        String whole = "both \ud83d\ude00 halves";
        assertEquals(List.of(whole), worker.args(whole).build().arguments());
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
}
