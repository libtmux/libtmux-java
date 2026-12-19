package io.github.libtmux;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Describes a terminal application using a literal executable and argument list. */
public final class ProgramSpec {
    private final String executable;
    private final List<String> arguments;
    private final @Nullable Path directory;
    private final Map<String, String> environment;
    private final Dimensions size;

    private ProgramSpec(Builder builder) {
        executable = builder.executable;
        arguments = builder.arguments;
        directory = builder.directory;
        environment = builder.environment;
        size = builder.size;
    }

    /**
     * Describes a program to start, with no arguments and an 80-column, 24-row terminal.
     *
     * @param executable an executable path, or a name looked up in the pane's {@code PATH}
     * @return a builder for the program
     * @throws IllegalArgumentException if the executable is empty, contains NUL, or begins with
     *     {@code -}; use a path such as {@code ./-worker} for a name beginning with {@code -}
     */
    public static Builder builder(String executable) {
        Objects.requireNonNull(executable, "executable");
        if (executable.isEmpty() || executable.startsWith("-")) {
            throw new IllegalArgumentException("expected an executable name or path");
        }
        return new Builder(noNul(executable));
    }

    String executable() {
        return executable;
    }

    List<String> arguments() {
        return arguments;
    }

    @Nullable
    Path directory() {
        return directory;
    }

    Map<String, String> environment() {
        return environment;
    }

    Dimensions size() {
        return size;
    }

    private static String noNul(String value) {
        if (value.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("program arguments and environment cannot contain NUL");
        }
        return value;
    }

    /** Collects the program's arguments and terminal settings. */
    public static final class Builder {
        private final String executable;
        private List<String> arguments = List.of();
        private @Nullable Path directory;
        private Map<String, String> environment = Map.of();
        private Dimensions size = new Dimensions(80, 24);

        private Builder(String executable) {
            this.executable = executable;
        }

        /**
         * Replaces the arguments with an immutable copy in the caller's order.
         *
         * @param arguments arguments passed unchanged, including empty strings
         * @return this builder
         * @throws IllegalArgumentException if an argument contains NUL
         */
        public Builder args(List<String> arguments) {
            this.arguments = arguments.stream().map(ProgramSpec::noNul).toList();
            return this;
        }

        /**
         * Selects the application's working directory.
         *
         * @param directory a directory accessible to tmux, resolved against the JVM working directory
         *     if relative
         * @return this builder
         */
        public Builder in(Path directory) {
            this.directory = Objects.requireNonNull(directory, "directory").toAbsolutePath();
            return this;
        }

        /**
         * Sets the environment overrides, copied from the caller's map.
         *
         * @param environment name-value pairs to set in the pane
         * @return this builder
         * @throws IllegalArgumentException if a name is empty or contains {@code =}, or a name or value
         *     contains NUL
         */
        public Builder environment(Map<String, String> environment) {
            environment.forEach((name, value) -> {
                if (name.isEmpty() || name.contains("=")) {
                    throw new IllegalArgumentException("expected an environment variable name");
                }
                noNul(name);
                noNul(value);
            });
            this.environment = Map.copyOf(environment);
            return this;
        }

        /**
         * Sets the initial terminal dimensions.
         *
         * @param size the terminal's columns and rows
         * @return this builder
         */
        public Builder sized(Dimensions size) {
            this.size = Objects.requireNonNull(size, "size");
            return this;
        }

        /** Returns an immutable specification that may be reused. */
        public ProgramSpec build() {
            return new ProgramSpec(this);
        }
    }
}
