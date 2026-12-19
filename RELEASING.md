# Releasing

Releases are numbered `0.1.N`: `0.1.0`, then `0.1.1`, `0.1.2` and so on, each
incrementing `N`. No release carries an `-alpha` or other prerelease qualifier
unless the maintainer asks for one. The `0.0.1-alpha.N` releases stay on Maven
Central as they were published. Gates 1 and 2 below are done, so cutting a
release is a tag, a green run on the tagged commit, and someone pressing publish
in the Central Portal.

## Versions

Cut a release by tagging the commit, with a `v` before the version:

```console
$ git tag v0.1.N && git push origin v0.1.N
```

A tag push takes the version from the tag. To run the workflow manually, select
the existing release tag and supply its version in the workflow input. Both
paths refuse a snapshot or a version outside the supported release format.
The workflow then stages one Central Portal deployment for every module. The
maintainer publishes the deployment by hand in the Portal, as in the last step
of [the order below](#the-order-to-do-this-in).

Write the qualifier, if there ever is one, after a hyphen: `0.1.0-rc.1`, never
`0.1.0.rc.1`. Maven treats a version that does not match
`major[.minor[.increment]][-qualifier]` as one long qualifier string, and then
nothing orders the way it looks like it should.

### `libtmuxVersion` and `libtmuxApiBaseline`

Two properties in `gradle.properties` name versions, and they answer different
questions.

- **`libtmuxVersion`** is the version this checkout is building toward. It
  always ends in `-SNAPSHOT`, as in `0.1.N-SNAPSHOT`, and a snapshot sorts below
  the release it precedes. The release workflow overrides it with the version
  taken from the tag, so nothing is ever committed with a release version in
  it. The `Tag v0.1.N` commit sets it to the `-SNAPSHOT` of the version being
  tagged, and moves the documented install pins to match, because
  `DocumentationFactsTest` checks them against it.
- **`libtmuxApiBaseline`** is the last version actually published. The core's
  API-diff gate compares every change against that jar, not against
  `libtmuxVersion`. It stays on the previous release while the next one is being
  prepared, and is bumped by hand only after the new release is published.

So on the `0.1.N` line, while `0.1.2` is being prepared, `libtmuxVersion` is
`0.1.2-SNAPSHOT` and `libtmuxApiBaseline` is `0.1.1`.

### Run the published launchers

After the Central release is visible, set `version` to the version just
published. Check that JBang selects each entry point in a headless shell:

```console
$ jbang run "io.github.libtmux:libtmux-workspace-cli:$version" --help \
    </dev/null
```

```console
$ jbang run "io.github.libtmux:libtmux-mcp:$version" </dev/null
```

The CLI prints its help. The MCP server consumes EOF and exits successfully.
A main-class chooser on either path means a headless client cannot start the
published artifact using its coordinate alone.

### The changelogs

The root `CHANGELOG.md` and the `CHANGELOG.md` of each published module are
dated together. The `Tag v0.1.N` commit renames `## Unreleased` in every one of
them to the version heading and keeps an empty `## Unreleased` above it; a
module with nothing under the new heading says ``No entries for `<module>`.``
Each jar carries its module's file, and
[`scripts/verify-staged-release`](scripts/verify-staged-release/README.md)
refuses a staged jar without it.

## Gate 1 — own the namespace — **done**

`io.github.libtmux` is verified on the Central Portal, against the `libtmux`
organisation. Kept here because it is the step nobody remembers a year later.

The group is `io.github.libtmux`, which Central verifies through GitHub rather
than through DNS. There is nothing to change in a zone file: you prove control of
the account by creating a repository named after the verification key.

1. Sign in at [central.sonatype.com](https://central.sonatype.com/) and add the
   namespace `io.github.libtmux`.
2. Copy the verification key it shows.
3. Create a **public** repository in the `libtmux` organisation whose name is
   exactly that key:

   ```console
   $ gh repo create libtmux/<verification-key> --public
   ```

4. Press **Verify Namespace**. It resolves in about a minute.
5. Delete the repository once the namespace shows **Verified**.

Two things worth knowing:

- **Signing in with GitHub grants `io.github.<your-username>` automatically, and
  only that one.** An organisation namespace like `io.github.libtmux` is never
  automatic — it always needs the key repository, in the organisation, public.
- **A domain namespace is the other option and is not better here.** Owning
  `git-pull.com` would allow `com.git-pull` via a DNS TXT record, but the group
  is the name every consumer writes down, and it should name the project rather
  than the person who happened to register a domain.

## Gate 2 — a signing key CI can use — **done**

What was done, recorded because a key outlives the memory of setting one up:

- **Key** `D6B3443B2E8F467A7CEC14BF3FACCB0FE2F4C97B`, uid `libtmux`. The fingerprint
  is the whole identity that matters here, and it is public by construction —
  keyservers serve it and every signature carries it.
- **It carries a passphrase**, so this repository is on the four-secret path
  described below, `SIGNING_PASSWORD` included.
- **Published to both keyservers.** `keyserver.ubuntu.com` serves it complete.
  `keys.openpgp.org` serves the key but strips the user id, which is its policy
  until the verification email is answered — a fetch from there returns a key
  `gpg --import` skips for having no user id. That does not affect validation,
  which checks the signature rather than the name attached to it.

Central rejects unsigned artifacts, and that has not changed. Sonatype is rolling
out Sigstore alongside PGP, but a missing Sigstore signature does not block a
publish and PGP is not going away — an invalid Sigstore signature will eventually
block one, which is a reason to leave it alone rather than to rely on it.

**There is no OIDC.** The Central Portal API documents one authentication method:
a user token, base64-encoded into an `Authorization` header. There is no trusted
publishing, no workload identity federation, and no way to exchange a GitHub
Actions identity for a Portal credential. Every comparable project checked here
does the same thing — the MCP Java SDK, Conductor and OpenMetadata all carry a
token and a key as repository secrets. Where `id-token: write` appears in a Java
release workflow it is for build attestations, not for Central.

So the credentials are long-lived secrets, and the question worth asking is how
few of them there can be.

### Three secrets, or four

A passphrase on the signing key is optional, and the plugin only wants
`signingInMemoryKeyPassword` if the key has one.

| | secrets | when it makes sense |
| --- | --- | --- |
| **key with no passphrase** | 3 | a key made for this repository and nothing else, revocable on its own |
| key with a passphrase | 4 | a key that also lives somewhere else, where the passphrase is a second factor |

A passphrase stored in the same secret store as the key it protects adds very
little, so a dedicated release key without one is the reasonable default. Use a
passphrase if the key has a life outside CI.

```console
$ gpg --quick-generate-key "libtmux <you@example.com>" rsa4096 sign 2y
```

Publish the public half where Central looks. It checks `keyserver.ubuntu.com`,
`keys.openpgp.org` and `pgp.mit.edu` — and since the SKS network was deprecated
those no longer sync with each other, so send it to more than one rather than
trusting propagation. `pgp.mit.edu` is the least reliable of the three.

```console
$ gpg --keyserver keyserver.ubuntu.com --send-keys <FINGERPRINT>
```

```console
$ gpg --keyserver keys.openpgp.org --send-keys <FINGERPRINT>
```

Use the **full fingerprint**, not a short key id. Then prove it arrived, because a
key Central cannot fetch fails the deployment and a key nobody can fetch later
makes every signature unverifiable:

```console
$ gpg --keyserver keyserver.ubuntu.com --recv-keys <FINGERPRINT>
```

`keys.openpgp.org` stores the key immediately but strips the user id until you
answer its verification email, so the key is servable and unattributed until you
do.

Export the private half in the ASCII form a secret can hold:

```console
$ gpg --armor --export-secret-keys <FINGERPRINT> > /tmp/libtmux-signing.asc
```

| secret | value |
| --- | --- |
| `SIGNING_KEY` | the contents of the exported `.asc` |
| `SIGNING_PASSWORD` | the passphrase — **omit entirely if the key has none** |
| `CENTRAL_PORTAL_USERNAME` | from central.sonatype.com/usertoken |
| `CENTRAL_PORTAL_PASSWORD` | the token's password half |

```console
$ gh secret set SIGNING_KEY < /tmp/libtmux-signing.asc && rm /tmp/libtmux-signing.asc
```

An unset secret reaches a workflow as an **empty string**, not as nothing, and
the publisher does not read blank as absent — it would offer the empty string as
the passphrase and fail to decrypt. The release workflow therefore sets that
variable only when there is a passphrase to set, and the build treats a blank key
as no key.

Two more things that fail a release rather than a build:

- **Sign with the primary key.** Some tools sign with a subkey by default, and
  Central verifies against the primary.
- **Watch the expiry.** An expired key fails validation, and `2y` above is a
  choice, not a default. Extending it with `gpg --edit-key` is not enough on its
  own: keyservers do not pick the extension up, so send the key again.

### Can an existing key be used — a Keybase one, say?

Yes, with two conditions, and it is still usually the wrong choice.

A Keybase PGP key is an ordinary OpenPGP key and exports like any other
(`keybase pgp export -s`). But **Keybase's own keyserver is not one Central
checks**, so the public half has to go to `keyserver.ubuntu.com` or
`keys.openpgp.org` regardless — being on Keybase buys nothing here. Keybase also
generates with a passphrase, which puts you on the four-secret path.

The stronger objection is what the key is *for*. A release key ends up in a
repository secret, usable by anything that can run a workflow. An identity key —
one that signs commits, or proves accounts — should not be in that position. A
key minted for this repository can be revoked without touching anything else,
which is the whole argument for a dedicated one.

A Portal token is not an OSSRH token. OSSRH reached end of life on 30 June 2025,
and anything naming `oss.sonatype.org` describes a service that no longer exists.

## Gate 3 — an environment the secrets live behind

`release.yml` conditions its publish job on `environment: release`, and
already refuses to run except from a `v*` tag. That check does not protect the
four secrets themselves: a repository secret is
readable by any workflow this repository runs, and a workflow-level `if:` is
a text file, not a boundary GitHub enforces. Protecting the secrets is a
setting on the environment, and creating it is a step no workflow file can
perform for itself.

1. Open **Settings → Environments → New environment**, name it `release`.
2. Under **Deployment protection rules**, add a **required reviewer** — this
   repository's owner is enough. A publish then pauses for that approval
   before the job starts, however it was triggered.
3. Under **Deployment branches and tags**, choose **Selected branches and
   tags** and add the tag pattern `v*`. A run from any other ref is refused by
   GitHub before the job starts, not just by the workflow's own `if:`.
4. Move `SIGNING_KEY`, `SIGNING_PASSWORD`, `CENTRAL_PORTAL_USERNAME`, and
   `CENTRAL_PORTAL_PASSWORD` from **Settings → Secrets and variables →
   Actions → Repository secrets** into this environment's own secrets, then
   delete the repository-level copies. A repository secret is in scope for
   every workflow in this repository; an environment secret is in scope only
   for a job that names the environment: `publish` in `release.yml`.

Not done. Until it is, the workflow-level `if:` conditions are the only
gate, and they are not a substitute for this.

## The plugin, already wired

`com.vanniktech.maven.publish` is applied by `libtmux.publication`. Sonatype
ships no first-party Gradle plugin, and this one talks to the Portal API
directly.

Its own API records how thoroughly OSSRH is gone: version 0.37 dropped the
`SonatypeHost` parameter entirely, because there is no longer another host to
choose. Anything written against `oss.sonatype.org` — `gradle-nexus/publish-plugin`
included — targets a service that no longer exists.

Two behaviours worth knowing:

- **Signing is conditional.** It is enabled only when `signingInMemoryKey` is
  present, so `publishToMavenLocal` works on a machine with no key. That is how
  a publication gets checked before anything reaches Central.
- **`automaticRelease` is false.** The upload lands as a *pending deployment*.
  Someone has to open the Portal and publish it. A pending deployment can be
  dropped; a released one can never be unpublished.

## The order to do this in

1. ~~Verify the namespace~~ — everything else is blocked on it, and it costs one
   public repository and a minute. **Done.**
2. ~~Create and publish the signing key.~~ **Done.**
3. ~~Add the secrets.~~ **Done** — all four.
4. Create the `release` environment and move the four secrets into it, per
   [Gate 3](#gate-3--an-environment-the-secrets-live-behind). **Not done.**
5. Dry-run locally, which needs no key and no token:
   `./gradlew publishToMavenLocal -PlibtmuxVersion=0.1.N`.
6. Wait for CI to pass on the `Tag v0.1.N` commit, then tag it. The Release
   workflow refuses a commit without a passing CI run and runs the whole tmux
   matrix itself (or reuses a verified full-scope run already completed for
   that exact commit), then stages, verifies, uploads, and attests every
   published jar and the BOM pom. The attestation names the commit and workflow
   that built them. A release refused for a run still in progress is started
   again from the Actions tab once it has passed.
7. Open [the Portal](https://central.sonatype.com/publishing/deployments) and
   publish the deployment, or drop it.
8. Bump `libtmuxApiBaseline` in `gradle.properties` to the version just
   released, in a follow-up commit once the deployment is published. The core's
   API-diff gate compares every later change against that property, not against
   `libtmuxVersion`, so the next round of development starts measured against
   what was actually shipped. Update that version's checksums in
   `gradle/verification-metadata.xml` in the same commit. Move the entries under
   `MIGRATION.md`'s `## Next release` beneath a heading for the version they
   shipped in, so the gate starts the next round from an empty section.

## Scala facade

The Scala facades publish from the same tag, in the same deployment, at the
same version as the Java artifacts: `libtmux-scala_3`, `libtmux-scala-cats_3`
and `libtmux-scala-ox_3`, each suffixed with the Scala binary version it was
compiled for. Nothing about them is a separate step.
