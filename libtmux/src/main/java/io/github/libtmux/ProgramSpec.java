package io.github.libtmux;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import kotlin.annotations.jvm.ReadOnly;
import org.jspecify.annotations.Nullable;

/**
 * What program to run in a pane of its own, and how much of its screen to read back.
 *
 * <p>The executable and its arguments are an argument array, and no shell reads them: a space, a
 * {@code $}, an empty argument and a trailing {@code ;} reach the program as given, and an executable
 * with no arguments is not handed to the default shell as a command line, which is what tmux does
 * with a pane command of one word.
 *
 * <pre>{@code
 * // Given: Server server
 * ProgramSpec spec = ProgramSpec.builder("printf").args("%s\n", "two words", "$HOME").build();
 * ProgramResult result = server.runProgram(spec, Duration.ofSeconds(10));
 * }</pre>
 *
 * <p>tmux starts the program through {@code /usr/bin/env} on the host its server runs on, and through
 * {@code /bin/sh} where {@code env} alone cannot, so that host needs both. The program is given the
 * environment tmux gives a new pane, which is the server's and not the caller's: the server's global
 * environment with tmux's own {@code TERM}, {@code TMUX}, {@code TMUX_PANE} and {@code SHELL} over it.
 * Of the caller's environment only the variables the tmux option {@code update-environment} names are
 * copied, and {@code PATH}, which tmux takes from the command that starts the program. A variable set
 * here comes before all of these.
 *
 * <p>Because the executable, arguments, directory and environment names and values are Java
 * {@link String}s, they carry UTF-8 text (NUL and unpaired surrogates are rejected); arbitrary
 * non-UTF-8 byte sequences cannot be passed. Arguments and environment values can be read from
 * the tmux client's command line, {@code pane_start_command}, and tmux's message log
 * ({@code tmux show-messages}) even after the pane is gone.
 *
 * <p>{@code /bin/sh} can leave out a variable whose name no shell allows, such as
 * {@code spring.profiles.active}. One that is set here arrives all the same, unless the executable's
 * path holds {@code =}. Where {@code /bin/sh} is bash, a warning of its own, such as one about a locale
 * the host lacks, can come before what the program draws.
 *
 * @since 0.1.6
 */
public final class ProgramSpec {

    private static final int DEFAULT_SCREEN_ROWS = 2_000;
    private static final int DEFAULT_SCREEN_BYTES = 1 << 20;

    private final String executable;
    private final List<String> arguments;
    private final @Nullable Path directory;
    private final Map<String, String> environment;
    private final @Nullable Dimensions size;
    private final int screenRows;
    private final int screenBytes;

    private ProgramSpec(Builder builder) {
        this.executable = builder.executable;
        this.arguments = List.copyOf(builder.arguments);
        this.directory = builder.directory;
        this.environment = Collections.unmodifiableMap(new LinkedHashMap<>(builder.environment));
        this.size = builder.size;
        this.screenRows = builder.screenRows;
        this.screenBytes = builder.screenBytes;
    }

    /**
     * A builder for a program with no arguments, tmux's default size, and a screen of 2,000 rows and
     * one mebibyte.
     *
     * @param executable a path, or a name the pane's {@code PATH} resolves
     * @throws IllegalArgumentException if the executable is empty, holds a NUL or an unpaired
     *     surrogate, or starts with {@code -}, which {@code env} could read as an option; name that
     *     file with a path, such as {@code ./-name}
     */
    public static Builder builder(String executable) {
        return new Builder(executable);
    }

    /** The path or name of the program. */
    public String executable() {
        return executable;
    }

    /** The program's arguments, without the executable. */
    @ReadOnly
    public List<String> arguments() {
        return arguments;
    }

    /** Where the program starts, or empty for the directory tmux gives a new session. */
    public Optional<Path> directory() {
        return Optional.ofNullable(directory);
    }

    /** Variables set for the program, in the order they were given. */
    @ReadOnly
    public Map<String, String> environment() {
        return environment;
    }

    /** How big the program's terminal is, or empty for tmux's default. */
    public Optional<Dimensions> size() {
        return Optional.ofNullable(size);
    }

    /** The most rows a screen read returns, newest kept. */
    public int screenRows() {
        return screenRows;
    }

    /** The most UTF-8 bytes a screen read returns, newest rows kept. */
    public int screenBytes() {
        return screenBytes;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof ProgramSpec that
                && executable.equals(that.executable)
                && arguments.equals(that.arguments)
                && Objects.equals(directory, that.directory)
                && environment.equals(that.environment)
                && Objects.equals(size, that.size)
                && screenRows == that.screenRows
                && screenBytes == that.screenBytes;
    }

    @Override
    public int hashCode() {
        return Objects.hash(executable, arguments, directory, environment, size, screenRows, screenBytes);
    }

    @Override
    public String toString() {
        return "ProgramSpec[" + executable + (arguments.isEmpty() ? "" : " +" + arguments.size() + " arguments") + "]";
    }

    private static String sendable(String value, String what) {
        Objects.requireNonNull(value, what);
        if (value.indexOf('\0') >= 0) {
            throw new IllegalArgumentException(what + " holds a NUL, which no argument can carry");
        }
        if (!StandardCharsets.UTF_8.newEncoder().canEncode(value)) {
            throw new IllegalArgumentException(what + " holds an unpaired surrogate, which UTF-8 cannot carry");
        }
        return value;
    }

    /** Collects the choices, each named for what it does rather than for the field it sets. */
    public static final class Builder {

        private final String executable;
        private final List<String> arguments = new ArrayList<>();
        private @Nullable Path directory;
        private final Map<String, String> environment = new LinkedHashMap<>();
        private @Nullable Dimensions size;
        private int screenRows = DEFAULT_SCREEN_ROWS;
        private int screenBytes = DEFAULT_SCREEN_BYTES;

        private Builder(String executable) {
            sendable(executable, "executable");
            if (executable.isEmpty()) {
                throw new IllegalArgumentException("executable is empty");
            }
            if (executable.startsWith("-")) {
                throw new IllegalArgumentException("executable starts with '-', which env could read as an option;"
                        + " name the file with a path, such as ./" + executable);
            }
            this.executable = executable;
        }

        /**
         * Adds arguments, each passed to the program as one argument whatever it holds.
         *
         * <p>tmux takes no command longer than about 16 kB, so a start whose arguments and variables
         * come to more than that fails and leaves nothing behind.
         *
         * @throws IllegalArgumentException if an argument holds a NUL or an unpaired surrogate
         */
        public Builder args(String... arguments) {
            return args(List.of(arguments));
        }

        /**
         * Adds arguments, each passed to the program as one argument whatever it holds.
         *
         * <p>tmux takes no command longer than about 16 kB, so a start whose arguments and variables
         * come to more than that fails and leaves nothing behind.
         *
         * @throws IllegalArgumentException if an argument holds a NUL or an unpaired surrogate
         */
        public Builder args(List<String> arguments) {
            List<String> checked = new ArrayList<>(arguments.size());
            for (String argument : arguments) {
                checked.add(sendable(argument, "argument"));
            }
            this.arguments.addAll(checked);
            return this;
        }

        /**
         * Starts the program in this directory.
         *
         * <p>A directory the program cannot enter ends the run with exit status 125 before the program
         * starts, and the shell prints why.
         *
         * @throws IllegalArgumentException if the path is relative, which names a different directory
         *     to this process and to the tmux server, or holds a NUL or an unpaired surrogate
         */
        public Builder in(Path directory) {
            Objects.requireNonNull(directory, "directory");
            sendable(directory.toString(), "directory");
            if (!directory.isAbsolute()) {
                throw new IllegalArgumentException("directory is relative: " + directory);
            }
            this.directory = directory;
            return this;
        }

        /**
         * Sets one variable in the program's environment.
         *
         * @throws IllegalArgumentException if the name is empty or holds {@code =}, or either holds a
         *     NUL or an unpaired surrogate
         */
        public Builder env(String name, String value) {
            sendable(name, "name");
            if (name.isEmpty() || name.indexOf('=') >= 0) {
                throw new IllegalArgumentException("not a variable name: " + name);
            }
            environment.put(name, sendable(value, "value"));
            return this;
        }

        /** Adds several variables to the program's environment, keeping any already set. */
        public Builder environment(Map<String, String> variables) {
            variables.forEach(this::env);
            return this;
        }

        /**
         * Gives the program's terminal a size.
         *
         * @throws IllegalArgumentException if either side is zero
         */
        public Builder sized(Dimensions size) {
            Objects.requireNonNull(size, "size");
            if (size.width() == 0 || size.height() == 0) {
                throw new IllegalArgumentException("a terminal needs at least one cell: " + size);
            }
            this.size = size;
            return this;
        }

        /**
         * Bounds a screen read to the newest rows.
         *
         * <p>tmux keeps {@code history-limit} rows above the visible ones, 2,000 unless the server
         * says otherwise, so a larger bound returns no more than that, and
         * {@link ProgramScreen#truncated()} says that older rows are missing.
         *
         * @throws IllegalArgumentException if the bound is not positive
         */
        public Builder screenRows(int rows) {
            if (rows <= 0) {
                throw new IllegalArgumentException("rows is not positive: " + rows);
            }
            screenRows = rows;
            return this;
        }

        /**
         * Bounds a screen read to this many UTF-8 bytes, counting one for each row's line break.
         *
         * @throws IllegalArgumentException if the bound is not positive
         */
        public Builder screenBytes(int bytes) {
            if (bytes <= 0) {
                throw new IllegalArgumentException("bytes is not positive: " + bytes);
            }
            screenBytes = bytes;
            return this;
        }

        /** The finished spec. */
        public ProgramSpec build() {
            return new ProgramSpec(this);
        }
    }
}
