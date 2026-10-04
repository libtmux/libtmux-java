package io.github.libtmux.examples.api.java;

import io.github.libtmux.Server;
import io.github.libtmux.SessionSpec;
import io.github.libtmux.WindowSpec;
import java.util.stream.Collectors;

/** List all windows, then the windows captured for one session. */
public final class ListWindows {
    private ListWindows() {}

    public static void main(String[] args) {
        try {
            run();
        } catch (Exception error) {
            if (error instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            System.err.println("Example failed: " + error.getMessage());
            System.exit(1);
        }
    }

    private static void run() throws Exception {
        try (Server server = Server.start()) {
            var workOne = server.newSession(SessionSpec.builder()
                    .named("work-one")
                    .firstWindowNamed("editor")
                    .running("/bin/cat")
                    .build());
            var editor = workOne.windows().getFirst();
            editor.split(split -> split.toRight().running("/bin/cat"));
            workOne.newWindow(WindowSpec.builder()
                    .named("logs")
                    .running("/bin/cat")
                    .detached()
                    .build());
            server.newSession(SessionSpec.builder()
                    .named("work-two")
                    .firstWindowNamed("editor")
                    .running("/bin/cat")
                    .build());
            System.out.println("windows="
                    + server.windows().stream()
                            .map(window -> window.name())
                            .sorted()
                            .collect(Collectors.joining(",")));
            var session = server.session("work-one").orElseThrow();
            System.out.println("session-windows="
                    + session.windows().stream()
                            .map(window -> window.name())
                            .sorted()
                            .collect(Collectors.joining(",")));
        }
    }
}
