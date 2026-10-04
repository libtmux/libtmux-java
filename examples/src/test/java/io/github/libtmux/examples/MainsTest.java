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
import java.io.InputStream;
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
import org.junit.jupiter.api.function.Executable;

/**
 * Every example's own {@code main}, in its own JVM, as a reader would run it.
 *
 * <p>{@link ExamplesRunTest} checks what each {@code run} returns. This checks
 * what a reader sees: the program starts from its class name, exits zero, and
 * prints what it says it prints.
 */
@ExtendWith(TmuxExtension.class)
final class MainsTest {
    private static final String PACKAGE = "io.github.libtmux.examples";
    private static final String PACKAGE_DIR = PACKAGE.replace('.', '/');
    private static final String HANGS = "MainsTest$Hangs";

    @Test
    void everyExampleIsLaunched() throws IOException {
        List<String> programs = new ArrayList<>();
        for (String language : List.of("java", "kotlin")) {
            programs.addAll(names(Path.of("src/main", language, PACKAGE_DIR)));
        }
        programs.sort(null);

        assertEquals(
                List.of(
                        "BuildAWorkspace",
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
    void buildAWorkspace(Server tmux, TmuxSocketPath socket) throws Exception {
        String path = socket.path().toString();
        String out = launch("BuildAWorkspace", path);

        assertTrue(out.startsWith("session work has "), out);
        assertTrue(tmux.hasSession("work"));
    }

    @Test
    void findPanesRunning(TmuxSocketPath socket) throws Exception {
        String path = socket.path().toString();
        String out = launch("FindPanesRunning", path, "no-such-command");

        assertEquals("", out);
    }

    @Test
    void runACommand(TmuxSocketPath socket) throws Exception {
        String path = socket.path().toString();
        String out = launch("RunACommand", path, "printf 'built\\n'; exit 3");

        assertEquals("exit 3, 1 line(s): built\n", out);
    }

    @Test
    void serveTmuxOverMcp(TmuxSocketPath socket) throws Exception {
        String out = launch("ServeTmuxOverMcp", socket.path().toString());
        List<String> tools = out.lines().toList();

        assertTrue(tools.contains("capture_pane"), tools.toString());
    }

    @Test
    void watchPaneOutput(Server tmux, TmuxSocketPath socket) throws Exception {
        boolean supported = ControlAcquisition.supports(tmux.version());
        assumeTrue(supported, "managed control needs tmux 3.7 or newer");
        String out = launch("WatchPaneOutput", socket.path().toString());

        assertTrue(WatchPaneOutput.printedLine(out, "watched"), out);
    }

    @Test
    void watchWhatChanges(Server tmux, TmuxSocketPath socket) throws Exception {
        boolean supported = ControlAcquisition.supports(tmux.version());
        assumeTrue(supported, "managed control needs tmux 3.7 or newer");
        String out = launch("WatchWhatChanges", socket.path().toString());

        assertTrue(out.contains("watched-into-existence"), out);
    }

    @Test
    void watchWithFlow(Server tmux, TmuxSocketPath socket) throws Exception {
        boolean supported = ControlAcquisition.supports(tmux.version());
        assumeTrue(supported, "managed control needs tmux 3.7 or newer");
        String out = launch("WatchWithFlowKt", socket.path().toString());

        assertEquals("echoed=true\ncancelled=true\n", out);
    }

    private static List<String> names(Path sources) throws IOException {
        try (Stream<Path> files = Files.list(sources)) {
            return files.filter(Files::isRegularFile)
                    .map(file -> file.getFileName().toString())
                    .map(name -> name.replaceFirst("\\.(java|kt)$", ""))
                    .filter(name -> !name.equals("package-info"))
                    .toList();
        }
    }

    @Test
    void aProgramStillRunningAtItsDeadlineFails() {
        Duration deadline = Duration.ofMillis(200);
        String message = failureOf(() -> hangsWithin(deadline));

        assertTrue(message.contains("did not exit"), message);
    }

    private static String failureOf(Executable run) {
        AssertionError failure = assertThrows(AssertionError.class, run);
        return String.valueOf(failure.getMessage());
    }

    private static void hangsWithin(Duration deadline) {
        Duration limit = Duration.ofSeconds(5);
        var hangs = new Launch(HANGS, List.of(), true);
        assertTimeoutPreemptively(limit, () -> run(deadline, hangs));
    }

    /** Never exits, and never closes its output. */
    static final class Hangs {
        public static void main(String[] args) throws InterruptedException {
            if (args.length == 3) System.out.println(args[1]);
            Thread.sleep(Long.MAX_VALUE);
        }
    }

    private record Launch(String name, List<String> args, boolean mergeError) {
        List<String> command() {
            Path java = Path.of(System.getProperty("java.home"), "bin", "java");
            String classpath = System.getProperty("java.class.path");
            var command = new ArrayList<String>();
            command.addAll(List.of(java.toString(), "-cp", classpath));
            command.add(mainClass());
            command.addAll(args);
            return command;
        }

        String mainClass() {
            if (name.startsWith("io.github.")) return name;
            return PACKAGE + "." + name;
        }
    }

    private static String launch(String name, String... args) throws Exception {
        var example = new Launch(name, List.of(args), true);
        return run(Duration.ofSeconds(60), example);
    }

    static String launchApiProgram(String name) throws Exception {
        var example = new Launch(name, List.of(), false);
        return run(Duration.ofSeconds(60), example);
    }

    private static String run(Duration limit, Launch launch) throws Exception {
        var builder = new ProcessBuilder(launch.command());
        builder.redirectErrorStream(launch.mergeError());
        if (!launch.mergeError()) {
            builder.redirectError(ProcessBuilder.Redirect.INHERIT);
        }
        // Self-starting examples use the tmux binary from the matrix lane.
        Path tmux = Path.of(System.getProperty("libtmux.tmux", "tmux"));
        if (tmux.isAbsolute()) {
            Path bin = tmux.getParent();
            var environment = builder.environment();
            environment.merge("PATH", "", (path, none) -> bin + ":" + path);
        }
        String program = launch.name();
        Process process = builder.start();
        process.getOutputStream().close();
        // Drained apart from the wait: a program that never exits never
        // closes its output either.
        InputStream stdout = process.getInputStream();
        FutureTask<byte[]> printed = new FutureTask<>(stdout::readAllBytes);
        Thread.ofVirtual().start(printed);
        if (!process.waitFor(limit.toMillis(), TimeUnit.MILLISECONDS)) {
            stop(process);
            String why = program + " did not exit within " + limit + ":\n";
            fail(why + text(printed));
        }
        String out = text(printed);
        assertEquals(0, process.exitValue(), program + " printed:\n" + out);
        return out;
    }

    private static void stop(Process process) throws Exception {
        process.descendants().forEach(ProcessHandle::destroy);
        process.destroy();
        if (process.waitFor(5, TimeUnit.SECONDS)) return;
        process.destroy();
        if (process.waitFor(1, TimeUnit.SECONDS)) return;
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly().waitFor();
    }

    private static String text(FutureTask<byte[]> printed) throws Exception {
        byte[] bytes = printed.get(10, TimeUnit.SECONDS);
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
