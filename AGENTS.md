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

## Additional guidance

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
- Reporting a vulnerability:
  [GitHub security advisories](https://github.com/libtmux/libtmux-java/security/advisories/new)
- Cutting a release: [`RELEASING.md`](RELEASING.md)

## Python typing

Give callers the most precise signature that covers supported behavior. Use
`object` for a parameter only when every value is valid or when the function
accepts unknown input for validation. Narrow unknown values before using them.
Reserve `Any` for an inherently dynamic interface where Python cannot express
the input contract. Explain the reason there and keep unchecked values out of
the rest of the API.

Before weakening a type, inspect real callers and try a precise alternative.
A union can describe known alternatives, a protocol can name the operations a
caller must provide, and a type parameter can preserve the relationship between
an input and its result. Try both a supported call and a plausible misuse with
ty. Check what downstream callers infer, whether the error is understandable,
and whether existing valid calls still work. Never widen a type, cast a value,
or suppress a diagnostic solely to make the checker pass.
