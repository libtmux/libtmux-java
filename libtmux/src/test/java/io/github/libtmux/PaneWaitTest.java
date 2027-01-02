package io.github.libtmux;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.libtmux.exception.DispatchException;
import io.github.libtmux.exception.MalformedResponseException;
import io.github.libtmux.exception.UnsupportedFeatureException;
import io.github.libtmux.format.RowFormat;
import io.github.libtmux.transport.CommandRequest;
import io.github.libtmux.transport.CommandResult;
import io.github.libtmux.transport.DispatchOutcome;
import io.github.libtmux.transport.TmuxTransport;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * What a pane wait promises about time, pinned where tmux's timing can be chosen.
 *
 * <p>Against a real tmux a read takes milliseconds, so a wait that ignored its own deadline during a
 * read, or read once more after it, would pass every real-tmux case. These make the read slow, or
 * the text late, on purpose.
 */
final class PaneWaitTest {

    private static final String SEP = RowFormat.of("x").separator();

    /**
     * The defect this pins: a read ran on the server's default deadline, so a 100 ms wait over a
     * slow read took as long as the read did.
     */
    @Test
    void aSlowReadCannotStretchAShortWaitToTheServerDefault() throws InterruptedException {
        SlowTmux tmux = new SlowTmux();
        try (Server server = tmux.server()) {
            Pane pane = server.panes().get(0);
            tmux.captureTakes = Duration.ofSeconds(5);

            long started = System.nanoTime();
            TextOutcome reason = pane.awaitText("listening", Duration.ofMillis(100));
            Duration took = Duration.ofNanos(System.nanoTime() - started);

            assertEquals(TextOutcome.TIMED_OUT, reason);
            assertTrue(took.compareTo(Duration.ofSeconds(2)) < 0, "a 100 ms wait took " + took);
        }
    }

    /**
     * No read starts once the deadline has passed.
     *
     * <p>Uses a fake monotonic clock where the text lands 5 ms after a 120 ms deadline and the final
     * sleep overshoots to that exact instant. Removing the post-sleep deadline check starts a fourth
     * read and reports {@link PaneWait.Ended#SIGNALLED} instead of {@link PaneWait.Ended#TIMED_OUT}.
     */
    @Test
    void textThatAppearsAfterTheDeadlineIsNotReported() throws InterruptedException {
        Duration timeout = Duration.ofMillis(120);
        long arrivesAt = timeout.plusMillis(5).toNanos();
        AtomicLong clock = new AtomicLong();
        AtomicLong lastReadAt = new AtomicLong(Long.MIN_VALUE);
        SlowTmux tmux = new SlowTmux();
        try (Server server = tmux.server()) {
            Pane pane = server.panes().get(0);
            PaneWait.Ended ended = PaneWait.awaitCondition(
                    pane,
                    _ -> {
                        long now = clock.get();
                        lastReadAt.set(now);
                        return now >= arrivesAt;
                    },
                    timeout,
                    PaneWait.POLL,
                    true,
                    clock::get,
                    nanos -> {
                        long next = clock.addAndGet(nanos);
                        if (next == timeout.toNanos()) {
                            clock.addAndGet(Duration.ofMillis(5).toNanos());
                        }
                    });

            assertEquals(PaneWait.Ended.TIMED_OUT, ended);
            assertTrue(
                    lastReadAt.get() <= timeout.toNanos(),
                    "a read started past the deadline: " + Duration.ofNanos(lastReadAt.get()));
        }
    }

    /**
     * An ordinary timeout does not ask tmux anything after the deadline.
     *
     * <p>The last read answered, so the server was there a poll interval ago; probing it again would
     * only spend time the caller did not give.
     */
    @Test
    void anOrdinaryTimeoutAsksTmuxNothingMore() throws InterruptedException {
        SlowTmux tmux = new SlowTmux();
        try (Server server = tmux.server()) {
            Pane pane = server.panes().get(0);
            int probes = tmux.liveness.get();

            assertEquals(TextOutcome.TIMED_OUT, pane.awaitText("listening", Duration.ofMillis(150)));
            assertEquals(probes, tmux.liveness.get(), "a liveness probe ran after the deadline");
        }
    }

    /** Cancelling a wait is not the same answer as the wait running out. */
    @Test
    void anInterruptedWaitIsACancellationRatherThanATimeout() {
        SlowTmux tmux = new SlowTmux();
        try (Server server = tmux.server()) {
            Pane pane = server.panes().get(0);

            Thread.currentThread().interrupt();
            try {
                assertThrows(InterruptedException.class, () -> pane.awaitText("listening", Duration.ofSeconds(5)));
            } finally {
                Thread.interrupted();
            }
        }
    }

    /**
     * The interrupt can come while a read is under way, or while a wait asks what a failed read
     * means. The transport reports it as the failure of what it was sending.
     */
    @ParameterizedTest
    @ValueSource(strings = {"the read", "the question after it"})
    void anInterruptDuringAReadIsACancellationToo(String during) {
        SlowTmux tmux = new SlowTmux() {
            @Override
            public CommandResult execute(CommandRequest request) {
                boolean reads = request.commands().toString().contains("capture-pane");
                if (reads || asked) {
                    if (!reads || during.equals("the read")) {
                        Thread.currentThread().interrupt();
                    }
                    asked = true;
                    throw new DispatchException.Failed(
                            "interrupted while awaiting tmux", DispatchOutcome.UNKNOWN, null);
                }
                return super.execute(request);
            }

            private boolean asked;
        };
        try (Server server = tmux.server()) {
            Pane pane = server.panes().get(0);

            InterruptedException cancelled =
                    assertThrows(InterruptedException.class, () -> pane.awaitText("listening", Duration.ofSeconds(5)));

            assertInstanceOf(DispatchException.Failed.class, cancelled.getCause());
            assertFalse(Thread.interrupted(), "the exception carries the interrupt");
        } finally {
            Thread.interrupted();
        }
    }

    /**
     * The two blocking waits answer a cancellation the same way.
     *
     * <p>The defect this pins: a pane wait threw {@link InterruptedException} while a channel wait
     * threw an unchecked transport failure with the flag left set, so a caller cancelling one and
     * cancelling the other had to handle two different things. The transport here does what the
     * process transport does — it cannot declare the checked exception, so it re-sets the flag and
     * reports a failure — and the channel wait has to read that as the cancellation it is.
     */
    @Test
    void aCancelledChannelWaitIsACancellationRatherThanAFailure() {
        TmuxTransport interruptible = new TmuxTransport() {
            @Override
            public CommandResult execute(CommandRequest request) {
                Thread.currentThread().interrupt();
                throw new io.github.libtmux.exception.DispatchException.Failed(
                        "interrupted before dispatch",
                        io.github.libtmux.transport.DispatchOutcome.NOT_DISPATCHED,
                        new InterruptedException());
            }

            @Override
            public void close() {}
        };
        try (Server server = Server.using(
                ServerConfig.builder()
                        .endpoint(ServerEndpoint.namedSocket("fixture"))
                        .build(),
                interruptible)) {
            try {
                assertThrows(
                        InterruptedException.class,
                        () -> server.channel("ready").await(Duration.ofSeconds(5)));
            } finally {
                Thread.interrupted();
            }
        }
    }

    /**
     * A caller bounds one call without building a second server: every command made through the
     * view, and through the handles it hands out, carries the view's deadline.
     */
    @Test
    void aDeadlineChosenForOneCallReachesTmuxWithThatCall() {
        List<Duration> seen = new ArrayList<>();
        SlowTmux tmux = new SlowTmux() {
            @Override
            public CommandResult execute(CommandRequest request) {
                seen.add(request.timeout());
                return super.execute(request);
            }
        };
        try (Server server = tmux.server()) {
            Duration bound = Duration.ofMillis(750);

            var _ = server.within(bound).panes().get(0).capture();

            assertTrue(seen.size() >= 2, "a listing and a capture both reached tmux");
            assertTrue(
                    seen.stream().allMatch(timeout -> timeout.isPositive() && timeout.compareTo(bound) <= 0),
                    "the version check and command share the chosen deadline: " + seen);
            assertThrows(IllegalArgumentException.class, () -> server.within(Duration.ZERO));
        }
    }

    /** Scheduling delays may lengthen a poll interval, but must never shorten it. */
    @Test
    void aWaitLeavesTheRequestedIntervalBetweenReads() throws InterruptedException {
        for (Duration every : List.of(Duration.ofMillis(20), Duration.ofMillis(200))) {
            List<Long> started = new ArrayList<>();
            List<Long> finished = new ArrayList<>();
            SlowTmux tmux = new SlowTmux() {
                @Override
                CommandResult capture(Duration deadline) {
                    started.add(System.nanoTime());
                    CommandResult result = super.capture(deadline);
                    finished.add(System.nanoTime());
                    return result;
                }
            };
            tmux.screen = List.of();
            tmux.screenAfterReads(1, List.of("ready"));
            try (Server server = tmux.server()) {
                assertEquals(
                        TextOutcome.APPEARED, server.panes().get(0).awaitText("ready", Duration.ofSeconds(1), every));
            }

            assertEquals(2, started.size());
            Duration gap = Duration.ofNanos(started.get(1) - finished.get(0));
            assertTrue(gap.compareTo(every) >= 0, "requested " + every + " between reads, observed " + gap);
        }

        try (Server server = new SlowTmux().server()) {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> server.panes().get(0).awaitText("x", Duration.ofSeconds(1), Duration.ofMillis(1)));
        }
    }

    /** "Is it there now?" is a zero timeout, and it still gets one real read. */
    @Test
    void aZeroTimeoutStillAnswersWhatIsAlreadyThere() throws InterruptedException {
        SlowTmux tmux = new SlowTmux();
        try (Server server = tmux.server()) {
            Pane pane = server.panes().get(0);
            tmux.textFrom = Long.MIN_VALUE;

            assertEquals(TextOutcome.PRESENT_AT_ENTRY, pane.awaitText("listening", Duration.ZERO));
        }
    }

    /**
     * The defect this pins: the echo record was consulted on every look rather than once, so a wait
     * that outlived it began matching the pane's echo of the caller's own command partway through —
     * and a command slow enough to need a wait is exactly one that outlives it.
     *
     * <p>The clock here belongs to the record and moves two seconds per read, so a wait of a few
     * hundred milliseconds ages it out the way a twelve-second command does.
     */
    @Test
    void anEchoStaysDiscountedHoweverLongTheWaitRuns() throws InterruptedException {
        SlowTmux tmux = new SlowTmux();
        tmux.secondsPerRead = 2;
        PaneEcho echo = new PaneEcho(tmux.recordClock::get);
        try (Server server = tmux.server(echo)) {
            Pane pane = server.panes().get(0);
            tmux.screen = List.of("$ sleep 12; echo listening");
            pane.sendLine("sleep 12; echo listening");

            assertEquals(TextOutcome.TIMED_OUT, pane.awaitText("listening", Duration.ofMillis(400)));
        }
    }

    /**
     * The defect this pins: every row holding the echo was dropped, so a command whose own output
     * names it — {@code make} answering {@code make: ... Stop.} — timed out with the answer on screen.
     */
    @Test
    void outputThatNamesTheCommandThatProducedItIsFound() throws InterruptedException {
        SlowTmux tmux = new SlowTmux();
        try (Server server = tmux.server()) {
            Pane pane = server.panes().get(0);
            tmux.screen = List.of("$ make");
            pane.sendLine("make");
            tmux.screenAfterReads(2, List.of("$ make", "make: *** No targets specified.  Stop."));

            assertEquals(TextOutcome.APPEARED, pane.awaitText("Stop.", Duration.ofMillis(600)));
        }
    }

    /**
     * The defect this pins: a marker left by an earlier run answered the next wait for it in
     * milliseconds. It is still reported — timing out with the text in plain sight is worse — but as
     * what it is.
     */
    @Test
    void textLeftOnScreenByAnEarlierRunIsNotReportedAsHavingAppeared() throws InterruptedException {
        SlowTmux tmux = new SlowTmux();
        try (Server server = tmux.server()) {
            Pane pane = server.panes().get(0);
            tmux.screen = List.of("$ echo listening", "listening", "$ ");

            assertEquals(TextOutcome.PRESENT_AT_ENTRY, pane.awaitText("listening", Duration.ofMillis(200)));
        }
    }

    /** Keys typed as text are echoed like any other text, whichever call sent them. */
    @Test
    void textSentWithoutASubmittingKeyIsStillAnEcho() throws InterruptedException {
        SlowTmux tmux = new SlowTmux();
        try (Server server = tmux.server()) {
            Pane pane = server.panes().get(0);
            tmux.screen = List.of("$ sleep 4; echo listening");
            pane.send("sleep 4; echo listening");
            pane.send("Enter");

            assertEquals(TextOutcome.TIMED_OUT, pane.awaitText("listening", Duration.ofMillis(200)));
        }
    }

    /**
     * The handle a condition receives belongs to the server the caller holds.
     *
     * <p>Reads are made through a view bounded by what is left of the deadline. A handle carrying
     * that view out of the wait would give every later call on it a deadline that was nearly spent.
     */
    @Test
    void theHandleAConditionReceivesDoesNotCarryTheWaitsDeadline() throws InterruptedException {
        SlowTmux tmux = new SlowTmux();
        try (Server server = tmux.server()) {
            Pane pane = server.panes().get(0);
            AtomicReference<Server> seen = new AtomicReference<>();

            WakeReason reason = pane.await(
                    fresh -> {
                        seen.set(fresh.server());
                        return true;
                    },
                    Duration.ofMillis(100));

            assertEquals(WakeReason.SIGNALLED, reason);
            assertSame(server, seen.get());
        }
    }

    /**
     * A pane can be dead with no exit status: tmux marks it dead when its terminal closes and records
     * the status when it reaps the child, and some builds lose that. The wait says so once the status
     * has had its moment to arrive, instead of holding the caller to the deadline.
     */
    @Test
    void aDeadPaneWithNoExitStatusIsReportedAsMissingItAfterAMoment() throws InterruptedException {
        SlowTmux tmux = new SlowTmux();
        try (Server server = tmux.server()) {
            tmux.programState = "%1,1,1,,";

            long started = System.nanoTime();
            ProgramExit ended = program(server).awaitExit(Duration.ofSeconds(30));
            Duration took = Duration.ofNanos(System.nanoTime() - started);

            assertEquals(new ProgramExit.Unavailable(ProgramExit.Unavailable.Reason.STATUS_MISSING), ended);
            assertTrue(took.compareTo(Duration.ofMillis(400)) > 0, "the status was given no time to arrive: " + took);
            assertTrue(took.compareTo(Duration.ofSeconds(10)) < 0, "a missing status held the wait for " + took);
        }
    }

    /** The program has ended, so a deadline that arrives first is not the program still running. */
    @Test
    void aDeadlineThatFindsThePaneDeadDoesNotReportARunningProgram() throws InterruptedException {
        SlowTmux tmux = new SlowTmux();
        try (Server server = tmux.server()) {
            tmux.programState = "%1,1,1,,";

            assertEquals(
                    new ProgramExit.Unavailable(ProgramExit.Unavailable.Reason.STATUS_MISSING),
                    program(server).awaitExit(Duration.ofMillis(100)));
        }
    }

    /** Nothing was read, so the answer is the deadline's and says nothing of the program, which ended. */
    @Test
    void aLookThatTmuxDoesNotAnswerInTimeIsATimeout() throws InterruptedException {
        SlowTmux tmux = new SlowTmux();
        try (Server server = tmux.server()) {
            Program program = program(server);
            tmux.programState = "%1,1,1,7,";
            tmux.programStateTakes = Duration.ofSeconds(30);

            assertEquals(new ProgramExit.TimedOut(), program.awaitExit(Duration.ZERO));

            tmux.programStateTakes = Duration.ZERO;
            assertEquals(new ProgramExit.Exited(7), program.awaitExit(Duration.ZERO));
        }
    }

    @Test
    void anExitStatusRecordedJustAfterThePaneDiedIsReported() throws InterruptedException {
        SlowTmux tmux = new SlowTmux();
        try (Server server = tmux.server()) {
            tmux.programState = "%1,1,1,,";
            tmux.programStateAfterReads(2, "%1,1,1,7,");

            assertEquals(new ProgramExit.Exited(7), program(server).awaitExit(Duration.ofSeconds(30)));
        }
    }

    /** The wait gives the terminal a moment to close, for the program's last rows, and then ends. */
    @Test
    void anExitIsReportedWhileSomethingElseHoldsTheTerminal() throws InterruptedException {
        SlowTmux tmux = new SlowTmux();
        try (Server server = tmux.server()) {
            tmux.programState = "%1,0,1,7,";
            Program program = program(server);

            long start = System.nanoTime();
            assertEquals(new ProgramExit.Exited(7), program.awaitExit(Duration.ofSeconds(30)));
            long waited = System.nanoTime() - start;

            assertTrue(waited >= Duration.ofMillis(400).toNanos(), "the terminal was given time to close");
            assertEquals(new ProgramExit.Exited(7), program.awaitExit(Duration.ZERO));
            assertEquals(List.of(), tmux.jobs);
        }
    }

    /** The library refuses every command to a tmux older than it supports, which can take the other's place. */
    @Test
    void aServerReplacedByOneThatIsTooOldIsGone() throws InterruptedException {
        AtomicBoolean old = new AtomicBoolean();
        SlowTmux tmux = new SlowTmux() {
            @Override
            public CommandResult execute(CommandRequest request) {
                if (old.get()) {
                    throw new UnsupportedFeatureException("this server runs 3.3");
                }
                return super.execute(request);
            }
        };
        try (Server server = tmux.server()) {
            tmux.programState = "%1,0,1,,";
            Program program = program(server);
            ProgramExit gone = new ProgramExit.Unavailable(ProgramExit.Unavailable.Reason.SERVER_GONE);
            old.set(true);

            assertEquals(gone, program.awaitExit(Duration.ofSeconds(30)));
            assertEquals(gone, program.terminate(Duration.ofSeconds(30)));
            assertThrows(UnsupportedFeatureException.class, program::screen);
            program.close();
        }
    }

    /**
     * tmux holds a pane open while the command it is piped to has output to read, and would drop that
     * output with the pane. The program's exit is known by then, and a deadline still reports it.
     */
    @Test
    void anExitWaitsForACommandThatThePaneIsPipedTo() throws InterruptedException {
        SlowTmux tmux = new SlowTmux();
        try (Server server = tmux.server()) {
            tmux.programState = "%1,pipe,1,7,";
            Program program = program(server);

            long start = System.nanoTime();
            assertEquals(new ProgramExit.Exited(7), program.awaitExit(Duration.ofSeconds(2)));
            assertTrue(System.nanoTime() - start >= Duration.ofSeconds(2).toNanos(), "the command was given the time");

            tmux.programReads.set(0);
            tmux.programStateAfterReads(20, "%1,1,1,7,");
            assertEquals(new ProgramExit.Exited(7), program.awaitExit(Duration.ofSeconds(30)));
            assertTrue(tmux.programReads.get() > 20, "the wait ended with the pane");
        }
    }

    /** An exit that tmux has told stays the program's when its pane goes, or is taken, just after. */
    @ParameterizedTest
    @ValueSource(strings = {",,0,,", "%1,0,0,,"})
    void anExitThatWasReadOutlivesThePane(String afterwards) throws InterruptedException {
        SlowTmux tmux = new SlowTmux();
        try (Server server = tmux.server()) {
            tmux.programState = "%1,0,1,7,";
            tmux.programStateAfterReads(2, afterwards);

            assertEquals(new ProgramExit.Exited(7), program(server).awaitExit(Duration.ofSeconds(30)));
        }
    }

    /**
     * tmux before 3.6 built with utempter can miss a program's exit, and then records its status only
     * when another of its own children ends. The wait has it run one.
     */
    @Test
    void anExitThatTmuxMissedIsCollectedByHavingItRunAChild() throws InterruptedException {
        SlowTmux tmux = new SlowTmux();
        tmux.version = "3.4";
        try (Server server = tmux.server()) {
            tmux.programState = "%1,1,1,,";
            tmux.programStateAfterAJob = "%1,1,1,7,";

            assertEquals(new ProgramExit.Exited(7), program(server).awaitExit(Duration.ofSeconds(30)));
            assertEquals(List.of(List.of("run-shell", "-b", "-t", "%1", "/bin/sh -c :")), tmux.jobs);
        }
    }

    /**
     * One child is enough for a program, however many waits find no status, and from 3.6 tmux looks
     * again by itself.
     */
    @ParameterizedTest
    @CsvSource({"3.3a, 1", "3.5, 1", "3.5a, 1", "3.6, 0", "3.6a, 0"})
    void onlyATmuxThatCanMissAnExitRunsAChildAndOnlyOnceForAProgram(String version, int jobs)
            throws InterruptedException {
        SlowTmux tmux = new SlowTmux();
        tmux.version = version;
        try (Server server = tmux.server()) {
            tmux.programState = "%1,1,1,,";
            Program program = program(server);
            ProgramExit missing = new ProgramExit.Unavailable(ProgramExit.Unavailable.Reason.STATUS_MISSING);

            assertEquals(missing, program.awaitExit(Duration.ofMillis(200)));
            assertEquals(missing, program.awaitExit(Duration.ZERO));
            assertEquals(missing, program.awaitExit(Duration.ofMillis(200)));
            assertEquals(jobs, tmux.jobs.size());
        }
    }

    /**
     * With a client attached, tmux reads an {@code if-shell} whose target pane is gone against that
     * client's pane. So the test that guards the signal names the program's pane before its process:
     * a pane that only holds a process of the same number is not the program's. tmux 3.8 names no
     * process once the program has closed its terminal, so the command the pane was started with
     * is tested as well.
     */
    @Test
    void terminateSignalsOnlyBehindATestOfTheProgramsPaneAndProcess() throws InterruptedException {
        SlowTmux tmux = new SlowTmux();
        try (Server server = tmux.server()) {
            tmux.programState = "%1,1,1,,15";

            assertEquals(new ProgramExit.Signalled("15"), program(server).terminate(Duration.ofSeconds(30)));

            assertEquals(1, tmux.signals.size());
            List<String> sent = tmux.signals.getFirst();
            assertEquals(
                    List.of(
                            "if-shell",
                            "-F",
                            "-t",
                            "%1",
                            "#{?#{&&:#{==:#{pane_id},%1},#{&&:"
                                    + "#{&&:#{m:/usr/bin/env -u libtmux-start-test -- *,#{pane_start_command}},"
                                    + "#{&&:#{&&:#{==:#{pane_tty},/dev/pts/9},#{==:#{@libtmux-program-respawned},}},"
                                    + "#{||:#{==:#{pane_pid},11},#{==:#{pane_pid},}}}},"
                                    + "#{&&:#{==:#{pane_dead_status},},#{==:#{pane_dead_signal},}}}},1,0}"),
                    sent.subList(0, 5));
            // The double splits a command that is quoted twice, so the signal is looked for among its words.
            String job = sent.subList(5, sent.size()).stream()
                    .filter(word -> word.contains("kill"))
                    .findFirst()
                    .orElseThrow();
            assertTrue(job.contains("[ \"$p\" -eq #{pid} ] && kill -TERM 11;"), sent.toString());
        }
    }

    /** The look that follows a refused signal can run out of time, and the refusal has told enough. */
    @Test
    void aSignalThatNoServerTakesTellsThatTheServerIsGone() throws InterruptedException {
        SlowTmux tmux = new SlowTmux();
        try (Server server = tmux.server()) {
            tmux.programState = "%1,0,1,,";
            Program program = program(server);
            tmux.programStateTakes = Duration.ofSeconds(30);
            tmux.signalled = new CommandResult(1, List.of(), List.of("no server running on /tmp/tmux-1000/fixture"));

            assertEquals(
                    new ProgramExit.Unavailable(ProgramExit.Unavailable.Reason.SERVER_GONE),
                    program.terminate(Duration.ofSeconds(30)));
        }
    }

    /**
     * The process is written into the formats tmux evaluates and into the {@code kill} it runs, so
     * an answer that is not a number is refused before either is sent.
     */
    @ParameterizedTest
    @ValueSource(strings = {"", " ", "11 ", "11; true", "#{pane_pid}", "-1"})
    void aProcessThatIsNotANumberIsRefused(String pid) {
        SlowTmux tmux = new SlowTmux();
        try (Server server = tmux.server()) {
            assertThrows(MalformedResponseException.class, () -> program(server, pid, "/dev/pts/9"));
            assertTrue(tmux.signals.isEmpty());
        }
    }

    /** So is the terminal's name, and one that tmux did not give would take every pane for another's. */
    @ParameterizedTest
    @ValueSource(strings = {"", "#{pane_tty}", "/dev/pts/9,", "/dev/pts/9}"})
    void aTerminalWithoutAUsableNameIsRefused(String tty) {
        try (Server server = new SlowTmux().server()) {
            assertThrows(MalformedResponseException.class, () -> program(server, "11", tty));
        }
    }

    /** The owner of a program that the fixture's first pane, {@code %1}, runs as process 11. */
    private static Program program(Server server) {
        return program(server, "11", "/dev/pts/9");
    }

    private static Program program(Server server, String pid, String tty) {
        Pane pane = server.panes().get(0);
        return new Program(
                server,
                pane,
                "libtmux-start-test",
                pid,
                tty,
                "24/latest/",
                ProgramSpec.builder("true").build());
    }

    // ------------------------------------------------------------------------------- fixtures

    /**
     * A tmux whose capture can be made slow or late, and which honours the deadline a request carries
     * the way the process transport does: by giving up at it.
     */
    private static class SlowTmux implements TmuxTransport {

        private final AtomicInteger liveness = new AtomicInteger();
        private final AtomicInteger reads = new AtomicInteger();
        private final AtomicLong recordClock = new AtomicLong();
        private volatile Duration captureTakes = Duration.ZERO;
        private volatile long textFrom = Long.MAX_VALUE;
        private volatile int secondsPerRead;
        private volatile @Nullable List<String> screen;
        private volatile int screenChangesAfter = Integer.MAX_VALUE;
        private volatile List<String> screenAfterwards = List.of();
        private final AtomicInteger programReads = new AtomicInteger();
        private volatile @Nullable String programState;
        private volatile Duration programStateTakes = Duration.ZERO;
        private volatile int programStateChangesAfter = Integer.MAX_VALUE;
        private volatile String programStateAfterwards = "";
        private volatile @Nullable String programStateAfterAJob;
        private volatile String version = "3.6";
        private final List<List<String>> jobs = new CopyOnWriteArrayList<>();
        private final List<List<String>> signals = new CopyOnWriteArrayList<>();
        private volatile CommandResult signalled = new CommandResult(0, List.of(), List.of());

        /** What a program's pane answers once it has been asked this many times. */
        void programStateAfterReads(int reads, String state) {
            programStateChangesAfter = reads;
            programStateAfterwards = state;
        }

        /** What the pane shows once it has been read this many times, so output can arrive mid-wait. */
        void screenAfterReads(int reads, List<String> lines) {
            screenChangesAfter = reads;
            screenAfterwards = lines;
        }

        Server server() {
            return server(new PaneEcho());
        }

        Server server(PaneEcho echo) {
            return Server.using(
                    ServerConfig.builder()
                            .endpoint(ServerEndpoint.namedSocket("fixture"))
                            .build(),
                    this,
                    echo);
        }

        @Override
        public CommandResult execute(CommandRequest request) {
            return GroupedTmux.execute(request, 4242L, argv -> answer(argv, request.timeout()));
        }

        private CommandResult answer(List<String> argv, Duration deadline) {
            return switch (argv.get(0)) {
                case "capture-pane" -> capture(deadline);
                case "display-message" -> {
                    if (argv.size() == 3 && argv.get(2).equals("#{pid}")) {
                        liveness.incrementAndGet();
                    }
                    String program = programState;
                    if (program != null && argv.getLast().contains("pane_dead_status")) {
                        answerWithin(deadline, programStateTakes, "display-message");
                        boolean changed = programReads.incrementAndGet() > programStateChangesAfter;
                        yield new CommandResult(
                                0, List.of((changed ? programStateAfterwards : program) + ",."), List.of());
                    }
                    yield new CommandResult(0, List.of(row("4242", version, "1790000000")), List.of());
                }
                case "if-shell" -> {
                    signals.add(List.copyOf(argv));
                    yield signalled;
                }
                case "run-shell" -> {
                    jobs.add(List.copyOf(argv));
                    String collected = programStateAfterAJob;
                    if (collected != null) {
                        programState = collected;
                    }
                    yield new CommandResult(0, List.of(), List.of());
                }
                default -> new CommandResult(0, rows(argv.get(0)), List.of());
            };
        }

        CommandResult capture(Duration deadline) {
            answerWithin(deadline, captureTakes, "capture-pane");
            int read = reads.incrementAndGet();
            recordClock.addAndGet(Duration.ofSeconds(secondsPerRead).toNanos());
            List<String> scripted = screen;
            if (scripted != null) {
                return new CommandResult(0, read > screenChangesAfter ? screenAfterwards : scripted, List.of());
            }
            long now = System.nanoTime();
            boolean arrived = now >= textFrom;
            String shown = arrived ? "server listening" : "booting";
            return new CommandResult(0, List.of(shown), List.of());
        }

        private static void answerWithin(Duration deadline, Duration takes, String command) {
            if (takes.compareTo(deadline) > 0) {
                pause(deadline);
                throw new DispatchException.TimedOut(command + " outlived its deadline", DispatchOutcome.UNKNOWN, null);
            }
            pause(takes);
        }

        private static void pause(Duration duration) {
            try {
                Thread.sleep(duration.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        private static List<String> rows(String command) {
            List<String> rows = new ArrayList<>();
            switch (command) {
                case "list-sessions" -> {
                    rows.add(row("$0", "alpha", "1", "1"));
                    rows.add(row("$1", "beta", "0", "2"));
                }
                case "list-windows" -> {
                    rows.add(row("$0", "@7", "0", "editor", "1", "2", "1", "80", "24", "layout"));
                    rows.add(row("$1", "@7", "3", "editor", "0", "2", "1", "80", "24", "layout"));
                    rows.add(row("$1", "@8", "4", "logs", "1", "1", "0", "80", "24", "layout"));
                }
                case "list-panes" -> {
                    rows.add(row(
                            "$0", "@7", "0", "%1", "0", "1", "nvim", "80", "24", "0", "0", "t", "/tmp", "11", "1", "1",
                            "1", "1"));
                    rows.add(row(
                            "$0", "@7", "0", "%2", "1", "0", "zsh", "80", "24", "0", "0", "t", "/tmp", "12", "1", "1",
                            "1", "1"));
                    rows.add(row(
                            "$1", "@7", "3", "%1", "0", "1", "nvim", "80", "24", "0", "0", "t", "/tmp", "11", "1", "1",
                            "1", "1"));
                    rows.add(row(
                            "$1", "@7", "3", "%2", "1", "0", "zsh", "80", "24", "0", "0", "t", "/tmp", "12", "1", "1",
                            "1", "1"));
                    rows.add(row(
                            "$1", "@8", "4", "%3", "0", "1", "tail", "80", "24", "0", "0", "t", "/tmp", "13", "1", "1",
                            "1", "1"));
                }
                case "list-clients" -> rows.add(row("/dev/pts/3", "$0"));
                default -> {
                    // Any other command is an operation, not a listing.
                }
            }
            return rows;
        }

        private static String row(String... fields) {
            return String.join(SEP, fields);
        }

        @Override
        public void close() {}
    }

    @Test
    void paneRunRejectsNonPositiveTimeoutBeforeTouchingTmux() {
        AtomicInteger calls = new AtomicInteger();
        SlowTmux recorder = new SlowTmux() {
            @Override
            public CommandResult execute(CommandRequest request) {
                if (!VersionProbes.is(request)) {
                    calls.incrementAndGet();
                }
                return super.execute(request);
            }
        };
        try (Server server = recorder.server()) {
            Pane pane = server.panes().get(0);
            calls.set(0);
            assertThrows(IllegalArgumentException.class, () -> pane.run("echo hi", Duration.ZERO));
            assertThrows(IllegalArgumentException.class, () -> pane.run("echo hi", Duration.ofSeconds(-1)));
            assertEquals(0, calls.get(), "invalid timeout must fail before contacting tmux");
        }
    }

    @Test
    void paneWaitSaturatesHugeTimeoutInsteadOfOverflowing() throws InterruptedException {
        SlowTmux tmux = new SlowTmux();
        try (Server server = tmux.server()) {
            Pane pane = server.panes().get(0);
            tmux.screen = List.of("booting");
            tmux.screenAfterReads(1, List.of("ready"));
            assertEquals(TextOutcome.APPEARED, pane.awaitText("ready", Duration.ofDays(200_000)));
        }
    }
}
