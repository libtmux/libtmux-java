package io.github.libtmux.examples;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.github.libtmux.Server;
import io.github.libtmux.internal.ControlAcquisition;
import io.github.libtmux.junit5.TmuxExtension;
import io.github.libtmux.junit5.TmuxSocketPath;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Every example's own {@code main}, in its own JVM, as a reader would run it.
 *
 * <p>{@link ExamplesRunTest} checks what each {@code run} returns. This checks what a reader sees:
 * the program starts from its class name, exits zero, and prints what it says it prints.
 */
@ExtendWith(TmuxExtension.class)
final class MainsTest {

    @Test
    void everyExampleIsLaunched() throws IOException {
        List<String> programs = Stream.concat(
                        names(Path.of("src/main/java/io/github/libtmux/examples")).stream(),
                        names(Path.of("src/main/kotlin/io/github/libtmux/examples")).stream())
                .sorted()
                .toList();

        assertEquals(
                List.of(
                        "BuildAWorkspace",
                        "DebugPython",
                        "FindPanesRunning",
                        "RunACommand",
                        "ServeTmuxOverMcp",
                        "WatchPaneOutput",
                        "WatchWhatChanges",
                        "WatchWithFlow"),
                programs,
                "a new example needs a launch below");
    }

    @Test
    void buildAWorkspace(Server server, TmuxSocketPath socket) throws Exception {
        String out = launch("BuildAWorkspace", socket.path().toString());

        assertTrue(out.startsWith("session work has "), out);
        assertTrue(server.hasSession("work"));
    }

    @Test
    void debugPythonRunsAndChecksTheDebuggee() throws Exception {
        Path root = Path.of(System.getProperty("java.io.tmpdir"), "pdb-ok");
        String out = launch("DebugPython", "42", root.toString());

        assertEquals("Debugger printed 42\nProgram wrote 42\n", out);
        try (var children = Files.list(root)) {
            assertTrue(children.findAny().isEmpty());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {43, 4})
    void debugPythonRejectsAnIncorrectAnswerAndCleansUp(int expected) throws Exception {
        Path root = Path.of(System.getProperty("java.io.tmpdir"), "pdb-" + expected);
        String out = launchExpecting(1, "DebugPython", Integer.toString(expected), root.toString());

        assertTrue(out.contains("Expected result: " + expected), out);
        assertTrue(out.contains("result: 42"), out);
        try (var children = Files.list(root)) {
            assertTrue(children.findAny().isEmpty());
        }
    }

    @Test
    void findPanesRunning(TmuxSocketPath socket) throws Exception {
        String out = launch("FindPanesRunning", socket.path().toString(), "no-such-command-anywhere");

        assertEquals("", out);
    }

    @Test
    void runACommand(TmuxSocketPath socket) throws Exception {
        String out = launch("RunACommand", socket.path().toString(), "printf 'built\\n'; exit 3");

        assertEquals("exit 3, 1 line(s): built\n", out);
    }

    @Test
    void serveTmuxOverMcp(TmuxSocketPath socket) throws Exception {
        List<String> tools =
                launch("ServeTmuxOverMcp", socket.path().toString()).lines().toList();

        assertTrue(tools.contains("capture_pane"), tools.toString());
    }

    @Test
    void watchPaneOutput(Server server, TmuxSocketPath socket) throws Exception {
        assumeTrue(ControlAcquisition.supports(server.version()), "managed control needs tmux 3.7 or newer");
        String out = launch("WatchPaneOutput", socket.path().toString());

        assertTrue(WatchPaneOutput.printedLine(out, "watched"), out);
    }

    @Test
    void watchWhatChanges(Server server, TmuxSocketPath socket) throws Exception {
        assumeTrue(ControlAcquisition.supports(server.version()), "managed control needs tmux 3.7 or newer");
        String out = launch("WatchWhatChanges", socket.path().toString());

        assertTrue(out.contains("watched-into-existence"), out);
    }

    @Test
    void watchWithFlow(Server server, TmuxSocketPath socket) throws Exception {
        assumeTrue(ControlAcquisition.supports(server.version()), "managed control needs tmux 3.7 or newer");
        String out = launch("WatchWithFlowKt", socket.path().toString());

        assertEquals("echoed=true\ncancelled=true\n", out);
    }

    private static List<String> names(Path sources) throws IOException {
        try (Stream<Path> files = Files.list(sources)) {
            return files.filter(Files::isRegularFile)
                    .map(file -> file.getFileName().toString().replaceFirst("\\.(java|kt)$", ""))
                    .filter(name -> !name.equals("package-info"))
                    .toList();
        }
    }

    @Test
    void aProgramStillRunningAtItsDeadlineFails() {
        AssertionError failure = assertThrows(
                AssertionError.class,
                () -> assertTimeoutPreemptively(
                        Duration.ofSeconds(5), () -> launch(Duration.ofMillis(200), "MainsTest$Hangs")));

        assertTrue(String.valueOf(failure.getMessage()).contains("did not exit"), failure.getMessage());
    }

    /** Never exits, and never closes its output. */
    static final class Hangs {
        public static void main(String[] args) throws InterruptedException {
            if (args.length == 3) System.out.println(args[1]);
            Thread.sleep(Long.MAX_VALUE);
        }
    }

    private static String launch(String program, String... args) throws Exception {
        return launch(Duration.ofSeconds(60), program, args);
    }

    static String launchApiProgram(String program) throws Exception {
        return launch(Duration.ofSeconds(60), false, List.of(), 0, program);
    }

    /** Runs the example's {@code main} in a fresh JVM and returns what it printed. */
    private static String launch(Duration deadline, String program, String... args) throws Exception {
        return launch(deadline, true, List.of(), 0, program, args);
    }

    private static String launchExpecting(int exit, String program, String... args) throws Exception {
        return launch(Duration.ofSeconds(60), true, List.of(), exit, program, args);
    }

    private static String launch(
            Duration deadline, boolean combineError, List<String> prefix, int exit, String program, String... args)
            throws Exception {
        List<String> command = new ArrayList<>(prefix);
        command.addAll(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                System.getProperty("java.class.path"),
                program.startsWith("io.github.") ? program : "io.github.libtmux.examples." + program));
        command.addAll(List.of(args));
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(combineError);
        // A program that starts its own server runs the tmux on its PATH; the matrix names its build.
        Path tmux = Path.of(System.getProperty("libtmux.tmux", "tmux"));
        if (tmux.isAbsolute()) {
            builder.environment().merge("PATH", "", (path, none) -> tmux.getParent() + ":" + path);
        }
        if (!combineError) builder.redirectError(ProcessBuilder.Redirect.INHERIT);
        Process process = builder.start();
        process.getOutputStream().close();
        // Drained apart from the wait: a program that never exits never closes its output either.
        FutureTask<byte[]> printed =
                new FutureTask<>(() -> process.getInputStream().readAllBytes());
        Thread.ofVirtual().start(printed);
        if (!process.waitFor(deadline.toMillis(), TimeUnit.MILLISECONDS)) {
            process.descendants().forEach(ProcessHandle::destroy);
            if (prefix.isEmpty()) process.destroy();
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                process.destroy();
                if (!process.waitFor(1, TimeUnit.SECONDS)) {
                    process.descendants().forEach(ProcessHandle::destroyForcibly);
                    process.destroyForcibly().waitFor();
                }
            }
            fail(program + " did not exit within " + deadline + ", and printed:\n" + text(printed));
        }
        String out = text(printed);
        assertEquals(exit, process.exitValue(), program + " printed:\n" + out);
        return out;
    }

    private static String text(FutureTask<byte[]> printed) throws Exception {
        return new String(printed.get(10, TimeUnit.SECONDS), StandardCharsets.UTF_8);
    }
}
