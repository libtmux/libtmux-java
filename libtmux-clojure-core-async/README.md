<!-- libtmux-logo -->
<div align="center">
  <picture>
    <source srcset="assets/logo.svg" type="image/svg+xml">
    <img src="assets/logo.png" width="128" height="128" alt="libtmux for Clojure">
  </picture>
</div>
<!-- /libtmux-logo -->

<div align="center">

# libtmux-clojure-core-async

Optional [core.async][core-async] integration for
[libtmux-clojure](../libtmux-clojure/README.md). The base façade has no
core.async dependency.

</div>

## Install

Add `io.github.libtmux/libtmux-clojure-core-async` (Maven coordinate
`io.github.libtmux:libtmux-clojure-core-async`) alongside `libtmux-clojure` in
`deps.edn` (see
[Maven Central](https://central.sonatype.com/artifact/io.github.libtmux/libtmux-clojure-core-async)):

```edn
{:deps {io.github.libtmux/libtmux-clojure {:mvn/version "0.1.3-alpha.2"}
        io.github.libtmux/libtmux-clojure-core-async {:mvn/version "0.1.3-alpha.2"}}}
```

To build from a `libtmux-java` checkout instead, install the modules into your
local Maven repository:

```console
$ ./gradlew \
    :libtmux:publishToMavenLocal \
    :libtmux-clojure:publishToMavenLocal \
    :libtmux-clojure-core-async:publishToMavenLocal
```

Use the [Clojure consumer setup][program] for the matching `deps.edn` and its
`:core-async` alias. To share the default local Maven repository with Gradle,
omit `:mvn/local-repo` from that file.

## Observe pane output

On JDK 25 or newer with tmux 3.7 or newer, start a private server, watch its
pane, and close the events channel. The terminal channel reports why the
worker stopped.

<!-- clojure-snippet: control -->
```clojure
(require '[clojure.core.async :as async]
         '[libtmux.control :as control]
         '[libtmux.core :as tm]
         '[libtmux.core-async :as adapter]
         '[libtmux.data :as data])

(with-open [server (tm/start! {:binary (System/getProperty "libtmux.tmux"
                                                           "tmux")})]
  (let [session (tm/new-session! server {:name "demo" :command ["/bin/cat"]})
        pane (data/exactly-one (data/panes session))]
    (with-open [^java.lang.AutoCloseable connection
                (control/attach! (:tmux/ref session))
                ^java.lang.AutoCloseable owner (adapter/observe! connection)]
      (tm/send-literal! (:tmux/ref pane) "hello")
      (let [events (adapter/events owner)
            [event _] (async/alts!! [events (async/timeout 5000)])]
        (async/close! events)
        (let [[outcome _] (async/alts!! [(adapter/terminal owner)
                                         (async/timeout 5000)])]
          [(= (:pane/id pane) (:pane/id event))
           (:stream/status event) (:reason outcome)])))))
;; => [true :event :adapter-stopped]
```

## Ownership and backpressure

`observe!` borrows a control connection and owns its subscription, virtual
worker, events channel, and terminal channel. Closing the adapter or its
events channel stops that owned work; it never closes the borrowed connection.

The adapter defaults to an unbuffered events channel. Choose
`:event-capacity` deliberately, account for its one pending event, and inspect
`:gap` values from the upstream subscription separately from adapter loss.
Do not run blocking control I/O in a `go` block.

The [Clojure guide][guide] contains executable control and core.async examples,
including terminal outcomes and shutdown. See this module's
[native API reference][api] for function arities and ownership contracts,
and its [changelog](CHANGELOG.md) for release history.

The [complete core.async program][program] includes imports, a CLI entry point,
the optional dependency alias, private-server setup and cleanup. It closes its
events consumer, reads the terminal outcome, and reuses the borrowed connection.

The `javadoc` classifier of the `libtmux-clojure-core-async` artifact contains
native reference HTML and an offline source browser, generated from the
adapter's var metadata.

[api]: ../docs/guide/clojure-core-async-api.md
[core-async]: https://clojure.github.io/core.async/clojure.core.async.html
[guide]: ../docs/guide/clojure.md
[program]: ../examples/api/README.md#clojure-programs
