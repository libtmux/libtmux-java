package io.github.libtmux.it;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.libtmux.Server;
import io.github.libtmux.TmuxVersion;
import io.github.libtmux.control.ControlClient;
import io.github.libtmux.junit5.TmuxExtension;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

/**
 * Whatever a caller writes, tmux keeps, over both ways a command reaches it.
 *
 * <p>A process command hands tmux an argument vector; a control client writes one line that tmux
 * parses back into words. Each seeded value is written to a user option and read back by name, as
 * a format, and from the listing, so a value that loses or gains a character on the way in or out
 * fails with the value named, including a {@code $}, which tmux 3.4 escapes in everything it prints,
 * and a trailing line break. Buffers go the same two ways, compared without trailing line breaks,
 * which {@code Buffers.show} documents it cannot keep.
 *
 * <p>Control characters are in the alphabet but a carriage return is not: every read decodes tmux's
 * output with universal newlines, as Python libtmux does, so a lone {@code \r} reads back as a line
 * break on every path. On 3.4 through 3.5a they are left out too: those releases print each as an
 * escape and a backslash as itself, so the two cannot be told apart, and {@code TmuxFormats.printed}
 * leaves them.
 */
@ExtendWith(TmuxExtension.class)
final class QuotingPropertyIntegrationTest {

    private static final String CONTROLS = "\t\n\u0001\u001b\u007f";
    private static final String ALPHABET = "abcXYZ019 !\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~é中😀";

    @Test
    void aValueSurvivesTheArgumentVector(Server server) {
        checkValues(server, null);
    }

    @Test
    void literalHashBracketAndFormatExpressionsSurviveNamesAndDirectories(Server server, @TempDir Path tempDir)
            throws Exception {
        String bracketName = "a#[]b";
        String doubleBracketName = "a##[b";
        String formatName = "a#{session_id}";
        Path bracketDir = Files.createDirectory(tempDir.resolve(bracketName));

        var session = server.newSession(b -> b.named(bracketName)
                .firstWindowNamed(bracketName)
                .in(bracketDir)
                .running("sleep", "60"));
        assertEquals(bracketName, session.name());
        var firstWindow = session.activeWindow().orElseThrow();
        assertEquals(bracketName, firstWindow.name());
        assertEquals(
                bracketDir.toRealPath().toString(),
                firstWindow
                        .activePane()
                        .orElseThrow()
                        .variables(List.of("pane_current_path"))
                        .get("pane_current_path"));

        var pane = firstWindow.activePane().orElseThrow().retitle(bracketName);
        assertEquals(bracketName, pane.title());

        var split = pane.split(s -> s.in(bracketDir).running("sleep", "60"));
        assertEquals(
                bracketDir.toRealPath().toString(),
                split.variables(List.of("pane_current_path")).get("pane_current_path"));

        var secondWindow =
                session.newWindow(w -> w.named(doubleBracketName).in(bracketDir).running("sleep", "60"));
        assertEquals(doubleBracketName, secondWindow.name());

        String chainNewName = "chain-new-#{session_id}";
        String chainRenamedName = "chain-ren-#{session_id}-#[]";
        var created = server.chain().newWindow(chainNewName).run();
        assertTrue(created.succeeded());
        assertTrue(server.windows().stream().anyMatch(w -> w.name().equals(chainNewName)));

        var renamed =
                server.chain().newWindow("tmp").renameWindow(chainRenamedName).run();
        assertTrue(renamed.succeeded());
        assertTrue(server.windows().stream().anyMatch(w -> w.name().equals(chainRenamedName)));

        var broken = split.breakOut(formatName);
        assertEquals(formatName, broken.name());
    }

    @Test
    @Tag("control")
    void aValueSurvivesTheControlLine(Server server) {
        ControlSupport.require(server);
        try (ControlClient client = server.control(server.sessions().getFirst())) {
            checkValues(server, client);
        }
    }

    private static void checkValues(Server server, @org.jspecify.annotations.Nullable ControlClient client) {
        List<String> lost = new ArrayList<>();
        String alphabet = server.version().atLeast(new TmuxVersion(3, 4, ""))
                        && !server.version().atLeast(new TmuxVersion(3, 6, ""))
                ? ALPHABET
                : CONTROLS + ALPHABET;
        for (String value : values(new Random(20260924L), 200, alphabet)) {
            server.globalOptions().set("@vector", value);
            String viaVector = server.globalOptions().get("@vector").orElse("<unset>");
            if (!viaVector.equals(value)) {
                lost.add("vector " + quoted(value) + " -> " + quoted(viaVector));
            }
            String viaFormat = server.expand("#{@vector}");
            if (!viaFormat.equals(value)) {
                lost.add("format " + quoted(value) + " -> " + quoted(viaFormat));
            }
            String viaListing = server.globalOptions().all().getOrDefault("@vector", "<unset>");
            if (!viaListing.equals(value)) {
                lost.add("listing " + quoted(value) + " -> " + quoted(viaListing));
            }

            if (client != null) {
                client.send(List.of("set-option", "-g", "@line", value));
                String viaLine = server.globalOptions().get("@line").orElse("<unset>");
                if (!viaLine.equals(value)) {
                    lost.add("line " + quoted(value) + " -> " + quoted(viaLine));
                }
            }

            server.buffers().set("vector", value);
            String viaBuffer = server.buffers().show("vector");
            String inBuffer = value.replaceAll("\n+$", "");
            if (!viaBuffer.equals(inBuffer)) {
                lost.add("buffer " + quoted(value) + " -> " + quoted(viaBuffer));
            }
            if (client != null) {
                client.send(List.of("set-buffer", "-b", "line", "--", value));
                String viaLineBuffer = server.buffers().show("line");
                if (!viaLineBuffer.equals(inBuffer)) {
                    lost.add("line buffer " + quoted(value) + " -> " + quoted(viaLineBuffer));
                }
            }
        }
        assertEquals(List.of(), lost);
    }

    @Test
    void aDelimiterWordDoesNotAddASecondCommand(Server server) {
        server.buffers().set("user", "keep");
        assertFalse(server.cmd("set-option", "-g", "@delimiter", "changed", ";", "delete-buffer", "-bmissing")
                .succeeded());
        assertTrue(server.globalOptions().get("@delimiter").isEmpty());
        assertEquals("keep", server.buffers().show("user"));
    }

    @Test
    @Tag("control")
    void aDelimiterWordDoesNotAddAControlCommand(Server server) {
        ControlSupport.require(server);
        String name = server.windows().getFirst().name();
        try (ControlClient client = server.control(server.sessions().getFirst())) {
            assertFalse(client.send(
                            "display-message",
                            "-p",
                            "literal",
                            ";",
                            "break-pane",
                            "-n",
                            "bad",
                            "-s",
                            server.panes().getFirst().id().value())
                    .succeeded());
            assertEquals(name, server.windows().getFirst().name());
            assertEquals(
                    List.of("literal;"),
                    client.send("display-message", "-p", "literal;").lines());
        }
        assertTrue(server.isAlive());
    }

    private static List<String> values(Random random, int count, String alphabet) {
        List<String> values = new ArrayList<>();
        int[] points = alphabet.codePoints().toArray();
        for (int index = 0; index < count; index++) {
            StringBuilder value = new StringBuilder();
            int length = 1 + random.nextInt(10);
            for (int character = 0; character < length; character++) {
                value.appendCodePoint(points[random.nextInt(points.length)]);
            }
            values.add(value.toString());
        }
        return values;
    }

    private static String quoted(String value) {
        return "[" + value + "]";
    }
}
