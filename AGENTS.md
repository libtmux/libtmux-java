# Agent instructions

Follow the existing project conventions and keep changes narrowly scoped to
what was asked for.

These hold for every change, whatever it touches:

- Make the smallest coherent change that solves the verified problem; keep
  unrelated cleanup out of it.
- Reuse an existing type, helper, or test before adding a new one.
- Keep new API package-private until a caller outside the package needs it.
- Add a file only for a durable boundary — a distinct responsibility,
  independent reuse, or splitting an oversized type — never for a single-use
  helper or a one-line re-export.
- A passing gate is evidence only once it has been shown capable of failing.
  Pair a new test with a deliberate break that proves it bites.
- Every tmux server this project starts belongs under `/tmp/libtmux-java-test/`
  or `/tmp/libtmux-java-dev/` — never a bare `/tmp/libtmux-…`. Other tools and
  other libtmux ports may use that prefix on any given machine, and this
  project's own servers are only safe to find and reap by their exact root.
  `.github/CONTRIBUTING.md` explains what goes wrong when they share.

## Which policy applies

This file routes; it does not restate. Read the policy that governs the change
being made:

- Documentation and user-facing prose — `README.md`, `CHANGELOG.md` (the root
  file and the one beside each module), release notes, commit messages, CLI and
  help text, API documentation, and source comments:
  [`.github/WRITING.md`](.github/WRITING.md)
- Support scripts: what may stay, their language, layout and checks:
  [`.github/SCRIPTS.md`](.github/SCRIPTS.md). The commands that run the checks
  are in [`.github/CONTRIBUTING.md`](.github/CONTRIBUTING.md#checking-the-scripts).
- Contribution workflow, building, testing, and pull requests:
  [`.github/CONTRIBUTING.md`](.github/CONTRIBUTING.md)
- Design, planning, and pull request review decisions: [REVIEW.md](REVIEW.md)
- Reporting a vulnerability:
  [GitHub security advisories](https://github.com/libtmux/libtmux-java/security/advisories/new)
- Cutting a release: [`RELEASING.md`](RELEASING.md)

## Java typing and error handling

Express contracts on JDK 25 with JSpecify `@NullMarked` packages (enforced by
NullAway and Error Prone), Java records and sealed hierarchies, `Optional<T>`
for absent lookup results, and `AutoCloseable` resource lifecycles
(`Server.start` with `try`-with-resources) while matching the observable tmux
semantics the ports document at [libtmux.org](https://libtmux.org) across Java,
Kotlin, Scala, and Clojure bindings. Keep `io.github.libtmux.internal`
unexported in `module-info.java` and keep `libtmux` free of runtime
dependencies.

Surface tmux and validation failures through typed
`io.github.libtmux.exception` domain exceptions documented in `@throws`. Do not
swallow exceptions in empty `catch` blocks, widen typed contracts to `Object`,
or add `@SuppressWarnings` annotations solely to silence Error Prone, NullAway,
`javac`, Kotlin, Scala, or Clojure diagnostics instead of fixing the cause.
