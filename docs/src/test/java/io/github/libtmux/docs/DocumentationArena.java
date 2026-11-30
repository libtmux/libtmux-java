package io.github.libtmux.docs;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.libtmux.Server;
import io.github.libtmux.ServerConfig;
import io.github.libtmux.ServerEndpoint;
import io.github.libtmux.junit5.TmuxExtension;
import io.github.libtmux.junit5.TmuxSocketPath;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ParameterContext;
import org.junit.jupiter.api.extension.ParameterResolver;

/**
 * Lets the documentation suite run its snippets against a tmux server an outside supervisor lends,
 * on the same activation contract the example programs use ({@code LIBTMUX_ARENA_DESCRIPTOR} and
 * its companions), instead of a server this suite starts. Delegates every callback to
 * {@link TmuxExtension} unchanged when the contract is not activated.
 *
 * <p>A lent server is shared for the whole run, so a case gets a session of its own rather than a
 * server of its own: whatever a snippet leaves behind is reaped by session id once the case ends,
 * which is what a fresh server would have given the next case anyway, and the supervisor's own
 * session is never one of the ids reaped.
 *
 * <p>A case named in {@link #NEEDS_A_FRESH_SERVER} is the exception: its claim is about state a
 * shared server cannot promise, so it runs against a private server of its own instead, exactly as it
 * would with the arena inactive.
 */
final class DocumentationArena
        implements BeforeAllCallback, AfterAllCallback, BeforeEachCallback, AfterEachCallback, ParameterResolver {

    static final String ARTIFACT = "java-docs-tests";

    /** The one call a snippet must never make against a server this suite was only lent. */
    private static final String KILLS_THE_SERVER = "killServer(";

    private static final ExtensionContext.Namespace NAMESPACE =
            ExtensionContext.Namespace.create(DocumentationArena.class);
    private static final String CASE_KEY = "case";

    /** Sources processed by the suite, including snippets compiled or run with a private fixture. */
    private static final Set<Path> AUDITED = ConcurrentHashMap.newKeySet();

    private final TmuxExtension ordinary = new TmuxExtension();
    private Optional<Identity> lentIdentity = Optional.empty();

    /**
     * Empty when the descriptor is absent, so ordinary command-line use is untouched. Mirrors the
     * activation contract {@code ArenaSupport} gives the example programs.
     */
    static Optional<ServerConfig> config(Map<String, String> environment, @Nullable String socket) {
        String descriptor = environment.get("LIBTMUX_ARENA_DESCRIPTOR");
        if (descriptor == null || descriptor.isEmpty() || socket == null) {
            return Optional.empty();
        }
        String reported = required(environment.get("LIBTMUX_ARENA_ARTIFACT"), "LIBTMUX_ARENA_ARTIFACT");
        if (!ARTIFACT.equals(reported)) {
            throw new IllegalArgumentException("LIBTMUX_ARENA_ARTIFACT does not select " + ARTIFACT);
        }
        return Optional.of(ServerConfig.builder()
                .binary(required(environment.get("LIBTMUX_TMUX_BIN"), "LIBTMUX_TMUX_BIN"))
                .endpoint(ServerEndpoint.socketPath(Path.of(required(socket, "LIBTMUX_SOCKET_PATH"))))
                .build());
    }

    static Optional<ServerConfig> config() {
        return config(System.getenv(), System.getProperty("libtmux.docs.arena.socket"));
    }

    private static String required(@Nullable String value, String name) {
        if (value == null || value.isEmpty()) {
            throw new IllegalArgumentException(name + " is required for arena mode");
        }
        return value;
    }

    @Override
    public void beforeAll(ExtensionContext context) {
        AUDITED.clear();
        lentIdentity = config().map(Identity::read);
    }

    @Override
    public void beforeEach(ExtensionContext context) {
        Optional<ServerConfig> arena = config();
        if (arena.isEmpty()) {
            ordinary.beforeEach(context);
            return;
        }
        Server client = Server.open(arena.orElseThrow());
        Set<String> baseline = sessionIds(client);
        context.getStore(NAMESPACE).put(CASE_KEY, new Case(client, baseline));
    }

    @Override
    public void afterEach(ExtensionContext context) {
        if (config().isEmpty()) {
            ordinary.afterEach(context);
            return;
        }
        Case current = context.getStore(NAMESPACE).get(CASE_KEY, Case.class);
        if (current == null) {
            return;
        }
        try {
            for (String id : sessionIds(current.client())) {
                if (!current.baseline().contains(id)) {
                    current.client().cmd("kill-session", "-t", id);
                }
            }
        } finally {
            current.client().close();
        }
    }

    @Override
    public boolean supportsParameter(ParameterContext parameter, ExtensionContext context) {
        return ordinary.supportsParameter(parameter, context);
    }

    @Override
    public Object resolveParameter(ParameterContext parameter, ExtensionContext context) {
        Optional<ServerConfig> arena = config();
        if (arena.isEmpty()) {
            return ordinary.resolveParameter(parameter, context);
        }
        if (parameter.getParameter().getType() == Server.class) {
            return Objects.requireNonNull(
                            context.getStore(NAMESPACE).get(CASE_KEY, Case.class), "arena case did not start")
                    .client();
        }
        ServerEndpoint.SocketPath socket =
                (ServerEndpoint.SocketPath) arena.orElseThrow().endpoint();
        return new TmuxSocketPath(socket.path());
    }

    @Override
    public void afterAll(ExtensionContext context) throws Exception {
        if (AUDITED.isEmpty()) {
            // Either the run never activated the arena, or an incomplete contract already refused
            // every case in beforeAll — either way there is nothing this run actually audited.
            return;
        }
        Identity actual = Identity.read(config().orElseThrow());
        if (!actual.equals(lentIdentity.orElseThrow())) {
            throw new IllegalStateException("the lent arena server changed during the documentation run");
        }
        ObjectMapper json = new ObjectMapper();
        for (Path source : new TreeSet<>(AUDITED)) {
            ObjectNode evidence = json.createObjectNode()
                    .put("artifact", ARTIFACT)
                    .put("challenge", actual.challenge())
                    .put("schema", 1)
                    .put("server_pid", actual.pid())
                    .put("socket_path", actual.socket())
                    .put("source", source.toString());
            System.out.println("LIBTMUX_ARENA_EVIDENCE=" + json.writeValueAsString(evidence));
        }
    }

    private record Identity(String challenge, long pid, String socket) {
        static Identity read(ServerConfig lent) {
            ServerEndpoint.SocketPath requested = (ServerEndpoint.SocketPath) lent.endpoint();
            try (Server client = Server.open(lent)) {
                String challenge = client.globalOptions()
                        .get("@libtmux_arena_challenge")
                        .filter(value -> !value.isEmpty())
                        .orElseThrow(() -> new IllegalStateException("arena challenge is missing"));
                long pid = Long.parseLong(client.expand("#{pid}"));
                String actual = client.expand("#{socket_path}");
                if (!requested.path().toString().equals(actual)) {
                    throw new IllegalStateException("arena server socket does not match the requested socket");
                }
                return new Identity(challenge, pid, actual);
            }
        }
    }

    /** Records that a case for {@code source} ran, so evidence is emitted for what the run audited. */
    static void audited(Path source, Optional<ServerConfig> arena) {
        if (arena.isPresent()) {
            AUDITED.add(source);
        }
    }

    /**
     * Refuses a snippet that would stop a server the arena only lent, reporting it as skipped rather
     * than letting it run. A no-op when the arena is not active.
     */
    static void refuseIfStopsTheServer(Snippet snippet, Optional<ServerConfig> arena) {
        if (arena.isPresent() && snippet.code().contains(KILLS_THE_SERVER)) {
            Assumptions.assumeTrue(false, snippet.where() + " stops a server this suite does not own");
        }
    }

    private static Set<String> sessionIds(Server server) {
        return new HashSet<>(server.cmd("list-sessions", "-F", "#{session_id}").stdout());
    }

    /** One case's lent-server client and the session ids that existed before it ran. */
    private record Case(Server client, Set<String> baseline) {}

    /**
     * A snippet whose claim is about state only a server nothing else has touched can promise — its
     * own session's exact name, a count taken across the whole server, or the like — which a server
     * already holding the supervisor's session cannot give it.
     *
     * @param file the document the snippet came from, matching {@link Snippet#file()}
     * @param line the line its fence opened on, matching {@link Snippet#line()}
     * @param reason what it asserts that a shared server cannot promise
     */
    record Exemption(Path file, int line, String reason) {
        String where() {
            return file + ":" + line;
        }
    }

    /**
     * Snippets that need a fresh server's exact state rather than the arena's lent, shared one:
     * discovered once, by running the arena end to end and reading which cases failed for exactly
     * that reason. {@link DocumentationArenaTest} proves every entry still names a real snippet.
     */
    static final List<Exemption> NEEDS_A_FRESH_SERVER = List.of(
            new Exemption(Path.of("README.md"), 150, "asserts the exact session name"),
            new Exemption(Path.of("README.md"), 280, "sends input to the first session on the server"),
            new Exemption(Path.of("README.md"), 439, "opens and splits a window without a target session"),
            new Exemption(Path.of("README.md"), 560, "opens windows without a target session"),
            new Exemption(Path.of("libtmux/README.md"), 129, "asserts the exact session name"),
            new Exemption(Path.of("libtmux/README.md"), 153, "creates a window in the first session on the server"),
            new Exemption(Path.of("libtmux/README.md"), 205, "opens windows without a target session"),
            new Exemption(Path.of("libtmux/README.md"), 231, "sets options on the first session on the server"),
            new Exemption(Path.of("libtmux/README.md"), 342, "asserts the first session's exact name and window count"),
            new Exemption(Path.of("libtmux/README.md"), 362, "asserts the complete session list"),
            new Exemption(Path.of("libtmux/README.md"), 412, "opens a window without a target session"),
            new Exemption(Path.of("libtmux/README.md"), 434, "asserts the first session's exact name and window count"),
            new Exemption(Path.of("libtmux-jackson/README.md"), 93, "asserts the exact pane count"),
            new Exemption(Path.of("libtmux-junit5/README.md"), 112, "asserts the exact session count and name"),
            new Exemption(Path.of("libtmux-junit5/README.md"), 121, "asserts the exact session count"),
            new Exemption(Path.of("libtmux-junit5/README.md"), 134, "asserts the exact socket root"),
            new Exemption(Path.of("libtmux-workspace/README.md"), 129, "asserts the exact session count and name"),
            new Exemption(Path.of("docs/guide/batching-and-chaining.md"), 25, "opens windows without a target session"),
            new Exemption(
                    Path.of("docs/guide/batching-and-chaining.md"),
                    77,
                    "opens and splits a window without a target session"),
            new Exemption(Path.of("docs/guide/filtering.md"), 7, "asserts the exact window count"),
            new Exemption(
                    Path.of("docs/guide/getting-started.md"), 158, "asserts the first session's exact window count"),
            new Exemption(Path.of("docs/guide/getting-started.md"), 213, "opens windows without a target session"),
            new Exemption(
                    Path.of("docs/guide/getting-started.md"),
                    234,
                    "opens and splits a window without a target session"),
            new Exemption(
                    Path.of("docs/guide/getting-started.md"), 291, "starts a second server beside the fixture socket"),
            new Exemption(
                    Path.of("docs/guide/options-and-hooks.md"), 21, "asserts a session with no options set on it yet"),
            new Exemption(
                    Path.of("docs/guide/snapshots-and-handles.md"), 85, "renames the first session on the server"),
            new Exemption(
                    Path.of("docs/guide/snapshots-and-handles.md"),
                    149,
                    "asserts the exact session name and pane coordinates"),
            new Exemption(
                    Path.of("docs/guide/testing.md"), 27, "asserts the exact session count, name and socket root"));

    /** The listed reason for {@code snippet}, so a case can be told why it does not borrow. */
    static Optional<Exemption> exemptionFor(Snippet snippet) {
        return NEEDS_A_FRESH_SERVER.stream()
                .filter(exemption -> exemption.file().equals(snippet.file()) && exemption.line() == snippet.line())
                .findFirst();
    }
}
