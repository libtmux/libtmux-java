package io.github.libtmux.it;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.github.libtmux.Dimensions;
import io.github.libtmux.Pane;
import io.github.libtmux.PaneId;
import io.github.libtmux.Program;
import io.github.libtmux.ProgramExit;
import io.github.libtmux.ProgramResult;
import io.github.libtmux.ProgramScreen;
import io.github.libtmux.ProgramSpec;
import io.github.libtmux.Server;
import io.github.libtmux.Session;
import io.github.libtmux.SessionId;
import io.github.libtmux.TmuxVersion;
import io.github.libtmux.exception.DispatchException;
import io.github.libtmux.exception.LibTmuxException;
import io.github.libtmux.exception.MalformedResponseException;
import io.github.libtmux.exception.TargetGoneException;
import io.github.libtmux.junit5.TmuxExtension;
import io.github.libtmux.transport.CommandRequest;
import io.github.libtmux.transport.CommandResult;
import io.github.libtmux.transport.DispatchOutcome;
import io.github.libtmux.transport.ProcessTransport;
import io.github.libtmux.transport.TmuxTransport;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiFunction;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A program run in a session of its own on the tmux of the lane: its arguments arrive as given, its
 * end is reported as an exit status or a signal, and removing it leaves the fixture's session alone.
 *
 * <p>A program here that is checked after it has ended writes to a file, and a program whose screen
 * is read stays until the test has seen its output there. tmux can notice an exit before it has read
 * the program's last bytes, so the screen of a program that wrote and exited at once is not
 * something a test can assert on.
 */
@ExtendWith(TmuxExtension.class)
final class ProgramIntegrationTest {

    private static final Duration WAIT = Duration.ofSeconds(20);

    /** For a wait that is meant to run out: long enough for a loaded tmux to answer the first look. */
    private static final Duration SHORT_WAIT = Duration.ofSeconds(1);

    @TempDir
    Path directory;

    @Test
    void anExitStatusOfSevenIsReportedAsSeven(Server server) throws Exception {
        ProgramResult result = server.runProgram(sh("exit 7"), WAIT);

        assertEquals(new ProgramExit.Exited(7), result.exit());
    }

    /** {@code exit 143} is what a shell reports for SIGTERM, and is not one. */
    @Test
    void aSignalIsReportedAsTheSignalAndNotAsAnExitStatus(Server server) throws Exception {
        ProgramExit signalled = server.runProgram(sh("kill -TERM $$"), WAIT).exit();
        ProgramExit returned = server.runProgram(sh("exit 143"), WAIT).exit();

        assertEquals(
                OptionalInt.of(15),
                assertInstanceOf(ProgramExit.Signalled.class, signalled).number());
        assertEquals(new ProgramExit.Exited(143), returned);
    }

    /** The test watches the pane die with a read of its own, so the program's one look comes after. */
    @Test
    void aProgramThatEndsBeforeTheFirstWaitIsStillReported(Server server) throws Exception {
        try (Program program = server.startProgram(sh("exit 3"))) {
            assertTrue(Await.until(() -> recorded(program, "3")), "the program ended");

            assertEquals(new ProgramExit.Exited(3), program.awaitExit(WAIT));
        }
    }

    @Test
    void closingRemovesTheProgramsPaneAndLeavesTheSessionThatWasThere(Server server) {
        List<SessionId> before = server.sessions().stream().map(Session::id).toList();
        assertFalse(before.isEmpty(), "the fixture starts with a session");
        PaneId pane;
        try (Program program = server.startProgram(ProgramSpec.builder("cat").build())) {
            pane = program.pane().id();
            assertTrue(paneIds(server).contains(pane), "the program's pane exists while it is open");
            assertEquals(before.size() + 1, server.sessions().size(), "the program runs in a session of its own");
        }

        assertFalse(paneIds(server).contains(pane), "the program's pane is gone");
        assertEquals(before, server.sessions().stream().map(Session::id).toList());
    }

    /** Any client can add to the program's session, and what it added is not the program's to remove. */
    @Test
    void closingLeavesTheWindowAndThePaneThatSomethingElsePutThere(Server server) throws Exception {
        Pane window;
        Pane beside;
        long ran;
        try (Program program = server.startProgram(ProgramSpec.builder("cat").build())) {
            ran = pid(program.pane());
            window = program.pane()
                    .window()
                    .session()
                    .newWindow(added -> added.running("sleep", "600"))
                    .activePane()
                    .orElseThrow();
            beside = program.pane().split(added -> added.running("sleep", "600"));
        }

        assertTrue(Await.until(() -> ended(ran)), "the program ended");
        assertEquals("0", window.expand("#{pane_dead}"), "the window that was added is still there");
        assertEquals("0", beside.expand("#{pane_dead}"), "the pane that was added is still there");
    }

    /**
     * A swap puts the program's pane in another session and a stranger's in its own, where removing
     * the session would end the stranger and leave the program running.
     */
    @Test
    void closingEndsAProgramWhosePaneWasSwappedAndLeavesTheOtherPane(Server server) throws Exception {
        Pane other = server.newSession(session -> session.named("other").running("sleep", "600"))
                .activePane()
                .orElseThrow();
        long ran;
        try (Program program = server.startProgram(ProgramSpec.builder("cat").build())) {
            ran = pid(program.pane());
            other.swapWith(program.pane());
        }

        assertTrue(Await.until(() -> ended(ran)), "the program ended");
        assertEquals("0", other.expand("#{pane_dead}"), "the other pane is still there");
    }

    /** A window that is linked into a second session outlives the session it was made in. */
    @Test
    void closingEndsAProgramWhoseWindowIsLinkedElsewhere(Server server) throws Exception {
        Session other = server.newSession(session -> session.named("other").running("sleep", "600"));
        long ran;
        try (Program program = server.startProgram(ProgramSpec.builder("cat").build())) {
            ran = pid(program.pane());
            program.pane().window().linkTo(other);
        }

        assertTrue(Await.until(() -> ended(ran)), "the program ended");
        assertEquals(1, other.refresh().windows().size(), "the other session keeps its own window only");
    }

    /**
     * An interrupt can reach the caller after tmux has run a step of the start and before the caller
     * has read the answer, which for the first step names the pane. The start fails, the interrupt
     * stays set, and the pane it made is removed, while a window that another client opened in its
     * session by then is not.
     */
    @ParameterizedTest
    @ValueSource(strings = {"new-session", "respawn-pane"})
    void aStartThatIsInterruptedRemovesItsProgramAndNothingElse(String step, Server server) {
        List<PaneId> before = paneIds(server);
        List<Pane> made = new ArrayList<>();
        List<Pane> added = new ArrayList<>();
        TmuxTransport interrupting = new TmuxTransport() {
            private final ProcessTransport delegate = new ProcessTransport();

            @Override
            public CommandResult execute(CommandRequest request) {
                CommandResult result = delegate.execute(request);
                if (request.commands().stream().flatMap(List::stream).anyMatch(word -> word.contains(step))) {
                    made.addAll(server.panes().stream()
                            .filter(pane -> !before.contains(pane.id()))
                            .toList());
                    added.add(made.getFirst()
                            .window()
                            .session()
                            .newWindow(window -> window.running("sleep", "600"))
                            .activePane()
                            .orElseThrow());
                    Thread.currentThread().interrupt();
                    throw new DispatchException.Failed(
                            "interrupted while awaiting tmux", DispatchOutcome.UNKNOWN, null);
                }
                return result;
            }

            @Override
            public void close() {
                delegate.close();
            }
        };
        try (Server interrupted = Server.using(server.config(), interrupting)) {
            assertThrows(
                    DispatchException.Failed.class,
                    () -> interrupted.startProgram(ProgramSpec.builder("cat").build()));

            assertTrue(Thread.interrupted(), "the interrupt is left set");
        }

        assertEquals(1, made.size(), "the start had made one pane");
        assertFalse(paneIds(server).contains(made.getFirst().id()), "the program's pane is gone");
        assertEquals("0", added.getFirst().expand("#{pane_dead}"), "the window that was added is still there");
    }

    /**
     * An interrupt can come before the removal, as its command is sent, and while tmux runs it. The
     * pane is gone each time, and the interrupt is still set.
     */
    @ParameterizedTest
    @ValueSource(strings = {"before", "as it is sent", "while it runs"})
    void closingUnderAnInterruptRemovesThePane(String when, Server server) {
        List<PaneId> before = paneIds(server);
        AtomicBoolean interrupted = new AtomicBoolean(when.equals("before"));
        TmuxTransport interrupting = through((request, tmux) -> {
            if (!names(request, "kill-pane") || !interrupted.compareAndSet(false, true)) {
                return tmux.execute(request);
            }
            if (when.equals("while it runs")) {
                tmux.execute(request);
            }
            Thread.currentThread().interrupt();
            return tmux.execute(request);
        });
        try (Server closing = Server.using(server.config(), interrupting)) {
            Program program = closing.startProgram(ProgramSpec.builder("cat").build());
            if (when.equals("before")) {
                Thread.currentThread().interrupt();
            }

            program.close();

            assertTrue(Thread.interrupted(), "the interrupt is left set");
        }
        assertTrue(interrupted.get());
        assertEquals(before, paneIds(server), "the program's pane is gone");
    }

    /** As it does for closing, an interrupt can reach the thread while a failed start is cleaned up. */
    @Test
    void anInterruptWhileAFailedStartIsCleanedUpLeavesNothing(Server server) {
        List<PaneId> before = paneIds(server);
        AtomicBoolean interrupted = new AtomicBoolean();
        TmuxTransport failing = through((request, tmux) -> {
            CommandResult result = tmux.execute(request);
            if (names(request, "new-session")) {
                throw new DispatchException.TimedOut("tmux exceeded its deadline", DispatchOutcome.UNKNOWN, null);
            }
            if (looksForWhatIsLeft(request) && interrupted.compareAndSet(false, true)) {
                Thread.currentThread().interrupt();
                return tmux.execute(request);
            }
            return result;
        });
        try (Server started = Server.using(server.config(), failing)) {
            assertThrows(
                    DispatchException.TimedOut.class,
                    () -> started.startProgram(ProgramSpec.builder("cat").build()));

            assertTrue(Thread.interrupted(), "the interrupt is left set");
        }
        assertTrue(interrupted.get(), "the cleanup was interrupted");
        assertEquals(before, paneIds(server), "the program's pane is gone");
    }

    /**
     * A user's hook can open a pane of the user's whose command holds the name of the program's
     * session. It is not the program's, when the start ends well and when the hook outlasts it.
     */
    @ParameterizedTest
    @CsvSource({"echo opened, 30", "sleep 6, 2"})
    void aPaneWhoseCommandNamesTheProgramsSessionIsLeftAlone(String then, int seconds, Server server) {
        Session users = server.newSession(session -> session.named("users").running("sleep", "600"));
        String opens = String.join(" ", server.config().endpointCommand())
                + " new-window -d -t users: 'echo watching #{session_name}; sleep 600'; " + then;
        assertTrue(server.cmd("set-hook", "-g", "after-new-session", "run-shell \"" + opens + "\"")
                .succeeded());

        try (Program program = server.within(Duration.ofSeconds(seconds))
                .startProgram(ProgramSpec.builder("cat").build())) {
            assertEquals("0", program.pane().expand("#{pane_dead}"));
            assertEquals("echo opened", then, "the slow hook outlasts the start");
        } catch (DispatchException.TimedOut late) {
            assertEquals("sleep 6", then, late.toString());
        }

        assertTrue(
                server.sessions().stream().noneMatch(session -> session.name().startsWith("libtmux-program-")));
        List<Pane> theirs = users.refresh().windows().stream()
                .flatMap(window -> window.panes().stream())
                .filter(pane -> pane.expand("#{pane_start_command}").contains("watching libtmux-program-"))
                .toList();
        assertEquals(1, theirs.size(), "the user's pane is there");
        assertEquals("0", theirs.getFirst().expand("#{pane_dead}"), "and still runs");
    }

    /** What stalled tmux past the start's deadline can outlast a second one of the same length. */
    @Test
    void aStartThatRanOutOfTimeIsGivenLongerToCleanUp(Server server) throws Exception {
        List<PaneId> before = paneIds(server);
        String tmuxProcess =
                server.cmd("display-message", "-p", "#{pid}").stdout().getFirst();
        List<Process> resuming = new CopyOnWriteArrayList<>();
        TmuxTransport stalling = through((request, tmux) -> {
            if (names(request, "respawn-pane")) {
                try {
                    assertEquals(
                            0,
                            new ProcessBuilder("kill", "-STOP", tmuxProcess)
                                    .start()
                                    .waitFor());
                    resuming.add(new ProcessBuilder("sh", "-c", "sleep 3; kill -CONT " + tmuxProcess).start());
                } catch (IOException | InterruptedException failure) {
                    throw new IllegalStateException(failure);
                }
            }
            return tmux.execute(request);
        });
        try (Server hurried = Server.using(
                server.config().toBuilder()
                        .defaultTimeout(Duration.ofSeconds(1))
                        .build(),
                stalling)) {
            assertThrows(
                    DispatchException.TimedOut.class,
                    () -> hurried.startProgram(ProgramSpec.builder("cat").build()));
        } finally {
            for (Process resumes : resuming) {
                resumes.waitFor();
            }
        }
        assertEquals(1, resuming.size(), "tmux was stopped once");
        assertEquals(before, paneIds(server), "the program's pane is gone");
    }

    /** From 3.7 a slow tmux cuts a listing's rows short too, and the cut row is the program's. */
    @Test
    void aListingThatWasCutShortIsReadAgainToCleanUp(Server server) {
        List<PaneId> before = paneIds(server);
        AtomicBoolean cut = new AtomicBoolean();
        TmuxTransport slow = through((request, tmux) -> {
            CommandResult result = tmux.execute(request);
            if (names(request, "new-session")) {
                throw new DispatchException.TimedOut("tmux exceeded its deadline", DispatchOutcome.UNKNOWN, null);
            }
            if (!looksForWhatIsLeft(request) || !cut.compareAndSet(false, true)) {
                return result;
            }
            return new CommandResult(
                    result.exitCode(),
                    result.stdout().stream()
                            .map(row -> row.startsWith("1,") ? "1," : row)
                            .toList(),
                    result.stderr());
        });
        try (Server started = Server.using(server.config(), slow)) {
            assertThrows(
                    DispatchException.TimedOut.class,
                    () -> started.startProgram(ProgramSpec.builder("cat").build()));
        }
        assertTrue(cut.get(), "a row was cut short");
        assertEquals(before, paneIds(server), "the program's pane is gone");
    }

    /** So is one that a start begins or ends with, where the cut row does not have its fields. */
    @Test
    void aListingThatWasCutShortDoesNotStopAStart(Server server) throws Exception {
        AtomicBoolean cutBefore = new AtomicBoolean();
        AtomicBoolean cutAfter = new AtomicBoolean();
        AtomicBoolean spawned = new AtomicBoolean();
        TmuxTransport slow = through((request, tmux) -> {
            CommandResult result = tmux.execute(request);
            if (names(request, "respawn-pane")) {
                spawned.set(true);
            }
            if (!names(request, "list-panes") || !(spawned.get() ? cutAfter : cutBefore).compareAndSet(false, true)) {
                return result;
            }
            return new CommandResult(
                    result.exitCode(),
                    result.stdout().stream()
                            .map(row -> row.matches(".*%[0-9]+.*") ? row.substring(0, row.length() / 2) : row)
                            .toList(),
                    result.stderr());
        });
        try (Server started = Server.using(server.config(), slow)) {
            assertEquals(
                    new ProgramExit.Exited(7),
                    started.runProgram(sh("exit 7"), WAIT).exit());
        }
        assertTrue(cutBefore.get(), "a row was cut short before the start");
        assertTrue(cutAfter.get(), "a row was cut short after it");
    }

    /**
     * A user's hook can open a pane with the very words the program's pane was started with. A start
     * that fails removes its own by the id that tmux named. Where the answer with that id was lost, it
     * cannot tell the two apart, and names them.
     */
    @ParameterizedTest
    @ValueSource(strings = {"new-session", "respawn-pane"})
    void aPaneWithACopyOfTheProgramsCommandIsLeftByAFailedStart(String step, Server server) {
        Session users = server.newSession(session -> session.named("users").running("sleep", "600"));
        Set<PaneId> before = new HashSet<>(paneIds(server));
        String opens =
                String.join(" ", server.config().endpointCommand()) + " new-window -d -t users: #{pane_start_command}";
        assertTrue(server.cmd("set-hook", "-g", "after-new-session", "run-shell \"" + opens + "; true\"")
                .succeeded());
        TmuxTransport failing = through((request, tmux) -> {
            CommandResult result = tmux.execute(request);
            if (names(request, step)) {
                throw new DispatchException.TimedOut("tmux exceeded its deadline", DispatchOutcome.UNKNOWN, null);
            }
            return result;
        });
        DispatchException.TimedOut failure;
        try (Server started = Server.using(server.config(), failing)) {
            failure = assertThrows(
                    DispatchException.TimedOut.class,
                    () -> started.startProgram(ProgramSpec.builder("cat").build()));
        }

        Set<PaneId> theirs = users.refresh().windows().stream()
                .flatMap(window -> window.panes().stream())
                .map(Pane::id)
                .filter(pane -> !before.contains(pane))
                .collect(Collectors.toSet());
        assertEquals(1, theirs.size(), "the user's pane is there");
        Set<PaneId> left = new HashSet<>(paneIds(server));
        left.removeAll(before);
        if (step.equals("respawn-pane")) {
            assertEquals(theirs, left, "the program's pane is gone");
            assertEquals(0, failure.getSuppressed().length);
        } else {
            assertEquals(2, left.size(), "neither was removed");
            String why = String.valueOf(failure.getSuppressed()[0].getCause());
            assertTrue(left.stream().allMatch(pane -> why.contains(pane.value())), why);
        }
    }

    /**
     * A user's hook can print the row that names the program's pane once more, for a pane of the user's.
     * tmux can have cut its own row short by then, or print nothing in its place, so that the other one
     * is all there is. No program is started in the user's pane, and nothing is removed for it.
     */
    @ParameterizedTest
    @ValueSource(strings = {"whole", "cut short", "empty"})
    void aRowThatAHookPrintsForAUsersPaneDoesNotGiveItToTheProgram(String own, Server server) {
        Pane users = server.newSession(session -> session.named("users").running("sleep", "600"))
                .activePane()
                .orElseThrow();
        String state = "#{pane_pid} #{pane_dead} #{remain-on-exit} #{pane_start_command}";
        String before = users.expand(state);
        List<PaneId> panes = paneIds(server);
        assertTrue(server.cmd("set-hook", "-g", "after-new-session", "display-message -p -t users '#{E:hook_flag_F}'")
                .succeeded());
        TmuxTransport slow = through((request, tmux) -> {
            CommandResult result = tmux.execute(request);
            if (!names(request, "new-session")) {
                return result;
            }
            List<String> rows = new ArrayList<>(result.stdout());
            assertEquals(2, rows.size(), "the hook printed the row, too");
            String row = rows.getFirst();
            rows.set(
                    0,
                    switch (own) {
                        case "whole" -> row;
                        case "cut short" -> row.substring(0, row.indexOf('%'));
                        default -> "";
                    });
            return new CommandResult(result.exitCode(), rows, result.stderr());
        });
        try (Server started = Server.using(server.config(), slow)) {
            assertThrows(LibTmuxException.class, () -> started.runProgram(sh("exit 7"), WAIT));
        }

        assertEquals(before, users.expand(state), "the user's pane is as it was");
        List<PaneId> left = new ArrayList<>(paneIds(server));
        left.removeAll(panes);
        assertEquals(List.of(), left, "what the start made is gone");
    }

    /**
     * When {@code new-session} fails (here width 100000), a {@code command-error} hook can print
     * this start's creation row for a pre-existing user pane or another program's pane, with or
     * without a trailing {@code run-shell 'true'} that turns tmux's exit status to 0. The start
     * must refuse without touching or naming the foreign pane, without waiting on its mark, and
     * later runs must still work.
     */
    @ParameterizedTest
    @ValueSource(strings = {"user:exit1", "user:exit0", "program:exit1", "program:exit0"})
    void aRefusedStartBesideACommandErrorHookNamesAndTouchesNoForeignPane(String variant, Server server)
            throws Exception {
        assumeTrue(server.version().atLeast(new TmuxVersion(3, 5, "")), "command-error is new in 3.5");
        Session users = server.newSession(session -> session.named("keep").running("sleep", "600"));
        Pane userPane = users.activePane().orElseThrow();
        String userState = "#{pane_pid} #{pane_dead} #{remain-on-exit} #{pane_start_command}";
        String userBefore = userPane.expand(userState);

        try (Program other = server.startProgram(sh("echo OTHER; exec sleep 600"))) {
            String target =
                    variant.startsWith("user:") ? "keep:" : other.pane().id().value();
            String suffix = variant.endsWith("exit0") ? " ; run-shell 'true'" : "";
            String hook = "display-message -p -t " + target + " '#{E:hook_flag_F}'" + suffix;
            String foreignId = variant.startsWith("user:")
                    ? userPane.id().value()
                    : other.pane().id().value();
            assertTrue(server.cmd("set-hook", "-g", "command-error", hook).succeeded());
            try {
                long started = System.nanoTime();
                LibTmuxException refused = assertThrows(
                        LibTmuxException.class,
                        () -> server.runProgram(
                                ProgramSpec.builder("/bin/sh")
                                        .args("-c", "echo hi; exit 7")
                                        .sized(new Dimensions(100_000, 24))
                                        .build(),
                                WAIT));
                long elapsedMs = Duration.ofNanos(System.nanoTime() - started).toMillis();

                assertFalse(
                        refused.getMessage() != null && refused.getMessage().contains(foreignId),
                        "refused start must not name foreign pane " + foreignId + ": " + refused.getMessage());
                for (Throwable suppressed : refused.getSuppressed()) {
                    assertFalse(
                            suppressed.getMessage() != null
                                    && suppressed.getMessage().contains(foreignId),
                            "cleanup must not name foreign pane " + foreignId + ": " + suppressed.getMessage());
                }
                assertEquals(0, refused.getSuppressed().length, "no failed cleanup on a refused start");
                assertTrue(
                        elapsedMs < 3_000, "must not poll the foreign pane's mark for 5 s, took " + elapsedMs + " ms");
            } finally {
                server.cmd("set-hook", "-gu", "command-error");
            }

            assertEquals(userBefore, userPane.expand(userState), "the user's pane is untouched");
            assertEquals(
                    new ProgramExit.TimedOut(),
                    other.awaitExit(Duration.ofMillis(200)),
                    "the other program is still running");
            assertTrue(
                    server.sessions().stream()
                            .noneMatch(s -> s.name().startsWith("libtmux-program-")
                                    && !s.id().equals(other.pane()
                                            .window()
                                            .session()
                                            .id())),
                    "no extra program session left");
            ProgramResult later = server.runProgram(sh("exit 3"), WAIT);
            assertEquals(new ProgramExit.Exited(3), later.exit());
        }
    }

    /**
     * The pane that such a row names can run a command made of a part of the program's, and is still
     * not the program's to start in or to remove.
     */
    @Test
    void aPaneWithAPartOfTheProgramsCommandIsNotTakenForIt(Server server) {
        Session users = server.newSession(session -> session.named("users").running("sleep", "600"));
        String opens = String.join(" ", server.config().endpointCommand())
                + " new-window -d -t users: #{s| -- .*| -- sleep 600|:pane_start_command}";
        assertTrue(server.cmd("set-hook", "-g", "after-new-session", "run-shell \"" + opens + "; true\"")
                .succeeded());
        List<Pane> theirs = new ArrayList<>();
        TmuxTransport other = through((request, tmux) -> {
            CommandResult result = tmux.execute(request);
            if (!names(request, "new-session")) {
                return result;
            }
            theirs.addAll(users.refresh().windows().stream()
                    .flatMap(window -> window.panes().stream())
                    .filter(pane -> pane.expand("#{pane_start_command}").matches(".*-start-.* -- sleep 600"))
                    .toList());
            String row = result.stdout().getFirst();
            String named =
                    row.substring(0, row.indexOf('%')) + theirs.getFirst().id().value() + ",.";
            return new CommandResult(result.exitCode(), List.of("", named), result.stderr());
        });
        try (Server started = Server.using(server.config(), other)) {
            assertThrows(TargetGoneException.class, () -> started.runProgram(sh("exit 7"), WAIT));
        }

        assertEquals(1, theirs.size(), "the hook opened a pane");
        assertTrue(paneIds(server).contains(theirs.getFirst().id()), "the user's pane is there");
        assertTrue(theirs.getFirst().expand("#{pane_start_command}").endsWith(" -- sleep 600"), "with its command");
    }

    /** What another client put into the pane before the program is that client's, and is named. */
    @Test
    void aPaneTakenBeforeTheProgramStartsIsLeft(Server server) {
        List<PaneId> before = paneIds(server);
        List<Pane> taken = new ArrayList<>();
        TmuxTransport late = through((request, tmux) -> {
            if (names(request, "respawn-pane")) {
                taken.addAll(server.panes().stream()
                        .filter(pane -> !before.contains(pane.id()))
                        .toList());
                taken.getFirst().respawn("sleep", "600");
            }
            return tmux.execute(request);
        });
        TargetGoneException refused;
        try (Server started = Server.using(server.config(), late)) {
            refused = assertThrows(
                    TargetGoneException.class,
                    () -> started.startProgram(ProgramSpec.builder("cat").build()));
        }

        Pane pane = taken.getFirst();
        assertEquals("sleep 600 0", pane.expand("#{pane_start_command} #{pane_dead}"), "what took it still runs");
        assertEquals(
                "could not remove the program's session "
                        + pane.window().session().name(),
                refused.getSuppressed()[0].getMessage());
    }

    /**
     * It can do so with the row that names the program's process as well, which tells a start by its pane
     * that it is not the program's.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aRowThatAHookPrintsForAnotherProcessIsNotThePrograms(boolean cut, Server server) throws Exception {
        server.newSession(session -> session.named("users").running("sleep", "600"));
        List<PaneId> panes = paneIds(server);
        TmuxTransport hooked = through((request, tmux) -> {
            if (!names(request, "respawn-pane")) {
                return tmux.execute(request);
            }
            assertTrue(server.cmd(
                            "set-hook",
                            "-g",
                            "after-display-message",
                            "display-message -p -t users '#{E:hook_argument_0}'")
                    .succeeded());
            CommandResult result = tmux.execute(request);
            assertTrue(server.cmd("set-hook", "-gu", "after-display-message").succeeded());
            List<String> rows = new ArrayList<>(result.stdout());
            assertTrue(rows.get(1).startsWith("libtmux-start-"), "the hook printed the row, too");
            if (cut) {
                rows.set(0, rows.getFirst().replaceFirst(",[^,]*,\\.$", ""));
            }
            return new CommandResult(result.exitCode(), rows, result.stderr());
        });
        try (Server started = Server.using(server.config(), hooked)) {
            if (cut) {
                assertThrows(MalformedResponseException.class, () -> started.runProgram(sh("exit 7"), WAIT));
            } else {
                assertEquals(
                        new ProgramExit.Exited(7),
                        started.runProgram(sh("exit 7"), WAIT).exit());
            }
        }
        assertEquals(panes, paneIds(server), "nothing of the program is left");
    }

    /** After {@code runProgram} the caller has nothing else to remove it by. */
    @Test
    void whatCouldNotBeRemovedIsNamed(Server server) {
        TmuxTransport refusing = through((request, tmux) -> {
            boolean fails = names(request, "respawn-pane") && names(request, "absent");
            if (fails || looksForWhatIsLeft(request) || names(request, "kill-pane")) {
                throw new DispatchException.TimedOut("tmux exceeded its deadline", DispatchOutcome.UNKNOWN, null);
            }
            return tmux.execute(request);
        });
        try (Server left = Server.using(server.config(), refusing)) {
            DispatchException.TimedOut start = assertThrows(
                    DispatchException.TimedOut.class,
                    () -> left.startProgram(ProgramSpec.builder("absent").build()));
            String session = server.sessions().stream()
                    .map(Session::name)
                    .filter(name -> name.startsWith("libtmux-program-"))
                    .findFirst()
                    .orElseThrow();
            Program program = left.startProgram(ProgramSpec.builder("cat").build());
            DispatchException.TimedOut close = assertThrows(DispatchException.TimedOut.class, program::close);

            assertEquals("could not remove the program's session " + session, start.getSuppressed()[0].getMessage());
            assertEquals(
                    "could not remove the program's pane " + program.pane().id().value(),
                    close.getSuppressed()[0].getMessage());
        }
    }

    /**
     * From 3.7 a slow tmux cuts a condition short, which makes it false: the program's own, and the
     * one that says whether this is still the same server. Neither says that the pane is gone.
     */
    @ParameterizedTest
    @ValueSource(strings = {"#{==:#{pane_id},", "#{==:#{pid},"})
    void aStepIsSentAgainWhenItsConditionWasCutShort(String test, Server server) throws Exception {
        List<PaneId> before = paneIds(server);
        List<String> cut = new ArrayList<>();
        TmuxTransport slow = new TmuxTransport() {
            private final ProcessTransport delegate = new ProcessTransport();

            @Override
            public CommandResult execute(CommandRequest request) {
                String step = Stream.of("remain-on-exit-format", "respawn-pane", "kill -TERM", "kill-pane")
                        .filter(command -> names(request, command))
                        .findFirst()
                        .orElse("");
                if (step.isEmpty() || cut.contains(step)) {
                    return delegate.execute(request);
                }
                cut.add(step);
                return delegate.execute(reworded(request, word -> word.replace(test, "#{==:,")));
            }

            @Override
            public void close() {
                delegate.close();
            }
        };
        try (Server asked = Server.using(server.config(), slow);
                Program program = asked.startProgram(ProgramSpec.builder("cat").build())) {
            assertInstanceOf(ProgramExit.Signalled.class, program.terminate(WAIT));
        }

        assertEquals(
                List.of("remain-on-exit-format", "respawn-pane", "kill -TERM", "kill-pane"),
                cut,
                "a condition of each step was cut");
        assertEquals(before, paneIds(server), "the program's pane is gone");
    }

    /** The pane is the replacement's once something else has respawned it, running or ended. */
    @Test
    void closingLeavesAPaneThatSomethingElseRespawned(Server server) throws Exception {
        Pane running;
        long replacement;
        try (Program program = server.startProgram(ProgramSpec.builder("cat").build())) {
            program.pane().respawn("sleep", "600");
            running = program.pane();
            replacement = pid(running);
        }
        Pane done;
        try (Program program = server.startProgram(ProgramSpec.builder("cat").build())) {
            program.pane().respawn("sh", "-c", "exit 9");
            assertTrue(Await.until(() -> recorded(program, "9")), "the replacement ended");
            done = program.pane();
        }

        assertEquals("0", running.expand("#{pane_dead}"), "the pane of the running replacement is still there");
        assertFalse(ended(replacement), "the replacement still runs");
        assertEquals("1", done.expand("#{pane_dead}"), "the pane of the ended replacement is still there");
    }

    /** From 3.8 a pane can be respawned with no process at all, and what it shows is then something else's. */
    @Test
    void aPaneRespawnedEmptyIsNoLongerThePrograms(Server server) throws Exception {
        assumeTrue(server.version().atLeast(new TmuxVersion(3, 8, "")), "respawn-pane -E is new in 3.8");
        ProgramExit.Unavailable replaced = new ProgramExit.Unavailable(ProgramExit.Unavailable.Reason.PROCESS_REPLACED);
        Pane emptied;
        try (Program program = server.startProgram(ProgramSpec.builder("cat").build())) {
            emptied = program.pane();
            assertTrue(server.cmd("respawn-pane", "-k", "-E", "-t", emptied.id().value())
                    .succeeded());

            assertEquals(replaced, program.awaitExit(WAIT));
            assertEquals(replaced, program.terminate(WAIT));
            assertThrows(TargetGoneException.class, program::screen);
        }

        assertTrue(paneIds(server).contains(emptied.id()), "the empty pane is still there");
    }

    /**
     * The command the pane was started with tells a replacement that has ended, with no hook to help.
     * Its terminal can have the name of the program's, and does here.
     */
    @Test
    void aReplacementThatHasEndedIsToldByItsCommandAlone(Server server) throws Exception {
        TmuxTransport sameTerminal = through((request, tmux) ->
                tmux.execute(reworded(request, word -> word.replaceAll("#\\{==:#\\{pane_tty\\},[^{}]*\\}", "1"))));
        try (Server asked = Server.using(server.config(), sameTerminal);
                Program program = asked.startProgram(ProgramSpec.builder("cat").build())) {
            String target = program.pane().id().value();
            if (server.version().atLeast(new TmuxVersion(3, 8, ""))) {
                assertTrue(server.cmd("set-hook", "-pu", "-t", target, "pane-created")
                        .succeeded());
            }
            program.pane().respawn("sh", "-c", "exit 9");
            assertTrue(Await.until(() -> recorded(program, "9")), "the replacement ended");

            assertEquals(
                    new ProgramExit.Unavailable(ProgramExit.Unavailable.Reason.PROCESS_REPLACED),
                    program.awaitExit(WAIT));
        }
    }

    /**
     * A hook that runs late, or that something unset, leaves the pane itself to say that it was
     * emptied. From 3.8a its terminal has no name. On 3.8 what is left is the program's own hangup.
     */
    @Test
    void aPaneRespawnedEmptyIsToldWithoutTheHookWhereItsTerminalIsGone(Server server) throws Exception {
        TmuxVersion running = server.version();
        assumeTrue(running.atLeast(new TmuxVersion(3, 8, "")), "respawn-pane -E is new in 3.8");
        ProgramExit told = running.atLeast(new TmuxVersion(3, 8, "a"))
                ? new ProgramExit.Unavailable(ProgramExit.Unavailable.Reason.PROCESS_REPLACED)
                : new ProgramExit.Signalled("1");
        try (Program program = server.startProgram(ProgramSpec.builder("cat").build())) {
            String target = program.pane().id().value();
            assertTrue(
                    server.cmd("set-hook", "-pu", "-t", target, "pane-created").succeeded());
            assertTrue(server.cmd("respawn-pane", "-k", "-E", "-t", target).succeeded());

            assertEquals(told, program.awaitExit(WAIT));
        }
    }

    /**
     * From 3.8 a pane that was respawned can read as the program's again, once the second run has ended
     * on a terminal of the same name. A mark that is set and taken away again stands for it here. The
     * first answer that tells of the replacement decides, whichever step asked.
     */
    @ParameterizedTest
    @ValueSource(strings = {"awaitExit", "terminate", "screen", "close"})
    void aReplacementThatWasToldOnceIsRemembered(String told, Server server) throws Exception {
        ProgramExit.Unavailable replaced = new ProgramExit.Unavailable(ProgramExit.Unavailable.Reason.PROCESS_REPLACED);
        AtomicBoolean marked = new AtomicBoolean();
        TmuxTransport forgetting = through((request, tmux) -> {
            CommandResult answer = tmux.execute(request);
            if (names(request, "#{@libtmux-program-respawned}") && marked.compareAndSet(true, false)) {
                assertTrue(server.cmd("set-option", "-gu", "@libtmux-program-respawned")
                        .succeeded());
            }
            return answer;
        });
        Pane pane;
        try (Server asked = Server.using(server.config(), forgetting);
                Program program = asked.startProgram(ProgramSpec.builder("cat").build())) {
            pane = program.pane();
            assertTrue(server.cmd("set-option", "-g", "@libtmux-program-respawned", "1")
                    .succeeded());
            marked.set(true);

            switch (told) {
                case "awaitExit" -> assertEquals(replaced, program.awaitExit(SHORT_WAIT));
                case "terminate" -> assertEquals(replaced, program.terminate(SHORT_WAIT));
                case "screen" -> assertThrows(TargetGoneException.class, program::screen);
                default -> assertDoesNotThrow(program::close);
            }

            assertFalse(marked.get(), "tmux told of the replacement once");
            assertEquals(replaced, program.awaitExit(SHORT_WAIT));
            assertEquals(replaced, program.terminate(SHORT_WAIT));
            assertThrows(TargetGoneException.class, program::screen);
        }
        assertTrue(paneIds(server).contains(pane.id()), "the pane is left to the replacement");
        assertEquals("0", server.pane(pane.id()).orElseThrow().expand("#{pane_dead}"), "which was not signalled");
    }

    /** What a replacement draws is not the program's, and nothing in the rows would say so. */
    @Test
    void theScreenOfAReplacementIsRefused(Server server) throws Exception {
        try (Program program = server.startProgram(sh("echo from-the-program; exec cat"))) {
            assertTrue(Await.until(() -> program.screen().rows().contains("from-the-program")), "the program drew");

            program.pane().respawn("sh", "-c", "echo from-the-replacement; exec cat");
            assertTrue(Await.shown(program.pane(), "from-the-replacement"), "the replacement drew");

            assertThrows(TargetGoneException.class, program::screen);
        }
    }

    /** The end is read before the screen, and stands when something else takes the pane in between. */
    @Test
    void aRunWhosePaneIsTakenBeforeItsScreenIsReadKeepsItsExit(Server server) throws Exception {
        List<PaneId> before = paneIds(server);
        TmuxTransport taking = new TmuxTransport() {
            private final ProcessTransport delegate = new ProcessTransport();

            @Override
            public CommandResult execute(CommandRequest request) {
                if (request.commands().stream().flatMap(List::stream).anyMatch(word -> word.contains("capture-pane"))) {
                    server.panes().stream()
                            .filter(pane -> !before.contains(pane.id()))
                            .forEach(pane -> {
                                pane.respawn("sh", "-c", "echo from-the-replacement; exec cat");
                                assertTrue(Await.shown(pane, "from-the-replacement"), "the replacement drew");
                            });
                }
                return delegate.execute(request);
            }

            @Override
            public void close() {
                delegate.close();
            }
        };
        try (Server taken = Server.using(server.config(), taking)) {
            assertEquals(
                    new ProgramResult(new ProgramExit.Exited(7), new ProgramScreen(List.of(), false)),
                    taken.runProgram(sh("exit 7"), WAIT));
        }
    }

    /** tmux drops the oldest rows at history-limit, and a caller that counts rows has to be told. */
    @Test
    void rowsThatTmuxDiscardedAreReportedAsMissing(Server server) {
        assertTrue(server.cmd("set-option", "-g", "history-limit", "100").succeeded());

        ProgramScreen lost = numbered(server, 500);
        assertEquals("500", lost.rows().getLast());
        assertTrue(lost.rows().size() < 500, "tmux kept " + lost.rows().size() + " rows");
        assertTrue(lost.truncated(), "rows are missing");

        ProgramScreen whole = numbered(server, 60);
        assertEquals("1", whole.rows().getFirst());
        assertFalse(whole.truncated(), "every row is there");

        ProgramScreen nearly = numbered(server, 120);
        assertEquals("1", nearly.rows().getFirst());
        assertFalse(nearly.truncated(), "every row is there, in a history that is nearly full");
    }

    /** With no history there is nowhere for the mark that a start waits for. */
    @Test
    void aStartDoesNotWaitWhereTmuxKeepsNoHistory(Server server) {
        assertTrue(server.cmd("set-option", "-g", "history-limit", "0").succeeded());
        long started = System.nanoTime();

        try (Program program = server.startProgram(sh("echo drawn; exec cat"))) {
            Duration took = Duration.ofNanos(System.nanoTime() - started);

            assertTrue(took.compareTo(Duration.ofSeconds(5)) < 0, "the start took " + took);
            assertTrue(Await.until(() -> program.screen().rows().contains("drawn")), "the program drew its row");
            assertTrue(program.screen().truncated(), "nothing tells that tmux has dropped none");
        }
    }

    /**
     * What holds the pane before the program is a {@code sh}, which can print on its own: bash does
     * about a locale the host lacks. Here it is glibc's loader, about a library that is not there.
     */
    @Test
    void whatTheShellBeforeTheProgramPrintsIsNotTakenForAMissingRow(Server server) throws Exception {
        String absent = directory.resolve("absent.so").toString();
        ProcessBuilder sh = new ProcessBuilder("/bin/sh", "-c", ":").redirectErrorStream(true);
        sh.environment().put("LD_PRELOAD", absent);
        assumeTrue(sh.start().getInputStream().readAllBytes().length > 0, "the loader prints no such warning");

        try (Program program = server.startProgram(ProgramSpec.builder("sh")
                .args("-c", "echo drawn; exec cat")
                .env("LD_PRELOAD", absent)
                .build())) {
            assertTrue(Await.until(() -> program.screen().rows().contains("drawn")), "the program drew its row");

            assertFalse(program.screen().truncated(), "every row is there");
            assertNotEquals("", program.screen().rows().getFirst(), "a row of its own comes before the program's");
        }
    }

    /**
     * A history that lost rows can become short again, when it is cleared or when a taller or wider
     * terminal takes rows back from it, so its length does not tell.
     */
    @ParameterizedTest
    @ValueSource(strings = {"clear-history", "resize-window -x 200", "resize-window -y 60"})
    void aHistoryThatShrankStillTellsThatRowsAreMissing(String command, Server server) {
        assertTrue(server.cmd("set-option", "-g", "history-limit", "100").succeeded());
        try (Program program = server.startProgram(sh("seq 1 500; exec cat"))) {
            assertTrue(Await.until(() -> program.screen().rows().contains("500")), "the program drew its rows");

            on(program, command);

            ProgramScreen shown = program.screen();
            assertEquals("500", shown.rows().getLast());
            assertNotEquals("1", shown.rows().getFirst());
            assertTrue(shown.truncated(), "rows are missing");
        }
    }

    /** As a shell's {@code clear} does, where the terminal description has the sequence. */
    @Test
    void aHistoryThatTheProgramClearedIsReported(Server server) {
        try (Program program = server.startProgram(sh("seq 1 100; printf '\\033[3J'; echo after; exec cat"))) {
            assertTrue(Await.until(() -> program.screen().rows().contains("after")), "the program drew its rows");

            assertTrue(program.screen().truncated(), "rows are missing");
        }
    }

    /**
     * tmux deletes the rows below the cursor from a window that becomes lower. Nothing in the pane
     * says so, and they do not come back with the height.
     */
    @Test
    void rowsCutByALowerWindowAreReportedAsMissing(Server server) {
        try (Program program = server.startProgram(sh("seq 1 20; printf '\\033[15Aback\\n'; exec cat"))) {
            assertTrue(Await.until(() -> program.screen().rows().contains("back")), "the program moved its cursor up");
            assertEquals("1", program.screen().rows().getFirst());
            assertEquals("20", program.screen().rows().getLast());
            assertFalse(program.screen().truncated(), "every row is there");

            on(program, "resize-window -y 10");
            assertFalse(program.screen().rows().contains("20"), "tmux kept the rows below the cursor");
            assertTrue(program.screen().truncated(), "rows are missing");

            on(program, "resize-window -y 24");
            assertFalse(program.screen().rows().contains("20"), "the rows came back");
            assertTrue(program.screen().truncated(), "rows are missing at the first height too");
        }
    }

    /** The user's own default can be what {@code resize-window} sets on a window. */
    @Test
    void aWindowMadeLowerIsReportedWhereWindowsAreManualByDefault(Server server) {
        assumeTrue(
                server.version().atLeast(new TmuxVersion(3, 7, "")),
                "an older tmux ends when a session is made under that default");
        assertTrue(server.cmd("set-option", "-wg", "window-size", "manual").succeeded());
        try (Program program = server.startProgram(sh("seq 1 20; printf '\\033[15Aback\\n'; exec cat"))) {
            assertTrue(Await.until(() -> program.screen().rows().contains("back")), "the program moved its cursor up");
            assertFalse(program.screen().truncated(), "every row is there");

            on(program, "resize-window -y 10");
            on(program, "resize-window -y 24");

            assertFalse(program.screen().rows().contains("20"), "tmux kept the rows below the cursor");
            assertTrue(program.screen().truncated(), "rows are missing");
        }
    }

    /** A pane that shares a window is lower there, and is as high as before in the next one of its own. */
    @Test
    void rowsCutInAnotherWindowAreReportedAsMissing(Server server) {
        String shared = server.newSession(session -> session.named("shared").running("sleep", "600"))
                .activePane()
                .orElseThrow()
                .id()
                .value();
        try (Program program = server.startProgram(sh("seq 1 20; printf '\\033[15Aback\\n'; exec cat"))) {
            assertTrue(Await.until(() -> program.screen().rows().contains("back")), "the program moved its cursor up");
            assertFalse(program.screen().truncated(), "every row is there");
            String target = program.pane().id().value();

            assertTrue(server.cmd("join-pane", "-d", "-v", "-s", target, "-t", shared)
                    .succeeded());
            program.pane().breakOut("apart");

            assertEquals("24", program.pane().expand("#{pane_height}"));
            assertFalse(program.screen().rows().contains("20"), "tmux kept the rows below the cursor");
            assertTrue(program.screen().truncated(), "rows are missing");
        }
    }

    /** The other session's client can give the window any height, and leaves no sign in this one. */
    @Test
    void aWindowThatAnotherSessionHasTooIsReported(Server server) {
        server.newSession(session -> session.named("other").running("sleep", "600"));
        try (Program program = server.startProgram(sh("echo drawn; exec cat"))) {
            assertTrue(Await.until(() -> program.screen().rows().contains("drawn")), "the program drew its row");
            assertFalse(program.screen().truncated(), "every row is there");

            assertTrue(server.cmd("link-window", "-d", "-s", program.pane().id().value(), "-t", "other:")
                    .succeeded());

            assertEquals(new ProgramScreen(List.of("drawn"), true), program.screen());
        }
    }

    /** A client can give the window any height while it is attached, and the next one another. */
    @Test
    void aScreenThatAClientCanHaveResizedIsReported(Server server) throws Exception {
        try (Program program = server.startProgram(sh("echo drawn; exec cat"))) {
            assertTrue(Await.until(() -> program.screen().rows().contains("drawn")), "the program drew its row");
            assertEquals(new ProgramScreen(List.of("drawn"), false), program.screen());
            try (StoppedClient _ = StoppedClient.attach(server, program.pane().expand("#{session_name}"), true)) {
                assertEquals(new ProgramScreen(List.of("drawn"), true), program.screen());
            }
            assertEquals(new ProgramScreen(List.of("drawn"), true), program.screen());
        }
    }

    /** A capture has the history and the alternate screen, and not what the normal one showed. */
    @Test
    void rowsBehindTheAlternateScreenAreReportedAsMissing(Server server) throws Exception {
        try (Program program =
                server.startProgram(sh("seq 1 60; printf '\\033[?1049hon the alternate screen'; exec cat"))) {
            assertTrue(
                    Await.until(() -> program.screen().rows().contains("on the alternate screen")),
                    "the program switched");

            ProgramScreen shown = program.screen();

            assertEquals("1", shown.rows().getFirst());
            assertFalse(shown.rows().contains("60"), "tmux returned the normal screen's rows as well");
            assertTrue(shown.truncated(), "rows are missing");
        }
    }

    /**
     * tmux runs a user's hook between two commands of one request, and the pane goes on while it waits.
     * These hooks follow each capture, and change the pane themselves: its history is cleared, the
     * program leaves the alternate screen, or something else takes the pane.
     */
    @Test
    void aHistoryClearedWhileItIsReadIsReported(Server server) {
        try (Program program = server.startProgram(sh("seq 1 100; exec cat"))) {
            assertTrue(Await.until(() -> program.screen().rows().contains("100")), "the program drew its rows");
            assertFalse(program.screen().truncated(), "every row is there");
            String target = program.pane().id().value();
            assertTrue(server.cmd("set-hook", "-g", "after-capture-pane", "clear-history -t " + target)
                    .succeeded());

            assertTrue(program.screen().truncated(), "rows were taken away");
        }
    }

    @Test
    void aProgramThatLeavesTheAlternateScreenWhileItIsReadIsReported(Server server) {
        String script = "seq 1 60; printf '\\033[?1049h'; echo behind; read _; printf '\\033[?1049l'; exec cat";
        try (Program program = server.startProgram(sh(script))) {
            assertTrue(Await.until(() -> program.screen().rows().contains("behind")), "the program switched");
            String target = program.pane().id().value();
            String leaves = "send-keys -t " + target + " Enter ; run-shell 'sleep 1'";
            assertTrue(
                    server.cmd("set-hook", "-g", "after-capture-pane", leaves).succeeded());

            ProgramScreen shown = program.screen();

            assertEquals("0", program.pane().expand("#{alternate_on}"), "the program is back by now");
            assertFalse(shown.rows().contains("60"), "the normal screen's rows were read");
            assertTrue(shown.truncated(), "rows are missing");
        }
    }

    @Test
    void aPaneTakenWhileItsScreenIsReadIsRefused(Server server) {
        try (Program program = server.startProgram(sh("echo from-the-program; exec cat"))) {
            assertTrue(Await.until(() -> program.screen().rows().contains("from-the-program")), "the program drew");
            String target = program.pane().id().value();
            String takes = "respawn-pane -k -t " + target
                    + " 'echo from-the-replacement; exec sleep 600' ; run-shell 'sleep 1'";
            assertTrue(server.cmd("set-hook", "-g", "after-capture-pane", takes).succeeded());

            assertThrows(TargetGoneException.class, program::screen);
        }
    }

    /**
     * tmux puts what a hook's job prints into the answer of the command the hook follows, and takes
     * the job's exit status for the client's. Neither says anything about the run.
     */
    @ParameterizedTest
    @CsvSource({
        "after-new-session, run-shell 'exit 1'",
        "after-new-session, run-shell 'echo printed'",
        "after-new-session, kill-session -t =libtmux-no-such-session",
        "after-set-option, run-shell 'exit 1'",
        "after-set-option, run-shell 'echo printed'",
        "after-set-option, kill-session -t =libtmux-no-such-session",
        "after-kill-pane, run-shell 'exit 1'"
    })
    void aUsersHookDoesNotStopARun(String hook, String command, Server server) throws Exception {
        List<PaneId> before = paneIds(server);
        assertTrue(server.cmd("set-hook", "-g", hook, command).succeeded());

        assertEquals(
                new ProgramExit.Exited(7), server.runProgram(sh("exit 7"), WAIT).exit());
        assertEquals(before, paneIds(server), "nothing of the program is left");
    }

    /**
     * A user's {@code after-display-message} hook that prints or fails after a delay must not make
     * {@link Program#awaitExit} reject the reply and spin until the caller's deadline (which would
     * kill the waiting client and crash tmux 3.5 to 3.7c when the job prints or fails).
     */
    @ParameterizedTest
    @CsvSource({
        "false, run-shell 'sleep 0.5; echo saved'",
        "false, run-shell 'sleep 0.5; exit 1'",
        "true, run-shell 'sleep 0.5; echo saved'",
        "true, run-shell 'sleep 0.5; exit 1'"
    })
    void aHookThatPrintsOrFailsAfterDisplayMessageDoesNotBreakWait(boolean gone, String hook, Server server)
            throws Exception {
        server.newSession(session -> session.named("keep").running("sleep", "600"));
        try (Program program = server.startProgram(sh("exit 7"))) {
            String id = program.pane().id().value();
            assertTrue(Await.until(() -> server.cmd("display-message", "-p", "-t", id, "#{pane_dead_status}")
                    .stdout()
                    .equals(List.of("7"))));
            if (gone) {
                assertTrue(server.cmd("kill-pane", "-t", id).succeeded());
            }
            assertTrue(
                    server.cmd("set-hook", "-g", "after-display-message", hook).succeeded());
            try {
                long started = System.nanoTime();
                ProgramExit exit = program.awaitExit(Duration.ofSeconds(15));
                long elapsedMs = Duration.ofNanos(System.nanoTime() - started).toMillis();

                ProgramExit expected = gone
                        ? new ProgramExit.Unavailable(ProgramExit.Unavailable.Reason.PANE_GONE)
                        : new ProgramExit.Exited(7);
                assertEquals(expected, exit);
                assertTrue(elapsedMs < 8_000, "awaitExit spun instead of reading the reply: " + elapsedMs + " ms");
            } finally {
                server.cmd("set-hook", "-gu", "after-display-message");
            }
        }
        assertTrue(server.hasSession("keep"), "the tmux server and user session survived");
    }

    /**
     * The command that prints the program's process runs a user's hook as well, whose job then sets
     * the exit status of the whole start. The program runs, and the start says so. The hook is set
     * for that step alone, because every read of a server needs the same command.
     */
    @ParameterizedTest
    @ValueSource(strings = {"run-shell 'exit 1'", "run-shell 'echo printed'"})
    void aHookOnTheCommandThatNamesTheProcessDoesNotStopAStart(String command, Server server) throws Exception {
        TmuxTransport hooked = new TmuxTransport() {
            private final ProcessTransport delegate = new ProcessTransport();

            @Override
            public CommandResult execute(CommandRequest request) {
                if (request.commands().stream()
                        .flatMap(List::stream)
                        .noneMatch(word -> word.contains("respawn-pane"))) {
                    return delegate.execute(request);
                }
                assertTrue(server.cmd("set-hook", "-g", "after-display-message", command)
                        .succeeded());
                try {
                    return delegate.execute(request);
                } finally {
                    server.cmd("set-hook", "-gu", "after-display-message");
                }
            }

            @Override
            public void close() {
                delegate.close();
            }
        };
        try (Server beside = Server.using(server.config(), hooked);
                Program program = beside.startProgram(sh("exit 7"))) {
            assertEquals(new ProgramExit.Exited(7), program.awaitExit(WAIT));
        }
    }

    /**
     * A job in a user's hook on an event holds the queue in which tmux runs every such hook, and a
     * program can end long before the queue moves on. Its end is still the program's, and closing
     * still removes its pane.
     */
    @ParameterizedTest
    @CsvSource({
        "window-linked, run-shell 'sleep 0.5'",
        "window-linked, run-shell true",
        "window-layout-changed, run-shell 'sleep 0.5'"
    })
    void aUsersHookThatHoldsTmuxsQueueDoesNotChangeTheProgramsEnd(String hook, String command, Server server)
            throws Exception {
        List<PaneId> before = paneIds(server);
        assertTrue(server.cmd("set-hook", "-g", hook, command).succeeded());

        for (int run = 0; run < 5; run++) {
            assertEquals(
                    new ProgramExit.Exited(7),
                    server.runProgram(sh("exit 7"), WAIT).exit());
        }
        assertEquals(before, paneIds(server), "nothing of the programs is left");
    }

    /**
     * A hook that opens a pane or a window beside the program's makes it the session's active one. The
     * program still runs in its own pane, and what the hook opened is there after the program's end.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "split-window -h 'sleep 600'",
                "split-window -h -b 'sleep 600'",
                "split-window -d -h 'sleep 600'",
                "new-window 'sleep 600'"
            })
    void aHookThatOpensAPaneInTheNewSessionKeepsIt(String opens, Server server) throws Exception {
        List<PaneId> before = paneIds(server);
        assertTrue(server.cmd("set-hook", "-g", "after-new-session", opens).succeeded());

        assertEquals(
                new ProgramExit.Exited(7), server.runProgram(sh("exit 7"), WAIT).exit());

        List<Pane> left = server.panes().stream()
                .filter(pane -> !before.contains(pane.id()))
                .toList();
        assertEquals(1, left.size(), "what is left is the hook's pane");
        assertTrue(left.getFirst().expand("#{pane_start_command}").contains("sleep 600"));
        assertEquals("0", left.getFirst().expand("#{pane_dead}"), "the hook's process still runs");
    }

    /** The receiving program writes each argument on a line of a file, so no terminal is in the way. */
    @Test
    void argumentsReachTheProgramAsGiven(Server server) throws Exception {
        // The four before the last are outside ASCII: an accent, three wide characters and a sign, a
        // combining accent, and a character outside the basic plane.
        List<String> given = List.of(
                "two words",
                "$HOME",
                "",
                "ends;",
                "#{pane_id}",
                "it's \"quoted\"",
                "-x",
                "~",
                "h\u00e9llo",
                "\u65e5\u672c\u8a9e \u2713",
                "e\u0301",
                "\ud83d\ude00",
                "last");
        Path received = directory.resolve("received");
        Path receiver = executable("receiver", "out=$1; shift; printf '<%s>\\n' \"$@\" > \"$out\"");
        ProgramSpec spec = ProgramSpec.builder(receiver.toString())
                .args(received.toString())
                .args(given)
                .build();

        ProgramResult result = server.runProgram(spec, WAIT);

        assertEquals(new ProgramExit.Exited(0), result.exit());
        assertEquals(given.stream().map(argument -> "<" + argument + ">").toList(), Files.readAllLines(received));
    }

    /** tmux gives a pane command of one word to the default shell, which would split this path at its space. */
    @Test
    void aLoneExecutableRunsAsAProgramAndNotAsAShellCommand(Server server) throws Exception {
        Path worker = executable("worker task", "printf '%s arguments\\n' \"$#\" > \"$0.ran\"; exit 31");

        ProgramResult result =
                server.runProgram(ProgramSpec.builder(worker.toString()).build(), WAIT);

        assertEquals(new ProgramExit.Exited(31), result.exit());
        assertEquals(List.of("0 arguments"), Files.readAllLines(directory.resolve("worker task.ran")));
    }

    /** {@code env} would take a name with an equals sign for one more variable. */
    @Test
    void anExecutableWhoseNameHoldsAnEqualsSignRuns(Server server) throws Exception {
        Path worker = executable("worker=task", "exit 31");

        ProgramResult result =
                server.runProgram(ProgramSpec.builder(worker.toString()).build(), WAIT);

        assertEquals(new ProgramExit.Exited(31), result.exit());
    }

    /** tmux's own child exits 1 when it cannot run a program; the status here says which step failed. */
    @Test
    void aProgramThatCannotStartEndsWithAStatusOfItsOwn(Server server) throws Exception {
        ProgramResult missing =
                server.runProgram(ProgramSpec.builder("no-such-program-here").build(), WAIT);
        ProgramResult nowhere = server.runProgram(
                ProgramSpec.builder("true").in(directory.resolve("absent")).build(), WAIT);

        assertEquals(new ProgramExit.Exited(127), missing.exit());
        assertEquals(new ProgramExit.Exited(125), nowhere.exit());
    }

    /** The receipt is written under a relative name, so where it lands is the directory the program had. */
    @Test
    void theProgramStartsInItsDirectoryWithItsEnvironment(Server server) throws Exception {
        ProgramSpec spec = ProgramSpec.builder("sh")
                .args("-c", "printf '%s\\n' \"$RECEIPT\" > receipt")
                .in(directory)
                .env("RECEIPT", "kept $as given")
                .build();

        ProgramResult result = server.runProgram(spec, WAIT);

        assertEquals(new ProgramExit.Exited(0), result.exit());
        assertEquals(List.of("kept $as given"), Files.readAllLines(directory.resolve("receipt")));
    }

    /**
     * The environment is the one tmux gives a new pane: the server's, with the program's own variables
     * set over it and tmux's beside them.
     */
    @Test
    void theProgramIsGivenTheServersEnvironmentWithItsOwnVariablesOverIt(Server server) throws Exception {
        Path receipt = directory.resolve("environment");
        assertTrue(server.cmd("set-environment", "-g", "FROM_SERVER", "server").succeeded());
        assertTrue(server.cmd("set-environment", "-g", "FROM_BOTH", "server").succeeded());
        ProgramSpec spec = ProgramSpec.builder("sh")
                .args(
                        "-c",
                        "printf '%s\\n' \"$FROM_SERVER\" \"$FROM_BOTH\" \"${TMUX_PANE:+set}\" > \"$1\"",
                        "sh",
                        receipt.toString())
                .env("FROM_BOTH", "program")
                .build();

        ProgramResult result = server.runProgram(spec, WAIT);

        assertEquals(new ProgramExit.Exited(0), result.exit());
        assertEquals(List.of("server", "program", "set"), Files.readAllLines(receipt));
    }

    /**
     * A shell can drop a variable whose name it does not allow, and sets some others itself, as tmux
     * does. The program is {@code awk}, which reads its environment without a shell.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void variablesArriveWhateverTheirNames(boolean inDirectory, Server server) throws Exception {
        Path receipt = directory.resolve("variables");
        assertTrue(server.cmd("set-environment", "-g", "from.server", "server").succeeded());
        Map<String, String> given = new LinkedHashMap<>();
        given.put("spring.profiles.active", "prod");
        given.put("with-dash", "two words");
        given.put("1ST", "$as given");
        given.put("IFS", ":");
        given.put("OPTIND", "7");
        given.put("PPID", "none");
        given.put("TERM", "dumb");
        given.put("SHELL", "/own/shell");
        given.put("TMUX", "own");
        given.put("TMUX_PANE", "own pane");
        List<String> names = new ArrayList<>(given.keySet());
        List<String> expected = new ArrayList<>(given.values());
        if (!inDirectory) {
            names.add("from.server");
            expected.add("server");
        }
        ProgramSpec.Builder spec = ProgramSpec.builder("awk")
                .args("BEGIN { for (i = 2; i < ARGC; i++) print ENVIRON[ARGV[i]] > ARGV[1] }", receipt.toString())
                .args(names)
                .environment(given);

        ProgramResult result =
                server.runProgram(inDirectory ? spec.in(directory).build() : spec.build(), WAIT);

        assertEquals(new ProgramExit.Exited(0), result.exit());
        assertEquals(expected, Files.readAllLines(receipt));
    }

    /** tmux puts the PATH of its own client over the one the session was given. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aPathSetForTheProgramFindsItAndReachesIt(boolean inDirectory, Server server) throws Exception {
        Path bin = Files.createDirectory(directory.resolve("own bin"));
        Files.createSymbolicLink(bin.resolve("own-program"), Path.of("/bin/sh"));
        String path = bin + ":/usr/bin:/bin";
        Path receipt = directory.resolve("receipt");
        ProgramSpec.Builder spec = ProgramSpec.builder("own-program")
                .args("-c", "printf '%s\\n' \"$PATH\" > \"$1\"", "sh", receipt.toString())
                .env("PATH", path);

        ProgramResult result =
                server.runProgram(inDirectory ? spec.in(directory).build() : spec.build(), WAIT);

        assertEquals(new ProgramExit.Exited(0), result.exit());
        assertEquals(List.of(path), Files.readAllLines(receipt));
    }

    /** Each program stays up after its fifty lines, so they are on the screen before it is read. */
    @Test
    void theScreenKeepsItsNewestRowsWithinBothBounds(Server server) {
        ProgramScreen whole = shown(server, fiftyLines().build());

        assertEquals(50, whole.rows().size());
        assertFalse(whole.truncated());
        assertEquals(
                new ProgramScreen(List.of("46", "47", "48", "49", "50"), true),
                shown(server, fiftyLines().screenRows(5).build()));
        assertEquals(
                new ProgramScreen(List.of("49", "50"), true),
                shown(server, fiftyLines().screenBytes(6).build()));
    }

    /** Every terminal and Unicode row documented on {@link ProgramScreen}, verified on real tmux. */
    @Test
    void screenReadsUnicodeAndTerminalSequencesAsDocumented(Server server) {
        String script = "printf 'cjk:\\346\\227\\245\\346\\234\\254\\350\\252\\236\\n'"
                + "; printf 'comb:e\\314\\201\\n'"
                + "; printf 'sgr:\\033[31mred\\033[0m\\n'"
                + "; printf 'bad:\\377end\\n'"
                + "; printf 'older\\rnew\\n'"
                + "; printf 'osc:\\033]2;title\\007ok\\n'"
                + "; printf 'dcs:\\033P1;2\\033\\\\ok\\n'"
                + "; printf 'emo:\\360\\237\\230\\200\\n'"
                + "; printf 'done\\n'"
                + "; exec cat";
        try (Program program = server.startProgram(sh(script))) {
            assertTrue(Await.until(() -> program.screen().rows().contains("done")), "all rows arrived");
            String expectedBad = server.version().atLeast(new TmuxVersion(3, 6, "")) ? "bad:\uFFFDend" : "bad:end";
            List<String> expected = List.of(
                    "cjk:\u65e5\u672c\u8a9e",
                    "comb:e\u0301",
                    "sgr:red",
                    expectedBad,
                    "newer",
                    "osc:ok",
                    "dcs:ok",
                    "emo:\ud83d\ude00",
                    "done");
            assertEquals(new ProgramScreen(expected, false), program.screen());
        }
        // Real-tmux UTF-8 whole-row byte bound: "雪雪\n" is 7 UTF-8 bytes, so 6 drops it whole.
        ProgramSpec narrow = ProgramSpec.builder("/bin/sh")
                .args("-c", "printf '\\351\\233\\252\\351\\233\\252\\n'; exec cat")
                .screenBytes(6)
                .build();
        try (Program program = server.startProgram(narrow)) {
            assertTrue(Await.until(() -> program.screen().truncated()), "row exceeded 6 UTF-8 bytes");
            assertEquals(new ProgramScreen(List.of(), true), program.screen());
        }
    }

    /** The program stays until a second reader has seen its line on a screen, and only then exits. */
    @Test
    void aRunReturnsTheScreenAsItWasWhenTheProgramEnded(Server server) throws Exception {
        Path seen = directory.resolve("seen");
        ProgramSpec spec = ProgramSpec.builder("sh")
                .args("-c", "echo drawn; until [ -e \"$1\" ]; do sleep 0.1; done; exit 4", "sh", seen.toString())
                .build();
        CompletableFuture<Boolean> drawn = CompletableFuture.supplyAsync(() -> {
            boolean onAScreen = Await.until(() ->
                    server.panes().stream().anyMatch(pane -> pane.capture().contains("drawn")));
            try {
                Files.createFile(seen);
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
            return onAScreen;
        });

        ProgramResult result = server.runProgram(spec, WAIT);

        assertTrue(drawn.get(), "the line was on the program's screen while it ran");
        assertEquals(new ProgramResult(new ProgramExit.Exited(4), new ProgramScreen(List.of("drawn"), false)), result);
    }

    /**
     * Before 3.7 tmux looks for a program's unread output only when the pane is piped, so the pane is
     * piped there and nowhere else.
     */
    @Test
    void theProgramsPaneIsPipedOnlyWhereTmuxNeedsThePipe(Server server) {
        boolean looksAtEveryPane = server.version().atLeast(new TmuxVersion(3, 7, ""));
        try (Program program = server.startProgram(ProgramSpec.builder("cat").build())) {
            assertEquals(looksAtEveryPane ? "0" : "1", program.pane().expand("#{pane_pipe}"));
        }
    }

    @Test
    void aWaitThatTimesOutLeavesTheProgramRunningAndTerminateEndsIt(Server server) throws Exception {
        try (Program program = server.startProgram(ProgramSpec.builder("cat").build())) {
            assertEquals(new ProgramExit.TimedOut(), program.awaitExit(Duration.ofMillis(300)));
            program.pane().sendLine("still here");
            assertTrue(
                    Await.until(() -> program.screen().rows().contains("still here")), "the program echoed its input");

            ProgramExit ended = program.terminate(WAIT);

            assertEquals(
                    OptionalInt.of(15),
                    assertInstanceOf(ProgramExit.Signalled.class, ended).number());
            assertEquals(ended, program.terminate(WAIT), "a program that has ended is reported, not signalled again");
        }
    }

    /**
     * tmux keeps a pane open while bytes wait in its terminal, and a child that goes on writing sees
     * to that. The child ends when the close takes its terminal away.
     */
    @Test
    void aProgramThatLeftAChildWritingIsReportedWithItsOwnExit(Server server) throws Exception {
        String child = "(trap '' HUP; while echo child; do :; done) 2>/dev/null &";
        try (Program program = server.startProgram(sh(child + " sleep 0.2; exit 7"))) {
            assertEquals(new ProgramExit.Exited(7), program.awaitExit(WAIT));
            assertEquals(new ProgramExit.Exited(7), program.terminate(WAIT));
        }
    }

    /**
     * A program can close its terminal and go on. Before 3.7 tmux calls its pane dead at once, with
     * no exit status. From 3.7 the pane stays alive until the program exits, and 3.8 names no process
     * for it meanwhile. On every release the status the program ends with is the program's, and
     * {@code terminate} still reaches it.
     */
    @Test
    void aProgramThatClosedItsTerminalIsFollowedToItsEnd(Server server) throws Exception {
        Path go = directory.resolve("go");
        String closed = "trap '' HUP; exec </dev/null >/dev/null 2>&1; ";
        boolean deadAtOnce = !server.version().atLeast(new TmuxVersion(3, 7, ""));
        ProgramExit meanwhile = deadAtOnce
                ? new ProgramExit.Unavailable(ProgramExit.Unavailable.Reason.STATUS_MISSING)
                : new ProgramExit.TimedOut();
        // It ignores the hangup that closing sends, so it gives up by itself if nothing lets it go.
        String untilLetGo = "n=0; until [ -e \"$1\" ]; do n=$((n + 1)); [ \"$n\" -le 1200 ] || exit 4; sleep 0.1; done";
        ProgramSpec leaves = ProgramSpec.builder("sh")
                .args("-c", closed + untilLetGo + "; exit 3", "sh", go.toString())
                .build();
        try (Program program = server.startProgram(leaves)) {
            assertTrue(Await.until(() -> terminalClosed(program)), "the program closed its terminal");
            assertEquals(meanwhile, program.awaitExit(deadAtOnce ? WAIT : SHORT_WAIT));

            Files.createFile(go);

            assertTrue(
                    Await.until(() -> new ProgramExit.Exited(3).equals(look(program))),
                    "the program's own exit status was reported");
        }
        try (Program program = server.startProgram(sh(closed + "exec sleep 120"))) {
            assertTrue(Await.until(() -> terminalClosed(program)), "the program closed its terminal");
            assertEquals(meanwhile, program.awaitExit(deadAtOnce ? WAIT : SHORT_WAIT));

            assertEquals(
                    OptionalInt.of(15),
                    assertInstanceOf(ProgramExit.Signalled.class, program.terminate(WAIT))
                            .number());
        }
    }

    /**
     * On 3.8 a pane can name no process and have no status although its program was collected long
     * ago, and the program's number can be another process's by then. Here the start is told the
     * number of a process that tmux did not start, which stands in for that.
     */
    @Test
    void aProcessThatTmuxDidNotStartIsNotSignalled(Server server) throws Exception {
        assumeTrue(server.version().atLeast(new TmuxVersion(3, 8, "")), "before 3.8 a pane always names its process");
        Process stranger = new ProcessBuilder("sleep", "600").start();
        TmuxTransport mistaken = new TmuxTransport() {
            private final ProcessTransport delegate = new ProcessTransport();

            @Override
            public CommandResult execute(CommandRequest request) {
                CommandResult result = delegate.execute(request);
                List<String> told = result.stdout().stream()
                        .map(line -> line.replaceFirst(
                                "^(libtmux-start-[0-9a-f-]{36},%[0-9]+),[0-9]+,", "$1," + stranger.pid() + ","))
                        .toList();
                return new CommandResult(result.exitCode(), told, result.stderr());
            }

            @Override
            public void close() {
                delegate.close();
            }
        };
        try (Server told = Server.using(server.config(), mistaken);
                Program program = told.startProgram(sh("trap '' HUP; exec sleep 5 </dev/null >/dev/null 2>&1"))) {
            assertTrue(Await.until(() -> terminalClosed(program)), "the program closed its terminal");

            assertEquals(new ProgramExit.TimedOut(), program.terminate(SHORT_WAIT));

            assertFalse(stranger.waitFor(1, TimeUnit.SECONDS), "the other process still runs");
        } finally {
            stranger.destroyForcibly();
        }
    }

    /**
     * A program that closes its terminal and stays is, before 3.7, a dead pane with no exit status,
     * which is what has a tmux before 3.6 run a job to collect an exit it missed. tmux 3.5 runs a job
     * through the session's {@code default-shell}, so there a shell that counts its runs sees each
     * job. Every other release runs it through {@code /bin/sh}, where nothing counts.
     */
    @Test
    void theJobThatCollectsAMissedExitIsSentOnceForAProgram(Server server) throws Exception {
        Path runs = directory.resolve("runs");
        Path counting = executable("counting-shell", "echo run >> \"" + runs + "\"\nexec /bin/sh \"$@\"");
        TmuxVersion running = server.version();
        boolean deadAtOnce = !running.atLeast(new TmuxVersion(3, 7, ""));
        boolean counted = running.sameRelease(new TmuxVersion(3, 5, ""));
        ProgramExit looked = deadAtOnce
                ? new ProgramExit.Unavailable(ProgramExit.Unavailable.Reason.STATUS_MISSING)
                : new ProgramExit.TimedOut();
        try (Program program = server.startProgram(sh("trap '' HUP; exec sleep 120 </dev/null >/dev/null 2>&1"))) {
            String session = program.pane().expand("#{session_id}");
            assertTrue(server.cmd("set-option", "-t", session, "default-shell", counting.toString())
                    .succeeded());
            assertTrue(Await.until(() -> terminalClosed(program)), "the program closed its terminal");

            for (int look = 0; look < 3; look++) {
                assertEquals(looked, program.awaitExit(deadAtOnce ? WAIT : SHORT_WAIT));
            }
            ProgramExit ended = program.terminate(WAIT);

            assertEquals(
                    OptionalInt.of(15),
                    assertInstanceOf(ProgramExit.Signalled.class, ended).number());
            // The job that collects the exit, and the one that carried the signal.
            int jobs = counted ? 2 : 0;
            assertTrue(Await.until(() -> lines(runs) >= jobs), "the jobs ran");
            assertEquals(jobs, lines(runs));
        }
    }

    /**
     * An interrupt reaches a run wherever it is, and the transport reports it as a failure of the
     * command it was sending. The caller is told what it was each time, and nothing is left.
     */
    @ParameterizedTest
    @ValueSource(strings = {"new-session", "respawn-pane", "pane_dead_status", "capture-pane"})
    void aRunThatIsInterruptedSaysSo(String step, Server server) {
        List<PaneId> before = paneIds(server);
        AtomicBoolean interrupted = new AtomicBoolean();
        TmuxTransport interrupting = through((request, tmux) -> {
            if (names(request, step) && interrupted.compareAndSet(false, true)) {
                Thread.currentThread().interrupt();
            }
            return tmux.execute(request);
        });
        try (Server run = Server.using(server.config(), interrupting)) {
            InterruptedException stopped =
                    assertThrows(InterruptedException.class, () -> run.runProgram(sh("exit 7"), WAIT));

            assertInstanceOf(DispatchException.Failed.class, stopped.getCause());
            assertFalse(Thread.interrupted(), "the exception carries the interrupt");
        }
        assertEquals(before, paneIds(server), "nothing of the program is left");
    }

    @Test
    void aTerminationThatIsInterruptedSaysSoAndLeavesTheProgram(Server server) throws Exception {
        AtomicBoolean interrupted = new AtomicBoolean();
        TmuxTransport interrupting = through((request, tmux) -> {
            if (names(request, "kill -TERM") && interrupted.compareAndSet(false, true)) {
                Thread.currentThread().interrupt();
            }
            return tmux.execute(request);
        });
        try (Server asked = Server.using(server.config(), interrupting);
                Program program = asked.startProgram(ProgramSpec.builder("cat").build())) {
            assertThrows(InterruptedException.class, () -> program.terminate(WAIT));

            assertFalse(Thread.interrupted(), "the exception carries the interrupt");
            assertEquals(new ProgramExit.TimedOut(), program.awaitExit(Duration.ZERO));
        }
    }

    /** Something else respawning the pane starts a process whose end is not the program's. */
    @Test
    void anotherProcessInThePaneIsNotReportedAsTheProgram(Server server) throws Exception {
        try (Program program = server.startProgram(ProgramSpec.builder("cat").build())) {
            program.pane().respawn("sleep", "600");

            assertEquals(
                    new ProgramExit.Unavailable(ProgramExit.Unavailable.Reason.PROCESS_REPLACED),
                    program.awaitExit(WAIT));
            assertEquals(
                    new ProgramExit.Unavailable(ProgramExit.Unavailable.Reason.PROCESS_REPLACED),
                    program.terminate(WAIT),
                    "the other process is not signalled");
            assertEquals("0", program.pane().expand("#{pane_dead}"));
        }
    }

    /**
     * From 3.8 tmux names no process for a pane whose process has ended, so there the pane itself
     * records which process each spawn started, and the replacement's exit status is not taken for
     * the program's.
     */
    @Test
    void aReplacementThatHasEndedIsNotReportedAsTheProgram(Server server) throws Exception {
        ProgramExit.Unavailable replaced = new ProgramExit.Unavailable(ProgramExit.Unavailable.Reason.PROCESS_REPLACED);
        try (Program program = server.startProgram(ProgramSpec.builder("cat").build())) {
            program.pane().respawn("sh", "-c", "exit 9");
            assertTrue(Await.until(() -> recorded(program, "9")), "the replacement ended");

            assertEquals(replaced, program.awaitExit(WAIT));
            assertEquals(replaced, program.terminate(WAIT));
        }
    }

    /**
     * A respawn that names no command runs the pane's own command again, so the pane's command says
     * nothing about whose process ended. Each run of this program exits with one more than the last.
     */
    @Test
    void aSecondRunThatSomethingElseStartedIsNotReportedAsTheProgram(Server server) throws Exception {
        Path runs = directory.resolve("runs");
        ProgramSpec counting = ProgramSpec.builder("sh")
                .args("-c", "echo run >> \"$1\"; exit $(($(wc -l < \"$1\")))", "sh", runs.toString())
                .build();
        try (Program program = server.startProgram(counting)) {
            assertEquals(new ProgramExit.Exited(1), program.awaitExit(WAIT));

            program.pane().respawn();
            assertTrue(Await.until(() -> recorded(program, "2")), "the second run ended");

            assertEquals(
                    new ProgramExit.Unavailable(ProgramExit.Unavailable.Reason.PROCESS_REPLACED),
                    program.awaitExit(WAIT));
        }
    }

    /**
     * From 3.8 tmux runs no pane-created hook for a respawn that another hook does. The first run holds
     * its terminal open here, so that the second cannot be given one of the same name.
     */
    @Test
    void aSecondRunThatAUsersHookStartedIsNotReportedAsTheProgram(Server server) throws Exception {
        Path runs = directory.resolve("runs");
        ProgramSpec counting = ProgramSpec.builder("sh")
                .args(
                        "-c",
                        "echo run >> \"$1\"; [ $(wc -l < \"$1\") -eq 1 ] || exit 42; trap '' HUP; echo first; sleep 20",
                        "sh",
                        runs.toString())
                .build();
        PaneId pane;
        try (Program program = server.startProgram(counting)) {
            assertTrue(Await.until(() -> program.screen().rows().contains("first")), "the first run is there");
            pane = program.pane().id();
            String target = pane.value();
            assertTrue(server.cmd("set-hook", "-g", "window-renamed", "respawn-pane -k -t " + target)
                    .succeeded());
            assertTrue(server.cmd("rename-window", "-t", target, "renamed").succeeded());
            assertTrue(Await.until(() -> recorded(program, "42")), "the second run ended");

            assertEquals(
                    new ProgramExit.Unavailable(ProgramExit.Unavailable.Reason.PROCESS_REPLACED),
                    program.awaitExit(WAIT));
            assertThrows(TargetGoneException.class, program::screen);
        }
        assertTrue(paneIds(server).contains(pane), "the second run's pane is left to it");
    }

    /**
     * While a terminal has output that tmux has not read, tmux does not call the pane dead. It knows
     * the exit all the same, and the rows are marked as possibly incomplete.
     */
    @Test
    void aChildThatNeverStopsWritingDoesNotHoldTheExitBack(Server server) throws Exception {
        long started = System.nanoTime();

        ProgramResult result =
                server.runProgram(sh("timeout -s KILL 8 yes bg & sleep 0.3; exit 7"), Duration.ofSeconds(5));

        assertEquals(new ProgramExit.Exited(7), result.exit());
        assertTrue(result.screen().truncated(), "tmux has dropped rows by then");
        assertTrue(System.nanoTime() - started < Duration.ofSeconds(5).toNanos(), "told before the child ended");
    }

    /**
     * A command of the user's that the pane is piped to, and that reads late, is given everything before
     * the program is removed, whether a hook opened the pipe with the session or a client did later.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aPipeOfTheUsersIsReadToItsEndBeforeTheProgramIsRemoved(boolean byHook, Server server) throws Exception {
        Path log = directory.resolve("log");
        Path go = directory.resolve("go");
        Path read = directory.resolve("read");
        String reader = "i=0; while [ ! -e " + read + " ] && [ $i -lt 1200 ]; do i=$((i+1)); sleep 0.05; done;"
                + " exec cat > " + log;
        if (byHook) {
            assertTrue(server.cmd("set-hook", "-g", "after-new-session", "pipe-pane '" + reader + "'")
                    .succeeded());
        }
        // More than the system keeps for a reader that is not there yet.
        ProgramSpec spec = sh("while [ ! -e " + go + " ]; do sleep 0.05; done; seq 1 100000; exit 7");

        try (Program program = server.startProgram(spec)) {
            Pane pane = program.pane();
            if (!byHook) {
                assertTrue(
                        server.cmd("pipe-pane", "-t", pane.id().value(), reader).succeeded());
            }
            Files.createFile(go);
            CompletableFuture<Void> reads = CompletableFuture.runAsync(() -> {
                Await.until(() -> pane.expand("#{pane_dead_status}").equals("7"));
                try {
                    // Longer than the wait gives a program whose pane is piped to nothing.
                    TimeUnit.SECONDS.sleep(2);
                    Files.createFile(read);
                } catch (IOException | InterruptedException failure) {
                    throw new IllegalStateException(failure);
                }
            });

            assertEquals(new ProgramExit.Exited(7), program.awaitExit(WAIT));
            assertDoesNotThrow(program::close);
            reads.get(20, TimeUnit.SECONDS);
        }

        Await.until(() -> lastLine(log).equals("100000"));
        assertEquals("100000", lastLine(log), "the log is whole");
    }

    @Test
    void aPaneClosedUnderTheProgramIsReportedAsGone(Server server) throws Exception {
        try (Program program = server.startProgram(ProgramSpec.builder("cat").build())) {
            program.pane().kill();

            assertEquals(
                    new ProgramExit.Unavailable(ProgramExit.Unavailable.Reason.PANE_GONE), program.awaitExit(WAIT));
        }
    }

    /** Also when another server answers in its place, which refuses what is meant for the first. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aServerThatIsGoneIsReportedAsSuch(boolean replaced, Server server) throws Exception {
        ProgramExit.Unavailable gone = new ProgramExit.Unavailable(ProgramExit.Unavailable.Reason.SERVER_GONE);
        try (Program program = server.startProgram(ProgramSpec.builder("cat").build())) {
            server.killServer();
            if (replaced) {
                server.newSession("replacement");
            }

            assertEquals(gone, program.terminate(WAIT));
            assertEquals(gone, program.awaitExit(WAIT));
        }
        assertEquals(replaced, server.isAlive(), "closing leaves the other server alone");
    }

    /**
     * With a client attached, tmux reads an {@code if-shell} or {@code run-shell} whose target is
     * gone against that client's pane, so a program whose pane is gone must not take that pane for
     * its own, signal what runs there, read its screen or remove its session.
     */
    @Test
    void aGonePaneIsNotMistakenForTheAttachedClientsPane(Server server) throws Exception {
        Session watched = server.newSession(session -> session.named("watched").running("sleep", "600"));
        Pane bystander = watched.activePane().orElseThrow();
        String before = bystander.expand("#{pane_id},#{pane_pid},#{pane_dead}");
        try (StoppedClient _ = StoppedClient.attach(server, "watched", true)) {
            try (Program program =
                    server.startProgram(ProgramSpec.builder("cat").build())) {
                program.pane().kill();

                ProgramExit.Unavailable gone = new ProgramExit.Unavailable(ProgramExit.Unavailable.Reason.PANE_GONE);
                assertEquals(gone, program.terminate(WAIT));
                assertEquals(gone, program.awaitExit(WAIT));
                assertThrows(LibTmuxException.class, program::screen);
            }
            assertEquals(before, bystander.expand("#{pane_id},#{pane_pid},#{pane_dead}"));
        }
    }

    /** A transport that hands each request to {@code step}, with the real transport to pass it on to. */
    private static TmuxTransport through(BiFunction<CommandRequest, TmuxTransport, CommandResult> step) {
        ProcessTransport tmux = new ProcessTransport();
        return new TmuxTransport() {
            @Override
            public CommandResult execute(CommandRequest request) {
                return step.apply(request, tmux);
            }

            @Override
            public void close() {
                tmux.close();
            }
        };
    }

    /** The request with each word of its commands changed. */
    private static CommandRequest reworded(CommandRequest request, UnaryOperator<String> change) {
        return new CommandRequest(
                request.endpoint(),
                request.commands().stream()
                        .map(argv -> argv.stream().map(change).toList())
                        .toList(),
                request.timeout(),
                request.input(),
                request.discardStdout());
    }

    /** Whether the request has that command in it, which can be inside the text of a guard. */
    private static boolean names(CommandRequest request, String command) {
        return request.commands().stream().flatMap(List::stream).anyMatch(word -> word.contains(command));
    }

    /** Whether the request is the one a failed start sends to find the pane it may have made. */
    private static boolean looksForWhatIsLeft(CommandRequest request) {
        return names(request, "list-panes") && names(request, "#{m:/usr/bin/env -u libtmux-start-");
    }

    /** Runs a tmux command of words without spaces on the program's pane. */
    private static void on(Program program, String command) {
        List<String> argv = new ArrayList<>(List.of(command.split(" ")));
        argv.addAll(1, List.of("-t", program.pane().id().value()));
        assertTrue(program.pane().server().cmd(argv).succeeded(), command);
    }

    private static ProgramSpec sh(String script) {
        return ProgramSpec.builder("sh").args("-c", script).build();
    }

    private static ProgramSpec.Builder fiftyLines() {
        return ProgramSpec.builder("sh").args("-c", "i=1; while [ $i -le 50 ]; do echo $i; i=$((i+1)); done; exec cat");
    }

    /** The screen of a program once its last line is on it, read while the program still runs. */
    private static ProgramScreen shown(Server server, ProgramSpec spec) {
        try (Program program = server.startProgram(spec)) {
            assertTrue(Await.until(() -> program.screen().rows().contains("50")), "the program drew its lines");
            return program.screen();
        }
    }

    /** What a program that numbers its rows and stays has drawn, with a bound above all of them. */
    private static ProgramScreen numbered(Server server, int rows) {
        ProgramSpec spec = ProgramSpec.builder("sh")
                .args("-c", "seq 1 \"$1\"; exec cat", "sh", Integer.toString(rows))
                .screenRows(1000)
                .build();
        try (Program program = server.startProgram(spec)) {
            assertTrue(
                    Await.until(() -> program.screen().rows().contains(Integer.toString(rows))),
                    "the program drew its rows");
            return program.screen();
        }
    }

    private Path executable(String name, String script) throws Exception {
        Path file = directory.resolve(name);
        Files.writeString(file, "#!/bin/sh\n" + script + "\n");
        assertTrue(file.toFile().setExecutable(true));
        return file;
    }

    /**
     * Whether tmux has seen the program's terminal close: the pane is dead before 3.7, and names no
     * process on 3.8. In between nothing shows it, and the pane reads the same before and after.
     */
    private static boolean terminalClosed(Program program) {
        TmuxVersion running = program.pane().server().version();
        if (!running.atLeast(new TmuxVersion(3, 7, ""))) {
            return program.pane().expand("#{pane_dead}").equals("1");
        }
        return !running.atLeast(new TmuxVersion(3, 8, ""))
                || program.pane().expand("#{pane_pid}").isEmpty();
    }

    private static ProgramExit look(Program program) {
        try {
            return program.awaitExit(SHORT_WAIT);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    /**
     * Whether tmux has recorded that exit status for the pane. A tmux before 3.6 that was built with
     * utempter can miss an exit until another child of its ends, so a dead pane with no status has it
     * run one.
     */
    private static boolean recorded(Program program, String status) {
        Pane pane = program.pane();
        String state = pane.expand("#{pane_dead},#{pane_dead_status}");
        if (state.equals("1,")) {
            pane.server().cmd("run-shell", "-b", "/bin/sh -c :");
        }
        return state.equals("1," + status);
    }

    private static long pid(Pane pane) {
        return Long.parseLong(pane.expand("#{pane_pid}"));
    }

    /** The suite and its tmux share a host, so a program's process can be looked up here. */
    private static boolean ended(long pid) {
        return !ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
    }

    private static int lines(Path file) {
        try {
            return Files.exists(file) ? Files.readAllLines(file).size() : 0;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static String lastLine(Path file) {
        try {
            List<String> read = Files.exists(file) ? Files.readAllLines(file) : List.of();
            return read.isEmpty() ? "" : read.getLast().strip();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static List<PaneId> paneIds(Server server) {
        return server.panes().stream().map(Pane::id).toList();
    }
}
