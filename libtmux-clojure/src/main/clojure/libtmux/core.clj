(ns libtmux.core
  "Explicit tmux effects through [[open!]] and [[snapshot!]].
  Captured maps retain opaque Java references; [[libtmux.data]] traverses them locally.

  The functions that act on a server are grouped on [[open!]]. Sessions, windows
  and panes each have a directory below, grouped by what you do with them.

  ### What is on here: sessions

  A session is a captured map with `:session/` keys whose `:tmux/ref` is the Java
  Session. Functions that act on a session take that reference, and functions
  that read a capture take the map. They fall into a few groups:

  **Finding sessions.** [[sessions!]] takes a fresh snapshot and returns every
  captured session, and [[find-session!]] looks one up by exact name and returns
  `nil` when tmux has none. [[snapshot!]] captures sessions with their windows and
  panes, and [[refresh!]] reacquires one session from its reference.

  - Acquire: [[sessions!]], [[find-session!]], [[snapshot!]]
  - Refresh: [[refresh!]]

  **Selecting and comparing.** Filter captured sessions with an ordinary Clojure
  predicate or with [[libtmux.data/matching]], then take the result with
  [[libtmux.data/exactly-one]] or [[libtmux.data/one-or-none]].
  [[libtmux.data/entity-key]] and [[libtmux.data/same-entity?]] compare identities
  without asking tmux, and [[libtmux.data/data]] strips the references to leave
  plain EDN.

  - Filter: [[libtmux.data/matching]], [[libtmux.data/predicate]]
  - Take one: [[libtmux.data/exactly-one]], [[libtmux.data/one-or-none]]
  - Compare: [[libtmux.data/entity-key]], [[libtmux.data/same-entity?]]
  - Plain EDN: [[libtmux.data/data]]

  **Creating, renaming and removing.** [[new-session!]] creates a detached session
  from an options map, rejects unknown keys, and returns a fresh capture of it.
  [[rename!]] renames a session or window, and [[kill!]] removes a session,
  window or pane.

  - Create: [[new-session!]]
  - Rename: [[rename!]]
  - Remove: [[kill!]]

  **Working inside a session.** [[libtmux.data/windows]] and [[libtmux.data/panes]]
  read a session's windows and panes from a capture without asking tmux again, and
  [[libtmux.data/active-window]] and [[libtmux.data/active-pane]] pick the active
  ones. [[new-window!]] adds a window, [[link-window!]] links an existing window
  into the session, and [[move-window!]] moves one to it at an index.

  - Read a capture: [[libtmux.data/windows]], [[libtmux.data/panes]],
    [[libtmux.data/active-window]], [[libtmux.data/active-pane]]
  - Add windows: [[new-window!]], [[link-window!]], [[move-window!]]

  **Clients.** [[switch-client!]] points a client from [[clients!]] at a session.
  [[libtmux.control/attach!]] attaches a control connection to a captured session;
  it needs tmux 3.7 or newer.

  - Switch: [[switch-client!]], [[clients!]]
  - Control: [[libtmux.control/attach!]]

  **Options, hooks, and environment.** [[options!]] reads the options set locally
  on a session, or the effective inherited ones; [[set-option!]] sets an override
  and [[unset-option!]] restores inheritance. [[hooks!]] returns its hooks, which
  [[set-hook!]] replaces, [[append-hook!]] extends and [[unset-hook!]] removes.
  [[environment!]] returns the values and the names marked removed;
  [[set-environment!]] sets a value, [[unset-environment!]] drops the local entry
  so the name is inherited, and [[remove-environment!]] masks the name from new
  processes. [[expand!]] evaluates a tmux format at the session.

  - Options: [[options!]], [[set-option!]], [[unset-option!]]
  - Hooks: [[hooks!]], [[set-hook!]], [[append-hook!]], [[unset-hook!]]
  - Environment: [[environment!]], [[set-environment!]], [[unset-environment!]],
    [[remove-environment!]]
  - Formats: [[expand!]]

  ### What is on here: windows

  A window is a captured map with `:window/` keys, one for each session that
  holds it, so a window linked into two sessions appears twice. Its `:tmux/ref` is
  the Java Window. Functions that act on a window take that reference, and
  functions that read a capture take the map. They fall into a few groups:

  **Finding windows.** [[windows!]] takes a fresh snapshot and returns every
  captured window occurrence. [[libtmux.data/windows]] reads a snapshot's or a
  session's windows without asking tmux again, and [[libtmux.data/active-window]]
  picks a session's active one. [[snapshot!]] captures windows with their panes,
  and [[refresh!]] reacquires one window, keeping its placement.

  - Acquire: [[windows!]], [[snapshot!]]
  - Read a capture: [[libtmux.data/windows]], [[libtmux.data/active-window]]
  - Refresh: [[refresh!]]

  **Selecting and comparing.** Filter captured windows with an ordinary Clojure
  predicate or with [[libtmux.data/matching]], then take the result with
  [[libtmux.data/exactly-one]] or [[libtmux.data/one-or-none]].
  [[libtmux.data/same-entity?]] compares the physical window and
  [[libtmux.data/same-link?]] also its session and index, both without asking
  tmux. [[libtmux.data/data]] strips the references to leave plain EDN.

  - Filter: [[libtmux.data/matching]], [[libtmux.data/predicate]]
  - Take one: [[libtmux.data/exactly-one]], [[libtmux.data/one-or-none]]
  - Compare: [[libtmux.data/entity-key]], [[libtmux.data/link-key]],
    [[libtmux.data/same-entity?]], [[libtmux.data/same-link?]]
  - Plain EDN: [[libtmux.data/data]]

  **Creating, renaming and removing.** [[new-window!]] creates a window in a
  session from an options map, rejects unknown keys, and returns a fresh capture
  of it. [[rename!]] renames a window or session, and [[kill!]] removes a window,
  session or pane.

  - Create: [[new-window!]]
  - Rename: [[rename!]]
  - Remove: [[kill!]]

  **Linking and moving.** [[link-window!]] links a window into a session and
  [[unlink-window!]] removes one placement. [[move-window!]] moves a window to a
  session at an index.

  - Link: [[link-window!]], [[unlink-window!]]
  - Move: [[move-window!]]

  **Selecting, sizing and arranging.** [[select!]] selects a window or pane.
  [[resize!]] sets the cell dimensions of a window or pane, and [[apply-layout!]]
  applies a tmux layout string to a window.

  - Select: [[select!]]
  - Size and layout: [[resize!]], [[apply-layout!]]

  **Panes in a window.** [[libtmux.data/panes]] reads a window's panes from a
  capture without asking tmux again, and [[libtmux.data/active-pane]] picks its
  active one. [[join-pane!]] moves an existing pane into the window.

  - Read a capture: [[libtmux.data/panes]], [[libtmux.data/active-pane]]
  - Move a pane in: [[join-pane!]]

  **Options and hooks.** [[options!]] reads the options set locally on a window,
  or the effective inherited ones; [[set-option!]] sets an override and
  [[unset-option!]] restores inheritance. [[hooks!]] returns its hooks, which
  [[set-hook!]] replaces, [[append-hook!]] extends and [[unset-hook!]] removes.
  [[expand!]] evaluates a tmux format at the window.

  - Options: [[options!]], [[set-option!]], [[unset-option!]]
  - Hooks: [[hooks!]], [[set-hook!]], [[append-hook!]], [[unset-hook!]]
  - Formats: [[expand!]]

  ### What is on here: panes

  A pane is a captured map with `:pane/` keys, one for each window that holds it.
  Its `:tmux/ref` is the Java Pane. Functions that act on a pane take that
  reference, and functions that read a capture take the map. They fall into a few
  groups:

  **Finding panes.** [[panes!]] takes a fresh snapshot and returns every captured
  pane occurrence. [[libtmux.data/panes]] reads the panes of a snapshot, session
  or window from a capture, and [[libtmux.data/active-pane]] picks the active pane
  of a window or session. [[snapshot!]] captures panes with their windows and
  sessions, and [[refresh!]] reacquires one pane, keeping its placement.

  - Acquire: [[panes!]], [[snapshot!]]
  - Read a capture: [[libtmux.data/panes]], [[libtmux.data/active-pane]]
  - Refresh: [[refresh!]]

  **Selecting and comparing.** Filter captured panes with an ordinary Clojure
  predicate or with [[libtmux.data/matching]], then take the result with
  [[libtmux.data/exactly-one]] or [[libtmux.data/one-or-none]].
  [[libtmux.data/same-entity?]] compares the physical pane and
  [[libtmux.data/same-link?]] also its window and session, both without asking
  tmux. [[libtmux.data/data]] strips the references to leave plain EDN.

  - Filter: [[libtmux.data/matching]], [[libtmux.data/predicate]]
  - Take one: [[libtmux.data/exactly-one]], [[libtmux.data/one-or-none]]
  - Compare: [[libtmux.data/entity-key]], [[libtmux.data/link-key]],
    [[libtmux.data/same-entity?]], [[libtmux.data/same-link?]]
  - Plain EDN: [[libtmux.data/data]]

  **Splitting, moving and removing.** [[split-pane!]] splits a pane from an options
  map that picks the direction and size, and returns a fresh capture of the new
  pane. [[join-pane!]] moves an existing pane into a window, and [[kill!]] removes
  a pane.

  - Split: [[split-pane!]]
  - Move: [[join-pane!]]
  - Remove: [[kill!]]

  **Selecting and resizing.** [[select!]] selects a pane or window, and
  [[resize!]] sets the cell dimensions of a pane or window.

  - Select: [[select!]]
  - Size: [[resize!]]

  **Typing into a pane.** [[send-literal!]] sends text as written and
  [[send-keys!]] sends a vector of tmux key names; a completed send does not mean
  the application is ready. [[paste-buffer!]] pastes a buffer that
  [[set-buffer!]] stored.

  - Type: [[send-literal!]], [[send-keys!]]
  - Paste: [[paste-buffer!]]

  **Reading a pane.** [[capture!]] returns a pane's lines, with scrollback when
  `:from` is `:history`. [[await-text!]] waits within a positive Duration for text
  to appear and returns a keyword that names the outcome.
  [[libtmux.control/subscribe!]] observes new output on a control connection, and
  [[expand!]] evaluates a tmux format at the pane.

  - Read: [[capture!]], [[await-text!]]
  - Observe: [[libtmux.control/subscribe!]]
  - Formats: [[expand!]]

  **Options and hooks.** [[options!]] reads the options set locally on a pane, or
  the effective inherited ones; [[set-option!]] sets an override and
  [[unset-option!]] restores inheritance. [[hooks!]] returns its hooks, which
  [[set-hook!]] replaces, [[append-hook!]] extends and [[unset-hook!]] removes.

  - Options: [[options!]], [[set-option!]], [[unset-option!]]
  - Hooks: [[hooks!]], [[set-hook!]], [[append-hook!]], [[unset-hook!]]"
  (:require [libtmux.data :as data])
  (:import [io.github.libtmux Server ServerEndpoint Session Window Pane Client
            ServerLaunch SessionSpec SessionSpec$Builder WindowSpec WindowSpec$Builder
            SplitSpec SplitSpec$Builder CaptureSpec Dimensions Options Environment Hooks BufferInfo
            Program ProgramSpec ProgramExit$Exited ProgramExit$Signalled ProgramExit$TimedOut
            ProgramExit$Unavailable]
           [io.github.libtmux.exception LibTmuxException TargetGoneException ServerUnavailableException
            UnsupportedFeatureException ServerClosedException]
           [io.github.libtmux.exception DispatchException$TimedOut DispatchException]
           [io.github.libtmux.batch BatchResult OperationResult]
           [java.nio.file Path]
           [java.time Duration]))

(def ^:dynamic ^:no-doc *execution-check* nil)

(defn- invalid! [operation]
  (throw (ex-info "Invalid tmux operation arguments"
                  {:tmux/error :tmux/validation :tmux/operation operation
                   :tmux/phase :validation :tmux/dispatch :not-dispatched})))

(defn- require! [operation valid?]
  (when-not valid? (invalid! operation)))

(defn- closed! [operation options schema]
  (require! operation (and (map? options)
                           (every? #(contains? schema %) (keys options))
                           (every? (fn [[k v]] ((get schema k) v)) options)))
  options)

(set! *warn-on-reflection* true)

(defmacro ^:private call [object method classes & args]
  (let [target (gensym "target")]
    `(let [~target ~object]
       (cond
         ~@(mapcat (fn [class]
                     [`(instance? ~class ~target)
                      `(. ~(with-meta target {:tag class}) ~method ~@args)]) classes)
         :else (throw (IllegalArgumentException. "Unexpected typed receiver"))))))

(defn- ref! [operation value classes]
  (require! operation (some #(instance? % value) classes))
  value)

(def ^:private single-effect-operations
  #{:raw :batch :chain :select :kill :link-window :unlink-window :move-window :join-pane
    :resize :apply-layout :send-literal :send-keys :run-shell :detach-client
    :switch-client :set-option :unset-option :set-environment
    :unset-environment :remove-environment :set-hook :append-hook :unset-hook
    :set-buffer :show-buffer :delete-buffer :paste-buffer :buffers
    :signal-channel :capture :expand})

(defn- translate [operation mutation? cause & [composed?]]
  (let [refused? (and (not composed?) (instance? UnsupportedFeatureException cause))
        dispatch (cond
                   refused? :not-dispatched
                   (and (not composed?) (instance? ServerClosedException cause)
                        (or (not mutation?) (single-effect-operations operation)))
                   (case (.name (.outcome ^ServerClosedException cause))
                     "NOT_DISPATCHED" :not-dispatched
                     "COMPLETE" :complete
                     :unknown)
                   (and (not composed?) (single-effect-operations operation)
                        (instance? DispatchException cause))
                   (case (.name (.outcome ^DispatchException cause))
                     "NOT_DISPATCHED" :not-dispatched
                     "COMPLETE" :complete
                     :unknown)
                   :else :unknown)
        kind (cond
               (instance? TargetGoneException cause) :tmux/not-found
               (instance? ServerUnavailableException cause) :tmux/server-unavailable
               (instance? UnsupportedFeatureException cause) :tmux/unsupported-feature
               (instance? DispatchException$TimedOut cause) :tmux/timeout
               (instance? DispatchException cause) :tmux/transport
               (instance? ServerClosedException cause) :tmux/closed
               :else :tmux/failure)]
    (ex-info "tmux operation failed"
             {:tmux/error kind :tmux/operation operation
              :tmux/phase (if refused? :validation :unknown)
              :tmux/dispatch dispatch
              :tmux/effects (if (and mutation? (not= :not-dispatched dispatch))
                              :possible :none)} cause)))

(defn- execute! [operation kind f]
  (io!
   (when (and *execution-check* (not (#{:close :terminate-program} operation)))
     (*execution-check* {:operation operation :kind kind}))
   (try (f)
        (catch LibTmuxException failure
          (throw (translate operation (or (= kind :mutation) (= operation :run-program)) failure)))
        (catch IllegalArgumentException failure
          (if (and (#{:link-window :move-window :join-pane :switch-client} operation)
                   (#{"handles belong to different tmux servers"
                      "handles belong to different tmux server incarnations"}
                    (.getMessage failure)))
            (throw (ex-info "References belong to different tmux servers"
                            {:tmux/error :tmux/validation :tmux/operation operation
                             :tmux/phase :validation :tmux/dispatch :not-dispatched
                             :tmux/effects :none} failure))
            (throw failure)))
        (catch ServerClosedException failure
          (throw (translate operation (or (= kind :mutation) (= operation :run-program)) failure))))))

(defn error-summary
  "Returns fixed error metadata without arguments or cause messages.
  Printing the original exception and its cause chain is not sanitized.
  Use this summary when handling failures from [[new-session!]] or [[batch!]]."
  [failure]
  (select-keys (ex-data failure)
               [:tmux/error :tmux/operation :tmux/phase :tmux/dispatch :tmux/effects]))

(defn- path? [x] (or (string? x) (instance? Path x)))
(defn- path [x] (if (instance? Path x) x (Path/of ^String x (make-array String 0))))
(defn- positive-int? [x] (and (integer? x) (< 0 x Integer/MAX_VALUE)))
(defn- nonnegative-int? [x] (and (integer? x) (<= 0 x Integer/MAX_VALUE)))
(defn- argv? [x] (and (vector? x) (seq x) (every? string? x)))
(defn- environment? [x] (and (map? x) (every? string? (keys x)) (every? string? (vals x))))
(defn- duration? [x] (and (instance? Duration x) (not (.isNegative ^Duration x))
                                (not (.isZero ^Duration x))))

(defn ^Server open!
  "Opens local resources for an explicit `:socket-path` or `:socket-name` endpoint.
  Supply exactly one endpoint. Paths accept String or java.nio.file.Path.
  Optional `:binary` is a command name or path; `:config-file` is a path;
  `:timeout` is a positive java.time.Duration. Unknown keys are rejected.
  Returns a Server for with-open; closing it does not kill tmux.
  Use [[snapshot!]] to acquire state and [[close!]] to release this client.

  #### What is on here

  The functions of `libtmux.core` fall into these groups:

  **Connecting and closing.** [[open!]] returns a Server for one explicit
  `:socket-path` or `:socket-name`, which `with-open` closes. [[close!]]
  releases only that client and never kills tmux. [[start!]] starts a private
  tmux server instead, and closing that Server stops tmux and removes its
  directory. [[libtmux.control/attach!]] attaches a separate control connection
  to a captured session.

  - Open and close: [[open!]], [[start!]], [[close!]]
  - Control: [[libtmux.control/attach!]]

  **Listing everything.** [[snapshot!]] acquires every session, window, pane
  and client as one eager captured graph. [[sessions!]], [[windows!]],
  [[panes!]] and [[clients!]] each take a fresh snapshot and return one
  collection, and a failed acquisition throws. [[refresh!]] reacquires one
  reference. [[libtmux.data/windows]] and [[libtmux.data/panes]] traverse a
  capture locally without asking tmux again.

  - Acquire: [[snapshot!]], [[refresh!]]
  - One collection: [[sessions!]], [[windows!]], [[panes!]], [[clients!]]
  - Traverse a capture: [[libtmux.data/windows]], [[libtmux.data/panes]],
    [[libtmux.data/active-window]], [[libtmux.data/active-pane]]
  - Plain EDN: [[libtmux.data/data]]

  **Finding one thing.** [[find-session!]] looks a session up by exact name and
  returns `nil` when tmux has none. For anything else, filter a capture with an
  ordinary Clojure predicate or with [[libtmux.data/matching]], which takes a
  Java `FilterExpr`, then take the result with [[libtmux.data/exactly-one]],
  which throws for none or several, or [[libtmux.data/one-or-none]], which
  returns `nil` for none and throws for several.

  - By name: [[find-session!]]
  - Filter: [[libtmux.data/matching]], [[libtmux.data/predicate]]
  - Take one: [[libtmux.data/exactly-one]], [[libtmux.data/one-or-none]]

  **Creating and removing.** [[new-session!]], [[new-window!]] and
  [[split-pane!]] each create one thing from an options map, reject unknown
  keys, and return a fresh capture of it. [[kill!]] removes one session, window
  or pane. [[kill-server!]] ends the whole tmux server, which [[close!]] does
  not.

  - Create: [[new-session!]], [[new-window!]], [[split-pane!]]
  - Remove: [[kill!]], [[kill-server!]]

  **Acting on objects.** [[rename!]] renames a session or window and [[select!]]
  selects a window or pane. [[link-window!]], [[unlink-window!]] and
  [[move-window!]] change which session holds a window, and [[join-pane!]] moves
  a pane into a window. [[resize!]] sets cell dimensions and [[apply-layout!]]
  applies a tmux layout string. [[detach-client!]] and [[switch-client!]] act on
  a client from [[clients!]].

  - Rename and select: [[rename!]], [[select!]]
  - Windows and panes: [[link-window!]], [[unlink-window!]], [[move-window!]],
    [[join-pane!]]
  - Size and layout: [[resize!]], [[apply-layout!]]
  - Clients: [[detach-client!]], [[switch-client!]]

  **Typing into panes and reading them.** [[send-literal!]] sends text as
  written and [[send-keys!]] sends a vector of tmux key names; a completed send
  does not mean the application is ready. [[capture!]] returns a pane's lines,
  with scrollback when `:from` is `:history`. [[await-text!]] waits within a
  positive Duration for text in a pane. [[expand!]] evaluates a tmux format at
  the scope of the value it is given.

  - Type: [[send-literal!]], [[send-keys!]]
  - Read: [[capture!]], [[await-text!]]
  - Formats: [[expand!]]

  **Options, hooks, and environment.** [[options!]] reads the options set
  locally on a server, session, window or pane, or the effective inherited ones;
  [[set-option!]] sets an override and [[unset-option!]] restores inheritance.
  [[hooks!]] returns hook names with their ordered command vectors, which
  [[set-hook!]] replaces, [[append-hook!]] extends and [[unset-hook!]] removes.
  [[environment!]] returns the values and the names marked removed;
  [[set-environment!]] sets a value, [[unset-environment!]] drops the local
  entry so the name is inherited, and [[remove-environment!]] masks the name
  from new processes.

  - Options: [[options!]], [[set-option!]], [[unset-option!]]
  - Hooks: [[hooks!]], [[set-hook!]], [[append-hook!]], [[unset-hook!]]
  - Environment: [[environment!]], [[set-environment!]], [[unset-environment!]],
    [[remove-environment!]]

  **Buffers and channels.** [[set-buffer!]] stores literal contents under a
  name, [[show-buffer!]] reads them back and [[delete-buffer!]] removes the
  buffer. [[buffers!]] lists names and byte sizes without reading contents, and
  [[paste-buffer!]] sends one to a pane. [[await-channel!]] waits on a tmux
  channel until [[signal-channel!]] releases it.

  - Buffers: [[buffers!]], [[set-buffer!]], [[show-buffer!]],
    [[delete-buffer!]], [[paste-buffer!]]
  - Channels: [[await-channel!]], [[signal-channel!]]

  **Terminal applications.** [[start-program!]] acquires an owner for a
  literal executable and its arguments. [[program-pane]] exposes its pane.
  [[wait-program!]] observes exit without stopping it, [[terminate-program!]]
  closes the session, and [[run-program!]] starts, observes and closes it.

  - Acquire: [[start-program!]], [[program-pane]]
  - Observe and close: [[wait-program!]], [[terminate-program!]], [[run-program!]]

  **Running a command.** Anything tmux can do that is not above is reachable by
  running a command directly. [[raw!]] runs one tmux argv with no shell and
  returns its exit status and streams, and [[run-shell!]] runs a shell command
  on the server. [[batch!]] runs independent argv commands with explicit
  targets and [[chain!]] runs dependent ones, which share tmux's implicit
  target; failed or skipped commands come back as data, and a transport failure
  throws. [[error-summary]] reduces a thrown failure to fixed metadata, without
  arguments or cause messages.

  - One command: [[raw!]], [[run-shell!]]
  - Several commands: [[batch!]], [[chain!]]
  - Failures: [[error-summary]]"
  [options]
  (closed! :open options {:socket-path path? :socket-name string? :binary string?
                          :config-file path? :timeout duration?})
  (require! :open (= 1 (count (filter #(contains? options %) [:socket-path :socket-name]))))
  (let [endpoint (try
                   (if (:socket-path options)
                     (ServerEndpoint/socketPath (path (:socket-path options)))
                     (ServerEndpoint/namedSocket (:socket-name options)))
                   (catch IllegalArgumentException _ (invalid! :open)))]
   (execute! :open :read
            #(let [builder (Server/builder)]
               (.endpoint builder endpoint)
               (when-let [x (:binary options)] (.binary builder x))
               (when-let [x (:config-file options)] (.configFile builder (path x)))
               (when-let [x (:timeout options)] (.defaultTimeout builder x))
               (.build builder)))))

(defn- ^ServerLaunch server-launch [operation options]
  (closed! operation options {:binary string? :config-file path? :root path? :timeout duration?})
  (let [builder (ServerLaunch/builder)]
    (when-let [x (:binary options)] (.binary builder x))
    (when-let [x (:config-file options)] (.configFile builder (path x)))
    (when-let [x (:root options)] (.root builder (path x)))
    (when-let [x (:timeout options)] (.timeout builder x))
    (.build builder)))

(defn ^Server start!
  "Starts a private tmux server that the returned Server owns.
  The server has a directory of its own, an empty config unless `:config-file` names one,
  and none of the caller's TMUX, TMUX_PANE or LIBTMUX_SOCKET*. Optional `:binary` is a
  command name or path, `:root` a directory to make it under, `:timeout` a positive
  java.time.Duration for startup and shutdown. Unknown keys are rejected.
  Returns a Server for with-open; closing it stops tmux, removes the directory, and
  throws if the server still answers or a program left another one in it.
  Unlike [[open!]], which owns only a client."
  ([] (start! {}))
  ([options]
   (let [launch (server-launch :start options)]
     (execute! :start :mutation #(Server/start launch)))))

(defn- ^ProgramSpec program-spec [operation options]
  (closed! operation options
           {:executable string? :args #(and (vector? %) (every? string? %))
            :directory path? :environment environment? :launch map?
            :size #(and (vector? %) (= 2 (count %)) (every? positive-int? %))})
  (require! operation (string? (:executable options)))
  (try
    (let [builder (ProgramSpec/builder (:executable options))]
      (when-let [args (:args options)] (.args builder args))
      (when-let [directory (:directory options)] (.in builder (path directory)))
      (when-let [environment (:environment options)] (.environment builder environment))
      (when-let [[width height] (:size options)] (.sized builder (Dimensions. (int width) (int height))))
      (.build builder))
    (catch IllegalArgumentException _ (invalid! operation))))

(defn- program-exit [exit]
  (cond
    (instance? ProgramExit$Exited exit)
    {:program/outcome :exited :program/status (.status ^ProgramExit$Exited exit)}
    (instance? ProgramExit$Signalled exit)
    {:program/outcome :signalled :program/signal (.signal ^ProgramExit$Signalled exit)}
    (instance? ProgramExit$TimedOut exit) {:program/outcome :timed-out}
    (instance? ProgramExit$Unavailable exit)
    {:program/outcome :unavailable
     :program/reason (case (.name (.reason ^ProgramExit$Unavailable exit))
                       "SERVER_GONE" :server-gone
                       "PANE_GONE" :pane-gone
                       "PROCESS_REPLACED" :process-replaced
                       "STATUS_MISSING" :status-missing)}))

(defn ^Program start-program!
  "Starts an application and returns its owner for `with-open`.
  Supply `:executable` and optional `:args` vector, `:directory`, `:environment`
  string map and `:size` pair of columns and rows. Arguments pass literally.
  `:launch` takes the options from [[start!]] for a private server. With a server
  argument, the program borrows it and closes only its own session.
  [[program-pane]] gives access to the pane inside the scope."
  ([options]
   (let [spec (program-spec :start-program options)
         launch (server-launch :start-program (get options :launch {}))]
     (execute! :start-program :mutation #(Program/start launch spec))))
  ([server options]
   (let [^Server server (ref! :start-program server [Server])
         spec (program-spec :start-program options)]
     (require! :start-program (not (contains? options :launch)))
     (execute! :start-program :mutation #(Program/start server spec)))))

(defn ^Pane program-pane
  "Returns the original pane for input and [[capture!]] while the owner is open."
  [program]
  (.pane ^Program (ref! :program-pane program [Program])))

(defn wait-program!
  "Observes the original program within a positive Duration.
  Timeout and interruption leave the program under its owner. For a bounded
  [[libtmux.async/submit!]] task, use `:kind :wait`."
  [program timeout]
  (require! :wait-program (duration? timeout))
  (let [^Program program (ref! :wait-program program [Program])]
    (execute! :wait-program :wait #(program-exit (.awaitExit program timeout)))))

(defn run-program!
  "Starts a private program, observes exit, and closes the owner before returning.
  Accepts the options from [[start-program!]] and a positive observation timeout.
  Returns `:program/exit` data and `:program/screen` as visible lines.
  In [[libtmux.async/submit!]], use `:kind :wait`. Cancelling the task waits for cleanup."
  [options timeout]
  (require! :run-program (duration? timeout))
  (let [spec (program-spec :run-program options)
        launch (server-launch :run-program (get options :launch {}))]
    (execute! :run-program :wait
              #(let [result (Program/run launch spec timeout)]
                 {:program/exit (program-exit (.exit result))
                  :program/screen (vec (.screen result))}))))

(defn terminate-program!
  "Closes the owner and its session. As with `with-open`, a borrowed server stays open."
  [program]
  (let [^Program program (ref! :terminate-program program [Program])]
    (execute! :terminate-program :mutation #(.close program))))

(defn snapshot! "Acquires an eager captured graph from an explicit server.
  Traverse one observation with [[libtmux.data/windows]] and [[libtmux.data/panes]]."
  [server]
  (let [^Server server (ref! :snapshot server [Server])]
    (execute! :snapshot :read #(data/from-capture (.captureServer server)))))

(defn sessions! "Acquires captured sessions; acquisition failure throws.
  [[libtmux.data/windows]] traverses each session without another acquisition." [server]
  (:tmux/sessions (snapshot! server)))
(defn windows! "Acquires captured window occurrences.
  [[libtmux.data/panes]] traverses these occurrences without another acquisition." [server]
  (:tmux/windows (snapshot! server)))
(defn panes! "Acquires captured pane occurrences.
  Use [[capture!]] for terminal contents or [[libtmux.data/data]] for detached EDN." [server]
  (:tmux/panes (snapshot! server)))
(defn clients! "Acquires captured clients.
  [[detach-client!]] acts on a selected client reference." [server]
  (:tmux/clients (snapshot! server)))

(defn find-session! "Finds a session by exact name; absence returns `nil`.
  Use [[sessions!]] when the selection needs ordinary Clojure predicates." [server name]
  (require! :find-session (string? name))
  (data/one-or-none (filter #(= name (:session/name %)) (sessions! server))))

(defn- captured-reference [snapshot reference context]
  (let [entries (cond (instance? Server reference) [snapshot]
                      (instance? Session reference) (:tmux/sessions snapshot)
                      (instance? Window reference) (:tmux/windows snapshot)
                      (instance? Pane reference) (:tmux/panes snapshot)
                      (instance? Client reference) (:tmux/clients snapshot))]
    (data/one-or-none
     (filter #(and (= reference (:tmux/ref %))
                   (if (instance? Pane reference)
                     (= (or context (.context (.window ^Pane reference)))
                        (.context (.window ^Pane (:tmux/ref %)))) true)) entries))))

(defn- refresh-reference! [reference & [context]]
  (let [^Server server (if (instance? Server reference) reference (call reference server [Session Window Pane Client]))]
    (captured-reference (data/from-capture (.captureServer server)) reference context)))

(defn refresh!
  "Reacquires an explicit reference, retaining window and pane placement.
  Returns `nil` if that occurrence disappeared; server failure throws.
  Compare identity with [[libtmux.data/same-entity?]]; map equality compares observations."
  [entry]
  (let [reference (ref! :refresh entry [Server Session Window Pane Client])]
    (execute! :refresh :read #(refresh-reference! reference))))

(def ^:private creation-schema
  {:name string? :command argv? :directory path? :environment environment?})

(defn- build-spec [operation options builder schema]
  (closed! operation options schema)
  (require! operation (not (and (:cells options) (:percent options))))
  (require! operation (not (and (:empty? options) (:command options))))
  (try
    (when-let [x (:name options)] (call builder named [SessionSpec$Builder WindowSpec$Builder] x))
    (when-let [x (:window-name options)] (.firstWindowNamed ^SessionSpec$Builder builder x))
    (when-let [x (:command options)]
      (call builder running [SessionSpec$Builder WindowSpec$Builder SplitSpec$Builder]
            (into-array String (if (= 1 (count x))
                                 (into ["/bin/sh" "-c" "exec \"$@\"" "libtmux-clojure"] x)
                                 x))))
    (when-let [x (:directory options)]
      (call builder in [SessionSpec$Builder WindowSpec$Builder SplitSpec$Builder] (path x)))
    (when-let [x (:environment options)]
      (call builder environment [SessionSpec$Builder WindowSpec$Builder SplitSpec$Builder] x))
    (when-let [x (:index options)] (.atIndex ^WindowSpec$Builder builder (int x)))
    (when (:detached? options) (call builder detached [WindowSpec$Builder SplitSpec$Builder]))
    (when (:empty? options) (.empty ^SplitSpec$Builder builder))
    (when (:full-window? options) (.fullWindow ^SplitSpec$Builder builder))
    (when (:zoomed? options) (.zoomed ^SplitSpec$Builder builder))
    (when-let [x (:direction options)]
      (case x
        :below (.below ^SplitSpec$Builder builder)
        :above (.above ^SplitSpec$Builder builder)
        :right (.toRight ^SplitSpec$Builder builder)
        :left (.toLeft ^SplitSpec$Builder builder)))
    (when-let [x (:cells options)] (.cells ^SplitSpec$Builder builder (int x)))
    (when-let [x (:percent options)] (.percent ^SplitSpec$Builder builder (int x)))
    (call builder build [SessionSpec$Builder WindowSpec$Builder SplitSpec$Builder])
    (catch IllegalArgumentException cause
      (throw (ex-info "Invalid tmux specification"
                      {:tmux/error :tmux/validation :tmux/operation operation
                       :tmux/phase :validation :tmux/dispatch :not-dispatched} cause)))))

(defn- capture-after-mutation! [operation reference & [context]]
  (try (refresh-reference! reference context)
       (catch LibTmuxException failure (throw (translate operation true failure true)))
       (catch ServerClosedException failure (throw (translate operation true failure true)))
       (catch clojure.lang.ExceptionInfo failure
         (if (:tmux/error (ex-data failure))
           (throw (translate operation true failure true))
           (throw failure)))))

(defn new-session!
  "Creates a detached session and returns a fresh captured session map.
  Options are `:name`, `:window-name`, `:command` (nonempty argv vector), `:directory`
  (path), and `:environment` (string keys and values). Unknown keys are rejected.
  A recapture failure can occur after creation; inspect [[error-summary]] before
  retrying a mutation."
  [server options]
  (let [^Server server (ref! :new-session server [Server])
        ^SessionSpec spec (build-spec :new-session options (SessionSpec/builder)
                                      (assoc creation-schema :window-name string?))]
    (execute! :new-session :mutation #(capture-after-mutation! :new-session (.newSession server spec)))))

(defn new-window!
  "Creates a window and returns a fresh captured window occurrence.
  Takes a Session ref and `:name`, `:command` (argv), `:directory`, `:environment`,
  `:index` (nonnegative integer), and `:detached?` options.
  Use [[split-pane!]] to add panes within the new window."
  [session options]
  (let [^Session session (ref! :new-window session [Session])
        ^WindowSpec spec (build-spec :new-window options (WindowSpec/builder)
                                     (assoc creation-schema :index nonnegative-int? :detached? boolean?))]
    (execute! :new-window :mutation #(capture-after-mutation! :new-window (.newWindow session spec)))))

(defn split-pane!
  "Splits a Pane ref and returns a fresh captured pane occurrence.
  Options are `:command` (argv), `:directory`, `:environment`, `:direction`
  (`:below`, `:above`, `:right`, `:left`), `:cells` or `:percent` (mutually exclusive),
  `:detached?`, `:empty?`, `:full-window?`, and `:zoomed?.` `:empty?` excludes `:command.`
  A single argv element is executed literally, without shell interpolation.
  Use [[apply-layout!]] to arrange the resulting window."
  [pane options]
  (let [^Pane pane (ref! :split-pane pane [Pane])
        ^SplitSpec spec (build-spec :split-pane options (SplitSpec/builder)
                                   (merge (dissoc creation-schema :name)
                                          {:direction #{:below :above :right :left}
                                           :cells positive-int? :percent #(and (integer? %) (<= 1 % 100))
                                           :detached? boolean? :empty? boolean?
                                           :full-window? boolean? :zoomed? boolean?}))]
    (execute! :split-pane :mutation #(capture-after-mutation! :split-pane (.split pane spec) (.context (.window pane))))))

(defn rename! "Renames a session or window and captures its current data." [value name]
  (require! :rename (string? name))
  (let [reference (ref! :rename value [Session Window])]
    (execute! :rename :mutation #(capture-after-mutation! :rename (call reference rename [Session Window] name)))))

(defn select! "Selects the preserved window or pane occurrence.
  [[refresh!]] acquires the resulting selection state." [value]
  (let [reference (ref! :select value [Window Pane])]
    (execute! :select :mutation #(call reference select [Window Pane]))))

(defn kill! "Kills the explicitly supplied session, window, or pane.
  [[close!]] releases a client; [[kill-server!]] ends its entire tmux daemon." [value]
  (let [reference (ref! :kill value [Session Window Pane])]
    (execute! :kill :mutation #(call reference kill [Session Window Pane]))))

(defn kill-server! "Kills the explicit tmux server; [[close!]] only releases local resources." [server]
  (let [^Server server (ref! :kill-server server [Server])]
    (execute! :kill-server :mutation #(.killServer server))))

(defn close!
  "Releases the supplied Server's local resources without killing tmux, except for a
  server from [[start!]], whose close stops the tmux server it owns.
  Local closure remains available after [[libtmux.async/cancel!]].
  [[open!]] creates another client."
  [server]
  (let [^Server server (ref! :close server [Server])]
    (execute! :close :read #(.close server))))

(defn link-window! "Links a window into a session.
  [[unlink-window!]] removes a placement; [[move-window!]] relocates one." [window session]
  (let [^Window window (ref! :link-window window [Window])
        ^Session session (ref! :link-window session [Session])]
    (execute! :link-window :mutation #(.linkTo window session))))
(defn unlink-window! "Unlinks the preserved window occurrence.
  [[libtmux.data/same-link?]] distinguishes contextual placements." [window]
  (let [^Window window (ref! :unlink-window window [Window])]
    (execute! :unlink-window :mutation #(.unlink window))))
(defn move-window! "Moves a window to a session and explicit index.
  Use [[snapshot!]] to find the new placement after moving." [window session index]
  (require! :move-window (nonnegative-int? index))
  (let [^Window window (ref! :move-window window [Window])
        ^Session session (ref! :move-window session [Session])]
    (execute! :move-window :mutation #(.moveTo window session (int index)))))
(defn join-pane! "Joins a pane to a window.
  [[split-pane!]] creates a new pane instead of relocating an existing one." [pane window]
  (let [^Pane pane (ref! :join-pane pane [Pane]) ^Window window (ref! :join-pane window [Window])]
    (execute! :join-pane :mutation #(.joinTo pane window))))
(defn resize! "Resizes a window or pane to positive cell dimensions.
  [[apply-layout!]] arranges all panes in a window." [value width height]
  (require! :resize (and (positive-int? width) (positive-int? height)))
  (let [reference (ref! :resize value [Window Pane])]
    (execute! :resize :mutation #(call reference resizeTo [Window Pane] (Dimensions. (int width) (int height))))))
(defn apply-layout! "Applies an explicit tmux layout string.
  [[resize!]] sets explicit cell dimensions." [window layout]
  (require! :apply-layout (string? layout))
  (let [^Window window (ref! :apply-layout window [Window])]
    (execute! :apply-layout :mutation #(.applyLayout window ^String layout))))

(defn send-literal! "Sends literal text; completion does not mean application readiness.
  [[send-keys!]] sends key names; [[await-text!]] checks observed output." [pane text]
  (require! :send-literal (string? text))
  (let [^Pane pane (ref! :send-literal pane [Pane])]
    (execute! :send-literal :mutation #(.sendLiteral pane [text]))))
(defn send-keys! "Sends an explicit vector of tmux key names.
  Use [[send-literal!]] for text and [[await-text!]] for observed output." [pane keys]
  (require! :send-keys (argv? keys))
  (let [^Pane pane (ref! :send-keys pane [Pane])]
    (execute! :send-keys :mutation #(.sendKeys pane keys))))

(defn capture!
  "Captures pane lines; `:from` `:history` includes scrollback.
  [[await-text!]] waits for text; [[libtmux.control/subscribe!]] observes new output."
  ([pane] (capture! pane {}))
  ([pane options]
   (closed! :capture options {:from #(or (= :history %) (and (integer? %) (<= Integer/MIN_VALUE % Integer/MAX_VALUE)))
                             :to #(and (integer? %) (<= Integer/MIN_VALUE % Integer/MAX_VALUE))
                             :join-wrapped? boolean? :escape-sequences? boolean?})
   (let [^Pane pane (ref! :capture pane [Pane]) builder (CaptureSpec/builder)]
     (when-let [x (:from options)] (if (= :history x) (.fromStartOfHistory builder) (.from builder (int x))))
     (when-let [x (:to options)] (.to builder (int x)))
     (when (:join-wrapped? options) (.joiningWrappedLines builder))
     (when (:escape-sequences? options) (.withEscapeSequences builder))
     (let [spec (.build builder)] (execute! :capture :read #(vec (.capture pane spec)))))))

(defn expand! "Evaluates an explicit tmux format at the supplied scope.
  [[capture!]] reads terminal lines rather than evaluating a tmux format." [value format]
  (require! :expand (string? format))
  (let [reference (ref! :expand value [Server Session Window Pane])]
    (execute! :expand :read #(call reference expand [Server Session Window Pane] format))))

(defn raw! "Runs explicit tmux argv and returns exit status and streams; no shell.
  Use [[batch!]] for independent commands or [[chain!]] for dependent targets." [server argv]
  (require! :raw (argv? argv))
  (let [^Server server (ref! :raw server [Server])]
    (execute! :raw :mutation #(let [result (.cmd server ^java.util.List argv)]
                               {:exit-code (.exitCode result) :stdout (vec (.stdout result)) :stderr (vec (.stderr result))}))))

(defn run-shell! "Runs an explicitly requested shell command on the server.
  [[raw!]] accepts tmux argv; [[await-channel!]] can gate an explicit completion signal." [server command]
  (require! :run-shell (string? command))
  (let [^Server server (ref! :run-shell server [Server])]
    (execute! :run-shell :mutation #(.run (.shell server) command))))

(defn await-text! "Waits within a positive Duration; returns a keyword describing the outcome.
  Use [[capture!]] to read lines after the wait; [[send-keys!]] alone proves no completion." [pane text timeout]
  (require! :await-text (and (string? text) (duration? timeout)))
  (let [^Pane pane (ref! :await-text pane [Pane])]
    (execute! :await-text :wait
              #(case (.name (.awaitText pane text timeout))
                 "APPEARED" :appeared
                 "PRESENT_AT_ENTRY" :present-at-entry
                 "TIMED_OUT" :timed-out
                 "SERVER_GONE" :server-gone))))

(defn detach-client! "Detaches the explicit client.
  [[clients!]] acquires available clients; [[switch-client!]] changes their session." [client]
  (let [^Client client (ref! :detach-client client [Client])]
    (execute! :detach-client :mutation #(.detach client))))
(defn switch-client! "Switches an explicit client to a session.
  [[detach-client!]] disconnects a client instead of switching its session." [client session]
  (let [^Client client (ref! :switch-client client [Client]) ^Session session (ref! :switch-client session [Session])]
    (execute! :switch-client :mutation #(.switchTo client session))))

(defn- ^Options options-reference [reference]
  (call reference options [Server Session Window Pane]))
(defn- ^Environment environment-reference [reference]
  (call reference environment [Server Session]))
(defn- ^Hooks hooks-reference [reference]
  (call reference hooks [Server Session Window Pane]))

(defn options!
  "Reads `:local` options by default, or `:effective` inherited options.
  [[set-option!]] sets an override; [[unset-option!]] restores inheritance."
  ([value] (options! value :local))
  ([value scope]
   (require! :options (#{:local :effective} scope))
   (let [reference (ref! :options value [Server Session Window Pane])]
     (execute! :options :read
               #(into {} (let [^Options options (call reference options [Server Session Window Pane])]
                           (if (= scope :local) (.all options) (.effective options))))))))
(defn set-option! "Sets a literal option value at the explicit scope.
  Read it with [[options!]]; remove the override with [[unset-option!]]." [value name text]
  (require! :set-option (and (string? name) (string? text)))
  (let [reference (ref! :set-option value [Server Session Window Pane])]
    (execute! :set-option :mutation #(.set (options-reference reference) ^String name ^String text))))
(defn unset-option! "Removes a local option override.
  [[options!]] can read the resulting effective value." [value name]
  (require! :unset-option (string? name))
  (let [reference (ref! :unset-option value [Server Session Window Pane])]
    (execute! :unset-option :mutation #(.unset (options-reference reference) name))))

(defn environment!
  "Returns values and explicitly removed names, preserving removal versus absence.
  [[unset-environment!]] allows inheritance; [[remove-environment!]] masks a name."
  ([value] (environment! value :local))
  ([value scope]
   (require! :environment (#{:local :effective} scope))
   (let [reference (ref! :environment value [Server Session])]
     (execute! :environment :read
               #(let [^Environment environment (call reference environment [Server Session])]
                  {:values (into {} (if (= scope :local) (.all environment) (.effective environment)))
                   :removed (set (.removed environment))})))))
(defn set-environment! "Sets a literal environment value.
  [[environment!]] reads values and explicitly removed names." [value name text]
  (require! :set-environment (and (string? name) (string? text)))
  (let [reference (ref! :set-environment value [Server Session])]
    (execute! :set-environment :mutation #(.set (environment-reference reference) name text))))
(defn unset-environment! "Removes the local environment entry, allowing inheritance.
  [[remove-environment!]] masks a name instead of allowing inheritance." [value name]
  (require! :unset-environment (string? name))
  (let [reference (ref! :unset-environment value [Server Session])]
    (execute! :unset-environment :mutation #(.unset (environment-reference reference) name))))
(defn remove-environment! "Marks an environment name removed for new child processes.
  [[unset-environment!]] removes that local marker and allows inheritance." [value name]
  (require! :remove-environment (string? name))
  (let [reference (ref! :remove-environment value [Server Session])]
    (execute! :remove-environment :mutation #(.remove (environment-reference reference) name))))

(defn hooks! "Returns hook names and their ordered command vectors.
  [[set-hook!]] replaces commands; [[append-hook!]] preserves their order." [value]
  (let [reference (ref! :hooks value [Server Session Window Pane])]
    (execute! :hooks :read #(into {} (map (fn [[k v]] [k (vec v)]))
                                  (.all (hooks-reference reference))))))
(defn set-hook! "Replaces a hook with one explicit tmux argv command.
  [[append-hook!]] adds a command; [[unset-hook!]] removes the hook." [value event argv]
  (require! :set-hook (and (string? event) (argv? argv)))
  (let [reference (ref! :set-hook value [Server Session Window Pane])]
    (execute! :set-hook :mutation #(.set (hooks-reference reference) ^String event ^java.util.List argv))))
(defn append-hook! "Appends one explicit tmux argv command to a hook.
  [[hooks!]] returns the ordered command vectors." [value event argv]
  (require! :append-hook (and (string? event) (argv? argv)))
  (let [reference (ref! :append-hook value [Server Session Window Pane])]
    (execute! :append-hook :mutation #(.append (hooks-reference reference) ^String event ^java.util.List argv))))
(defn unset-hook! "Removes an explicit hook.
  [[hooks!]] reads the remaining hooks." [value event]
  (require! :unset-hook (string? event))
  (let [reference (ref! :unset-hook value [Server Session Window Pane])]
    (execute! :unset-hook :mutation #(.unset (hooks-reference reference) event))))

(defn set-buffer! "Stores literal buffer contents.
  [[show-buffer!]] reads the text; [[paste-buffer!]] sends it to a pane." [server name text]
  (require! :set-buffer (and (string? name) (string? text)))
  (let [^Server server (ref! :set-buffer server [Server])]
    (execute! :set-buffer :mutation #(.set (.buffers server) name text))))
(defn show-buffer! "Reads literal buffer contents.
  [[buffers!]] lists names and sizes without reading their contents." [server name]
  (require! :show-buffer (string? name))
  (let [^Server server (ref! :show-buffer server [Server])]
    (execute! :show-buffer :read #(.show (.buffers server) name))))
(defn delete-buffer! "Deletes an explicit buffer.
  [[buffers!]] lists the remaining buffers." [server name]
  (require! :delete-buffer (string? name))
  (let [^Server server (ref! :delete-buffer server [Server])]
    (execute! :delete-buffer :mutation #(.delete (.buffers server) name))))
(defn paste-buffer! "Pastes an explicit buffer into a pane.
  [[set-buffer!]] supplies contents; [[await-text!]] observes pane output." [pane name]
  (require! :paste-buffer (string? name))
  (let [^Pane pane (ref! :paste-buffer pane [Pane])]
    (execute! :paste-buffer :mutation #(.pasteBuffer pane name))))


(defn buffers! "Lists captured buffer names and byte sizes.
  [[show-buffer!]] reads an individual buffer." [server]
  (let [^Server server (ref! :buffers server [Server])]
    (execute! :buffers :read
              #(mapv (fn [^BufferInfo buffer]
                       {:buffer/name (.name buffer) :buffer/size (.size buffer)})
                     (.list (.buffers server))))))


(defn await-channel!
  "Waits on an explicit tmux channel while reserving capacity for its release.
  Returns `:signalled`, `:timed-out`, or `:server-gone`; interruption propagates.
  [[signal-channel!]] releases this wait; declare [[libtmux.async/submit!]] work as `:wait`."
  [server name timeout]
  (require! :await-channel (and (string? name) (duration? timeout)))
  (let [^Server server (ref! :await-channel server [Server])]
    (execute! :await-channel :wait
              #(case (.name (.awaitReservingCapacity (.channel server name) timeout))
                 "SIGNALLED" :signalled
                 "TIMED_OUT" :timed-out
                 "SERVER_GONE" :server-gone))))

(defn signal-channel! "Signals an explicit tmux channel.
  Releases a corresponding [[await-channel!]] wait." [server name]
  (require! :signal-channel (string? name))
  (let [^Server server (ref! :signal-channel server [Server])]
    (execute! :signal-channel :mutation #(.signal (.channel server name)))))


(defn- operation-result [index ^OperationResult result]
  {:operation/index index
   :operation/argv (vec (.argv result))
   :operation/outcome (case (.name (.outcome result))
                        "COMPLETE" :complete
                        "FAILED" :failed
                        "SKIPPED" :skipped
                        "UNKNOWN" :unknown)
   :operation/stdout (vec (.stdout result))
   :operation/stderr (vec (.stderr result))})

(defn- group! [operation server operations options]
  (closed! operation options {:kind #{:mutation :wait}})
  (require! operation (and (vector? operations) (every? argv? operations)))
  (require! operation
            (or (= :wait (:kind options))
                (not-any? (fn [argv]
                            (and (#{"wait-for" "wait"} (first argv))
                                 (not-any? #{"-S" "-U"} (rest argv))))
                          operations)))
  (let [^Server server (ref! operation server [Server])
        waiting? (= :wait (:kind options))]
    (execute!
     operation (if waiting? :wait :mutation)
     #(try
        (let [^BatchResult result
              (if (= operation :batch)
                (let [builder (if waiting? (.batchReservingCapacity server) (.batch server))]
                  (doseq [argv operations] (.add builder ^java.util.List argv))
                  (.run builder))
                (let [builder (if waiting? (.chainReservingCapacity server) (.chain server))]
                  (doseq [argv operations] (.then builder ^java.util.List argv))
                  (.run builder)))]
          (mapv operation-result (range) (.operations result)))
        (catch Exception cause
          (if (or (instance? DispatchException cause) (instance? ServerClosedException cause))
            (let [error (translate operation true cause)
                  outcome (if (= :not-dispatched (:tmux/dispatch (ex-data error)))
                            :skipped :unknown)]
              (throw (ex-info "tmux command group failed"
                              (assoc (ex-data error) :tmux/results
                                     (mapv (fn [index argv]
                                             {:operation/index index :operation/argv argv
                                              :operation/outcome outcome
                                              :operation/stdout [] :operation/stderr []})
                                           (range) operations))
                              cause)))
            (throw cause)))))))

(defn batch!
  "Runs independent argv commands using a fresh Java Batch and returns positions.
  Supply explicit targets. Failed/skipped outcomes are data; transport failure
  throws with `:tmux/results.` Use `{:kind :wait}` for groups needing a release,
  including blocking shell commands. No rollback or retry safety is promised.
  [[chain!]] carries an implicit target between dependent commands."
  ([server operations] (batch! server operations {}))
  ([server operations options] (group! :batch server operations options)))

(defn chain!
  "Runs dependent argv commands with tmux's implicit target between positions.
  Uses a fresh Java CommandChain. Failed/skipped outcomes are data; transport
  failure throws with `:tmux/results.` Use `{:kind :wait}` for groups needing a
  release, including blocking shell commands. No rollback or retry safety is
  promised.
  [[batch!]] runs commands with explicit independent targets."
  ([server operations] (chain! server operations {}))
  ([server operations options] (group! :chain server operations options)))
