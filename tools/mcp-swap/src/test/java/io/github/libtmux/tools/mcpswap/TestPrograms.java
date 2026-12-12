package io.github.libtmux.tools.mcpswap;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Child processes for the swap tests. Each runs in its own JVM. */
final class TestPrograms {
    private TestPrograms() {}

    static final String JAVA =
            Path.of(System.getProperty("java.home"), "bin", "java").toString();

    static List<String> arguments(String mode) {
        return List.of("-cp", System.getProperty("java.class.path"), TestPrograms.class.getName(), mode);
    }

    public static void main(String[] args) throws Exception {
        switch (args[0]) {
            case "record-lock" -> {
                try (var channel = FileChannel.open(Path.of(args[1]), StandardOpenOption.WRITE);
                        var lock = channel.tryLock()) {
                    System.out.println(lock == null ? "blocked" : "acquired");
                }
            }
            case "stdin-open" -> answerWhileInputIsOpen();
            default -> throw new IllegalArgumentException(args[0]);
        }
    }

    private static void answerWhileInputIsOpen() throws Exception {
        var input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        if (input.readLine() == null) {
            throw new IOException("missing initialize request");
        }
        var nextLine = new FutureTask<>(input::readLine);
        Thread.startVirtualThread(nextLine);
        try {
            nextLine.get(200, TimeUnit.MILLISECONDS);
            throw new IOException("expected stdin to stay open and idle until initialize completes");
        } catch (TimeoutException expected) {
            System.out.println("""
                    {"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-06-18"}}""");
            Thread.sleep(Duration.ofMinutes(5));
        }
    }
}
