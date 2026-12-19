package io.github.libtmux;

import io.github.libtmux.transport.OperationObserver;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import kotlin.annotations.jvm.ReadOnly;
import org.jspecify.annotations.Nullable;

/**
 * What a server needs to know before it runs anything: which tmux, which server, which config.
 *
 * <p>Deliberately a builder-built class rather than a record. tmux keeps growing flags, and a
 * record's canonical constructor is public API: every field added later would break both source and
 * binary compatibility for anyone who had constructed one.
 *
 * <p>Nothing here contacts tmux. A config can be built, stored and compared on a machine that has
 * no tmux installed. The one thing it reads is the process environment, once, when a config with no
 * endpoint is built: see {@link Builder#endpoint}.
 */
public final class ServerConfig {

    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);
    private static final int DEFAULT_CONCURRENT_COMMANDS = 4;

    private final String binary;
    private final ServerEndpoint endpoint;
    private final @Nullable Path configFile;
    private final Duration defaultTimeout;
    private final boolean force256Colors;
    private final OperationObserver observer;
    private final int maxConcurrentCommands;

    private ServerConfig(Builder builder, ServerEndpoint endpoint) {
        this.binary = builder.binary;
        this.endpoint = endpoint;
        this.configFile = builder.configFile;
        this.defaultTimeout = builder.defaultTimeout;
        this.force256Colors = builder.force256Colors;
        this.observer = builder.observer;
        this.maxConcurrentCommands = builder.maxConcurrentCommands;
    }

    /** A builder holding the documented defaults. */
    public static Builder builder() {
        return new Builder();
    }

    /** The tmux executable, resolved on {@code PATH} unless it is an absolute path. */
    public String binary() {
        return binary;
    }

    /**
     * The binary as a path, resolved the way this process resolves it.
     *
     * <p>What to write into a command a pane will run. A pane resolves a bare name against the
     * user's {@code PATH} rather than this process's, and a tmux client built from a different
     * release than the server it reaches is dropped rather than served. Falls back to the name when
     * nothing on {@code PATH} matches, which leaves the caller no worse off.
     */
    public String binaryPath() {
        if (binary.contains(File.separator)) {
            return binary;
        }
        String search = System.getenv("PATH");
        if (search == null) {
            return binary;
        }
        for (String entry : search.split(File.pathSeparator, -1)) {
            if (entry.isEmpty()) {
                continue;
            }
            Path candidate = Path.of(entry, binary);
            if (Files.isExecutable(candidate)) {
                return candidate.toString();
            }
        }
        return binary;
    }

    /** Which tmux server to talk to, as chosen when this config was built. */
    public ServerEndpoint endpoint() {
        return endpoint;
    }

    /** The config file tmux should read, if the caller pinned one. */
    public Optional<Path> configFile() {
        return Optional.ofNullable(configFile);
    }

    /** How long a request waits when the caller does not say. */
    public Duration defaultTimeout() {
        return defaultTimeout;
    }

    /** Whether tmux clients advertise 256-color support regardless of terminal detection. */
    public boolean force256Colors() {
        return force256Colors;
    }

    /** Where each command's report goes. {@link OperationObserver#NONE} until a caller sets one. */
    public OperationObserver observer() {
        return observer;
    }

    /**
     * The argv prefix every command on this server begins with: the binary, {@code -u}, optional color flag, the server
     * selection, and the config file if one was pinned.
     *
     * <p>{@code -u} says this client reads UTF-8. Without it tmux decides from {@code LC_ALL},
     * {@code LC_CTYPE} and {@code LANG}, and a client it judges not to be UTF-8 has every non-ASCII
     * character in every reply replaced with {@code _} before it is sent — so a session named
     * {@code café} reads back as {@code caf_}, and a pane's directory becomes a path that does not
     * exist. The flag is in tmux's option string on every supported release.
     *
     * <p>Deliberately the flag rather than {@code LC_ALL} in the child's environment, which would
     * reach the same conclusion and then be inherited by every pane the server spawns from this
     * client.
     */
    @ReadOnly
    public List<String> endpointCommand() {
        List<String> command = new ArrayList<>(7);
        command.add(binary);
        command.add("-u");
        if (force256Colors) command.add("-2");
        command.addAll(endpoint.flags());
        if (configFile != null) {
            command.add("-f");
            command.add(configFile.toString());
        }
        return Collections.unmodifiableList(command);
    }

    /**
     * How many tmux commands {@link Server#open} lets run at once; more wait their turn.
     *
     * <p>A coroutine dispatcher or effect pool that runs blocking calls for this server gains nothing
     * from more threads than this: the rest would only wait for admission.
     */
    public int maxConcurrentCommands() {
        return maxConcurrentCommands;
    }

    /** A builder holding every choice this config made. */
    public Builder toBuilder() {
        Builder builder = new Builder();
        builder.binary = binary;
        builder.endpoint = endpoint;
        builder.configFile = configFile;
        builder.defaultTimeout = defaultTimeout;
        builder.force256Colors = force256Colors;
        builder.observer = observer;
        builder.maxConcurrentCommands = maxConcurrentCommands;
        return builder;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof ServerConfig that
                && binary.equals(that.binary)
                && endpoint.equals(that.endpoint)
                && Objects.equals(configFile, that.configFile)
                && defaultTimeout.equals(that.defaultTimeout)
                && force256Colors == that.force256Colors
                && observer.equals(that.observer)
                && maxConcurrentCommands == that.maxConcurrentCommands;
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                binary, endpoint, configFile, defaultTimeout, force256Colors, observer, maxConcurrentCommands);
    }

    @Override
    public String toString() {
        return "ServerConfig[binary="
                + binary
                + ", endpoint="
                + endpoint
                + (configFile == null ? "" : ", configFile=" + configFile)
                + ", defaultTimeout="
                + defaultTimeout
                + ", force256Colors="
                + force256Colors
                + (observer.equals(OperationObserver.NONE) ? "" : ", observer=" + observer)
                + ", maxConcurrentCommands="
                + maxConcurrentCommands
                + "]";
    }

    /** Collects the choices; {@link #build()} checks them. */
    public static final class Builder {

        private String binary = "tmux";
        private @Nullable ServerEndpoint endpoint;
        private @Nullable Path configFile;
        private Duration defaultTimeout = DEFAULT_TIMEOUT;
        private boolean force256Colors;
        private OperationObserver observer = OperationObserver.NONE;
        private int maxConcurrentCommands = DEFAULT_CONCURRENT_COMMANDS;

        private Builder() {}

        /** Sets the tmux executable. */
        public Builder binary(String binary) {
            this.binary = Objects.requireNonNull(binary, "binary");
            return this;
        }

        /**
         * Sets which server to talk to, which takes precedence over the environment.
         *
         * <p>Without it, {@link #build()} reads {@code LIBTMUX_SOCKET_PATH} and
         * {@code LIBTMUX_SOCKET} through {@link ServerEndpoint#fromEnvironment}, and passes tmux no
         * socket when neither is set.
         */
        public Builder endpoint(ServerEndpoint endpoint) {
            this.endpoint = Objects.requireNonNull(endpoint, "endpoint");
            return this;
        }

        /** Pins the config file tmux reads, which is how a test isolates itself from a user's own. */
        public Builder configFile(Path configFile) {
            this.configFile = Objects.requireNonNull(configFile, "configFile");
            return this;
        }

        /** Sets the deadline a request gets when the caller does not supply one. */
        public Builder defaultTimeout(Duration defaultTimeout) {
            this.defaultTimeout = Objects.requireNonNull(defaultTimeout, "defaultTimeout");
            return this;
        }

        /** Forces 256-color client support with tmux's {@code -2}; false uses terminal detection. */
        public Builder force256Colors(boolean force256Colors) {
            this.force256Colors = force256Colors;
            return this;
        }

        /** Receives a report after each command. The report names verbs, not arguments. */
        public Builder observer(OperationObserver observer) {
            this.observer = Objects.requireNonNull(observer, "observer");
            return this;
        }

        /**
         * Sets how many tmux commands {@link Server#open} lets run at once, four unless set.
         *
         * @throws IllegalArgumentException if {@code maxConcurrentCommands} is not positive
         */
        public Builder maxConcurrentCommands(int maxConcurrentCommands) {
            if (maxConcurrentCommands < 1) {
                throw new IllegalArgumentException("maxConcurrentCommands is not positive: " + maxConcurrentCommands);
            }
            this.maxConcurrentCommands = maxConcurrentCommands;
            return this;
        }

        /**
         * Builds an immutable config, rejecting choices that could only fail later.
         *
         * <p>A builder that was given no endpoint reads the process environment here, so the
         * config keeps the server it named even if the environment changes afterwards.
         *
         * @throws IllegalArgumentException if a choice would only fail later, including a
         *     {@code LIBTMUX_SOCKET} that is not a socket name
         */
        public ServerConfig build() {
            return build(System.getenv());
        }

        /** {@link #build()} with the environment passed in, so a test needs no process of its own. */
        ServerConfig build(Map<String, String> environment) {
            if (binary.isEmpty()) {
                throw new IllegalArgumentException("binary is empty");
            }
            if (defaultTimeout.isZero() || defaultTimeout.isNegative()) {
                throw new IllegalArgumentException("defaultTimeout is not positive");
            }
            ServerEndpoint chosen = endpoint != null ? endpoint : ServerEndpoint.fromEnvironment(environment);
            return new ServerConfig(this, chosen);
        }
    }
}
