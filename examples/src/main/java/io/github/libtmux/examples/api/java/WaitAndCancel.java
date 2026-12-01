package io.github.libtmux.examples.api.java;

import io.github.libtmux.PaneRun;
import io.github.libtmux.Server;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

/** Observe a timeout, then request cooperative shutdown of a detached helper. */
public final class WaitAndCancel {
    private static final Duration DEADLINE = Duration.ofSeconds(10);

    private WaitAndCancel() {}

    public static void main(String[] args) throws Exception {
        Path root = Path.of("/tmp/libtmux-java-dev");
        Files.createDirectories(root);
        Path gates = Files.createTempDirectory(root, "cancel-");
        try {
            Server server = Server.start();
            try (AutoCloseable _ = () -> finish(server)) {
                observeTimeout(server, gates);
                stopDetachedHelper(server, gates);
            }
        } finally {
            for (String marker :
                    new String[] {"started", "release", "complete", "worker", "helper", "stop", "reaped"}) {
                Files.deleteIfExists(gates.resolve(marker));
            }
            Files.deleteIfExists(gates);
        }
    }

    private static void observeTimeout(Server server, Path gates) throws Exception {
        var pane = server.newSession(spec -> spec.running("/bin/sh").env("GATES", gates.toString()))
                .activePane()
                .orElseThrow();
        PaneRun result = pane.run(
                "printf 'started\\n' > \"$GATES/started\"; "
                        + "while [ ! -f \"$GATES/release\" ]; do sleep 0.02; done; "
                        + "printf 'complete\\n' > \"$GATES/complete\"",
                Duration.ofSeconds(1));
        Path completion = gates.resolve("complete");
        if (result.outcome() != PaneRun.Outcome.TIMED_OUT
                || result.exitStatus().isPresent()
                || !Files.exists(gates.resolve("started"))
                || Files.exists(completion)) {
            throw new IllegalStateException("expected a timeout while the worker was still at its gate: " + result);
        }
        System.out.println("timed out with no exit status while the worker waited");

        Files.createFile(gates.resolve("release"));
        awaitFile(completion, "complete\n");
        System.out.println("the same worker completed after release");
    }

    private static void stopDetachedHelper(Server server, Path gates) throws Exception {
        var worker = """
                from pathlib import Path
                import os, signal, subprocess, sys, time

                stopping = False

                def request_stop(signum, frame):
                    global stopping
                    stopping = True

                for sig in (signal.SIGHUP, signal.SIGINT, signal.SIGTERM):
                    signal.signal(sig, request_stop)

                gates = Path(sys.argv[1])
                (gates / 'worker').touch()
                child = None
                try:
                    if not stopping and not (gates / 'stop').exists():
                        child = subprocess.Popen([sys.executable, '-c',
                                                  'import time; time.sleep(20)'],
                                                 start_new_session=True,
                                                 stdin=subprocess.DEVNULL,
                                                 stdout=subprocess.DEVNULL,
                                                 stderr=subprocess.DEVNULL)
                        assert os.getsid(child.pid) == child.pid
                        (gates / 'helper').write_text(f'{child.pid}\\n')
                    deadline = time.monotonic() + 12
                    while not stopping and not (gates / 'stop').exists():
                        if time.monotonic() >= deadline:
                            raise TimeoutError('no stop request')
                        time.sleep(.02)
                finally:
                    if child is not None:
                        child.terminate()
                        try:
                            child.wait(timeout=2)
                        except subprocess.TimeoutExpired:
                            child.kill()
                            child.wait(timeout=2)
                    (gates / 'reaped').write_text(f'{child.pid if child else 0}\\n')
                """;
        Path stop = gates.resolve("stop");
        Path reaped = gates.resolve("reaped");
        try (AutoCloseable _ = () -> finish(() -> {
            Files.writeString(stop, "");
            if (Files.exists(gates.resolve("worker"))) awaitFile(reaped, "");
        })) {
            server.newSession(spec -> spec.running("python3", "-c", worker, gates.toString()));
            long pid = Long.parseLong(awaitFile(gates.resolve("helper"), "").strip());
            ProcessHandle helper =
                    ProcessHandle.of(pid).filter(ProcessHandle::isAlive).orElseThrow();
            Files.writeString(stop, "");
            awaitFile(reaped, pid + "\n");
            helper.onExit().get(DEADLINE.toSeconds(), TimeUnit.SECONDS);
            System.out.println("the worker reaped its detached helper");
        }
    }

    private static void finish(AutoCloseable cleanup) throws Exception {
        boolean interrupted = Thread.interrupted();
        try {
            cleanup.close();
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private static String awaitFile(Path path, String expected) throws Exception {
        long expires = System.nanoTime() + DEADLINE.toNanos();
        while (System.nanoTime() < expires) {
            if (Files.exists(path)) {
                String contents = Files.readString(path);
                if (expected.isEmpty() ? contents.endsWith("\n") : expected.equals(contents)) return contents;
            }
            Thread.sleep(20);
        }
        throw new IllegalStateException("missing receipt " + path.getFileName());
    }
}
