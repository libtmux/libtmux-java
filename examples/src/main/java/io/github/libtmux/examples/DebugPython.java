package io.github.libtmux.examples;

import io.github.libtmux.Pane;
import io.github.libtmux.Server;
import io.github.libtmux.ServerLaunch;
import io.github.libtmux.TextWait;
import io.github.libtmux.WakeReason;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

/** Inspects a paused Python program in pdb and verifies what it writes after resuming. */
public final class DebugPython {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final Path DEV_ROOT = Path.of("/tmp/libtmux-java-dev");
    private static final Path TEST_ROOT = Path.of("/tmp/libtmux-java-test");
    private static final String DEBUGGEE = """
            import pdb
            from pathlib import Path

            values = [11, 13, 18]
            pdb.Pdb(readrc=False).set_trace()
            Path("result").write_text(str(sum(values)), encoding="utf-8")
            """;

    private DebugPython() {}

    public static void main(String[] args) throws IOException, InterruptedException {
        int expected = args.length == 0 ? 42 : Integer.parseInt(args[0]);
        Path root =
                args.length < 2 ? DEV_ROOT : Path.of(args[1]).toAbsolutePath().normalize();
        if (!root.startsWith(DEV_ROOT) && !root.startsWith(TEST_ROOT)) {
            throw new IllegalArgumentException("Choose a directory under " + DEV_ROOT + " or " + TEST_ROOT);
        }
        Path directory = Files.createTempDirectory(Files.createDirectories(root), "pdb-");
        Path result = directory.resolve("result");
        try (Server server = Server.start(ServerLaunch.builder().root(root).build())) {
            server.globalOptions().set("remain-on-exit", "on");
            Pane pane = server.newSession(session -> session.in(directory).running("python3", "-I", "-c", DEBUGGEE))
                    .activePane()
                    .orElseThrow();

            TextWait prompt = pane.watchText("(Pdb)", TIMEOUT);
            if (prompt.output().stream().map(String::stripTrailing).noneMatch("(Pdb)"::equals)) {
                throw new IllegalStateException("pdb did not start: " + prompt);
            }

            pane.sendLine("!print('result:', sum(values))");
            TextWait inspected = pane.watchText("result: ", TIMEOUT);
            if (!inspected.output().contains("result: " + expected)) {
                throw new IllegalStateException("Expected result: " + expected + ", screen: " + inspected);
            }
            System.out.println("Debugger printed " + expected);

            pane.sendLine("continue");
            if (pane.await(Pane::dead, TIMEOUT) != WakeReason.SIGNALLED) {
                throw new IllegalStateException("Python did not exit");
            }
            String written = Files.readString(result);
            if (!written.equals(Integer.toString(expected))) {
                throw new IllegalStateException("Expected file to contain " + expected + ", found " + written);
            }
            System.out.println("Program wrote " + written);
        } finally {
            Files.deleteIfExists(result);
            Files.delete(directory);
        }
    }
}
