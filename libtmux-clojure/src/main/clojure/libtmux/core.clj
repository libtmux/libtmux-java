(ns libtmux.core
  "Explicit tmux effects through [[open!]] and [[snapshot!]].
  Captured maps retain opaque Java references; [[libtmux.data]] traverses them locally.

  The functions that act on a server are grouped on [[open!]]. Sessions, windows
  and panes each have a directory below, grouped by what you do with them.

  ### What is on here: sessions

  A session is a captured map with `:session/` keys whose `:tmux/ref` is the Java
  Session. Functions that act on a session accept either that reference or an
  unedited captured map, and functions that read a capture take the map. They
  fall into a few groups:

  **Finding sessions.** [[sessions!]] takes a fresh snapshot and returns every
  captured session, [[find-session!]] looks one up by exact name and returns
  `nil` when tmux has none, and [[has-session?]] checks existence. [[snapshot!]]
  captures sessions with their windows and panes, and [[refresh!]] reacquires
  one session from its reference or map.

  - Acquire: [[sessions!]], [[find-session!]], [[has-session?]], [[snapshot!]]
  - Refresh: [[refresh!]]

  **Selecting and comparing.** Filter captured sessions with an ordinary Clojure
  predicate or with [[libtmux.data/matching]], then take the result with
  [[libtmux.data/exactly-one]] or [[libtmux.data/one-or-none]].
  [[libtmux.data/entity-key]] and [[libtmux.data/same-entity?]] compare identities
  without asking tmux, [[libtmux.data/diff]] compares two snapshots, and
  [[libtmux.data/data]] strips references to leave plain EDN.

  - Filter: [[libtmux.data/matching]], [[libtmux.data/predicate]]
  - Take one: [[libtmux.data/exactly-one]], [[libtmux.data/one-or-none]]
  - Compare: [[libtmux.data/entity-key]], [[libtmux.data/same-entity?]],
    [[libtmux.data/diff]]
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
  [[next-window!]], [[previous-window!]] and [[last-window!]] switch active
  windows, and [[set-history-limit!]] sets scrollback depth.

  - Read a capture: [[libtmux.data/windows]], [[libtmux.data/panes]],
    [[libtmux.data/active-window]], [[libtmux.data/active-pane]]
  - Add windows: [[new-window!]], [[link-window!]], [[move-window!]]
  - Navigate and history: [[next-window!]], [[previous-window!]],
    [[last-window!]], [[set-history-limit!]]

  **Clients.** [[switch-client!]] points a client from [[clients!]] at a session.
  [[libtmux.control/attach!]] attaches a control connection to a session, and
  [[libtmux.control/watch!]] mirrors snapshots; both need tmux 3.7 or newer.

  - Switch: [[switch-client!]], [[clients!]]
  - Control: [[libtmux.control/attach!]], [[libtmux.control/watch!]]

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
  the Java Window. Functions that act on a window accept either that reference or
  an unedited captured map, and functions that read a capture take the map. They
  fall into a few groups:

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
  [[resize!]] sets cell dimensions or resizes a pane relatively, [[apply-layout!]]
  applies a layout string, [[select-layout!]] applies a named layout,
  [[next-layout!]] and [[previous-layout!]] cycle layouts, [[rotate!]] rotates
  panes, and [[synchronize-panes!]] toggles synchronized input.

  - Select: [[select!]]
  - Size and layout: [[resize!]], [[apply-layout!]], [[select-layout!]],
    [[next-layout!]], [[previous-layout!]], [[rotate!]], [[synchronize-panes!]]

  **Panes in a window.** [[libtmux.data/panes]] reads a window's panes from a
  capture without asking tmux again, and [[libtmux.data/active-pane]] picks its
  active one. [[join-pane!]] moves an existing pane into the window, and
  [[respawn!]] restarts the window's command.

  - Read a capture: [[libtmux.data/panes]], [[libtmux.data/active-pane]]
  - Move and restart: [[join-pane!]], [[respawn!]]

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
  Its `:tmux/ref` is the Java Pane. Functions that act on a pane accept either
  that reference or an unedited captured map, and functions that read a capture
  take the map. They fall into a few groups:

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
  pane. [[join-pane!]] moves an existing pane into a window, [[break-pane!]]
  breaks one out into its own window, [[swap-panes!]] swaps two panes,
  [[respawn!]] restarts a pane's command, and [[kill!]] removes a pane.

  - Split: [[split-pane!]]
  - Move and swap: [[join-pane!]], [[break-pane!]], [[swap-panes!]]
  - Restart and remove: [[respawn!]], [[kill!]]

  **Selecting, titling and resizing.** [[select!]] selects a pane or window,
  [[retitle!]] sets a pane's title, and [[resize!]] sets cell dimensions or
  resizes a pane relatively.

  - Select and title: [[select!]], [[retitle!]]
  - Size: [[resize!]]

  **Typing into a pane.** [[send-literal!]] sends text as written, [[send-line!]]
  sends text followed by Enter, [[paste!]] pastes literal text through a
  temporary buffer (tmux 3.4+), and [[send-keys!]] sends a vector of tmux key
  names; a completed send does not mean the application is ready.
  [[paste-buffer!]] pastes a buffer that [[set-buffer!]] stored.

  - Type: [[send-literal!]], [[send-line!]], [[send-keys!]]
  - Paste: [[paste!]], [[paste-buffer!]]

  **Running and reading a pane.** [[run-in-pane!]] runs a command in an idle
  POSIX shell and returns its exit status and output lines. [[capture!]] returns
  a pane's lines, with scrollback when `:from` is `:history`, [[clear-history!]]
  clears scrollback, [[dead?]] checks whether its process exited, and
  [[await-text!]] waits within a positive Duration for text to appear.
  [[copy-mode!]], [[exit-mode!]] and [[mode!]] manage pane modes; [[pipe-pane!]]
  and [[stop-piping!]] manage output piping. [[libtmux.control/subscribe!]]
  observes new output on a control connection, and [[expand!]] evaluates a tmux
  format at the pane.

  - Run and read: [[run-in-pane!]], [[capture!]], [[await-text!]], [[dead?]],
    [[clear-history!]]
  - Modes and piping: [[copy-mode!]], [[exit-mode!]], [[mode!]], [[pipe-pane!]],
    [[stop-piping!]]
  - Observe: [[libtmux.control/subscribe!]]
  - Formats: [[expand!]]

  **Options and hooks.** [[options!]] reads the options set locally on a pane, or
  the effective inherited ones; [[set-option!]] sets an override and
  [[unset-option!]] restores inheritance. [[hooks!]] returns its hooks, which
  [[set-hook!]] replaces, [[append-hook!]] extends and [[unset-hook!]] removes.

  - Options: [[options!]], [[set-option!]], [[unset-option!]]
  - Hooks: [[hooks!]], [[set-hook!]], [[append-hook!]], [[unset-hook!]]"
  (:require [libtmux.data :as data])
  (:import [io.github.libtmux Server ServerEndpoint ServerIdentity Session Window Pane Client
            ServerLaunch SessionSpec SessionSpec$Builder WindowSpec WindowSpec$Builder
            SplitSpec SplitSpec$Builder CaptureSpec Dimensions Options Environment Hooks BufferInfo
            Direction Layout PaneMode PaneRun]
           [io.github.libtmux.exception LibTmuxException TargetGoneException ServerUnavailableException
            UnsupportedFeatureException ServerClosedException CommandRejectedException
            MalformedResponseException UnencodableTextException ControlEndedException]
           [io.github.libtmux.exception DispatchException$TimedOut DispatchException]
           [io.github.libtmux.batch BatchResult OperationResult]
           [io.github.libtmux.snapshot WindowContext]
           [java.nio.file Path]
           [java.time Duration]))

(def ^:dynamic ^:no-doc *execution-check* nil)

(defn- invalid!
  ([operation] (invalid! operation :invalid-value nil))
  ([operation reason] (invalid! operation reason nil))
  ([operation reason option]
   (throw (ex-info (case reason
                     :unknown-key "Unknown option key for tmux operation"
                     :missing-ref "Captured data has no :tmux/ref handle"
                     :edited-observation "Captured map identity or placement fields do not match its :tmux/ref handle"
                     :wrong-target "Unexpected target handle for tmux operation; pass a handle or captured map"
                     :conflict "Conflicting options for tmux operation"
                     :missing "Missing required option for tmux operation"
                     "Invalid tmux operation arguments")
                   (cond-> {:tmux/error :tmux/validation :tmux/operation operation
                            :tmux/phase :validation :tmux/dispatch :not-dispatched
                            :tmux/effects :none :tmux/reason reason}
                     option (assoc :tmux/option option))))))

(defn- require!
  ([operation valid?] (when-not valid? (invalid! operation :invalid-value nil)))
  ([operation valid? reason] (when-not valid? (invalid! operation reason nil)))
  ([operation valid? reason option] (when-not valid? (invalid! operation reason option))))

(defn ^:no-doc closed! [operation options schema]
  (require! operation (map? options) :invalid-value)
  ;; Validate the full key set before inspecting values so unknown keys never leak or mask typos.
  (when-not (every? #(contains? schema %) (keys options))
    (invalid! operation :unknown-key))
  (doseq [[k v] options]
    (when-not ((get schema k) v)
      (invalid! operation :invalid-value k)))
  options)

(defn ^:no-doc nonnegative-duration?
  "Returns true when `x` is a `java.time.Duration` that is zero or positive."
  [x]
  (and (instance? Duration x) (not (.isNegative ^Duration x))))

(defn ^:no-doc positive-duration?
  "Returns true when `x` is a strictly positive `java.time.Duration`."
  [x]
  (and (nonnegative-duration? x) (not (.isZero ^Duration x))))

(set! *warn-on-reflection* true)

(defn- check-field! [operation entry k expected]
  (when (and (contains? entry k) (not= (get entry k) expected))
    (invalid! operation :edited-observation k)))

(defn- link-map [^WindowContext context]
  {:session/id (.value (.session context))
   :window/id (.value (.window context))
   :window/index (.value (.index context))})

(defn- identity-map [^ServerIdentity server-identity kind id]
  (let [pid (.processId server-identity)]
    {:tmux/realm (.realm server-identity)
     :tmux/server (.server server-identity)
     :tmux/pid (when (.isPresent pid) (.getAsLong pid))
     :tmux/kind kind
     :tmux/id id}))

(defprotocol ^:private TmuxObservable
  (verify-observation! [reference operation entry]))

(defprotocol ^:private TmuxServered
  (server-of [reference]))

(defprotocol ^:private TmuxOptionsOwner
  (options-of [reference]))

(defprotocol ^:private TmuxEnvOwner
  (environment-of [reference]))

(defprotocol ^:private TmuxHooksOwner
  (hooks-of [reference]))

(defprotocol ^:private TmuxExpandable
  (expand-target [reference format]))

(defprotocol ^:private TmuxRenamable
  (rename-target! [reference name]))

(defprotocol ^:private TmuxSelectable
  (select-target! [reference]))

(defprotocol ^:private TmuxKillable
  (kill-target! [reference]))

(defprotocol ^:private TmuxResizable
  (resize-target! [reference dimensions]))

(defprotocol ^:private SpecBuilder
  (spec-running! [builder argv])
  (spec-in! [builder dir])
  (spec-environment! [builder env])
  (spec-build [builder]))

(defprotocol ^:private SpecNamed
  (spec-named! [builder name]))

(defprotocol ^:private SpecDetachable
  (spec-detached! [builder]))

(doseq [method-var [#'verify-observation! #'server-of #'options-of #'environment-of
                    #'hooks-of #'expand-target #'rename-target! #'select-target!
                    #'kill-target! #'resize-target! #'spec-running! #'spec-in!
                    #'spec-environment! #'spec-build #'spec-named! #'spec-detached!]]
  (alter-meta! method-var assoc :private true))

(defn- check-server-scoped-identity! [server operation entry kind id]
  (when (contains? entry :tmux/identity)
    (let [expected (select-keys (identity-map (.identity ^Server server) kind id)
                                [:tmux/realm :tmux/server :tmux/kind :tmux/id])
          actual (let [v (:tmux/identity entry)]
                   (when (map? v)
                     (select-keys v [:tmux/realm :tmux/server :tmux/kind :tmux/id])))]
      (when (not= expected actual)
        (invalid! operation :edited-observation :tmux/identity)))))

(extend-type Server
  TmuxObservable
  (verify-observation! [server operation entry]
    (check-server-scoped-identity! server operation entry :server (.server (.identity server)))
    (when (contains? entry :tmux/link)
      (invalid! operation :edited-observation :tmux/link)))
  TmuxOptionsOwner
  (options-of [server] (.options server))
  TmuxEnvOwner
  (environment-of [server] (.environment server))
  TmuxHooksOwner
  (hooks-of [server] (.hooks server))
  TmuxExpandable
  (expand-target [server format] (.expand server ^String format)))

(extend-type Session
  TmuxObservable
  (verify-observation! [session operation entry]
    (let [id (.value (.id session))]
      (check-field! operation entry :tmux/identity
                    (identity-map (.serverIdentity session) :session id))
      (check-field! operation entry :session/id id)
      (check-field! operation entry :session/name (.name session))
      (when (contains? entry :tmux/link)
        (invalid! operation :edited-observation :tmux/link))))
  TmuxServered
  (server-of [session] (.server session))
  TmuxOptionsOwner
  (options-of [session] (.options session))
  TmuxEnvOwner
  (environment-of [session] (.environment session))
  TmuxHooksOwner
  (hooks-of [session] (.hooks session))
  TmuxExpandable
  (expand-target [session format] (.expand session ^String format))
  TmuxRenamable
  (rename-target! [session name] (.rename session ^String name))
  TmuxKillable
  (kill-target! [session] (.kill session)))

(extend-type Window
  TmuxObservable
  (verify-observation! [window operation entry]
    (let [id (.value (.id window))]
      (check-field! operation entry :tmux/identity
                    (identity-map (.serverIdentity window) :window id))
      (check-field! operation entry :window/id id)
      (check-field! operation entry :window/index (.value (.index window)))
      (check-field! operation entry :window/name (.name window))
      (check-field! operation entry :tmux/link (link-map (.context window)))))
  TmuxServered
  (server-of [window] (.server window))
  TmuxOptionsOwner
  (options-of [window] (.options window))
  TmuxHooksOwner
  (hooks-of [window] (.hooks window))
  TmuxExpandable
  (expand-target [window format] (.expand window ^String format))
  TmuxRenamable
  (rename-target! [window name] (.rename window ^String name))
  TmuxSelectable
  (select-target! [window] (.select window))
  TmuxKillable
  (kill-target! [window] (.kill window))
  TmuxResizable
  (resize-target! [window dimensions] (.resizeTo window ^Dimensions dimensions)))

(extend-type Pane
  TmuxObservable
  (verify-observation! [pane operation entry]
    (let [id (.value (.id pane))]
      (check-field! operation entry :tmux/identity
                    (identity-map (.serverIdentity pane) :pane id))
      (check-field! operation entry :pane/id id)
      (check-field! operation entry :pane/index (.index pane))
      (check-field! operation entry :tmux/link (link-map (.context (.window pane))))))
  TmuxServered
  (server-of [pane] (.server pane))
  TmuxOptionsOwner
  (options-of [pane] (.options pane))
  TmuxHooksOwner
  (hooks-of [pane] (.hooks pane))
  TmuxExpandable
  (expand-target [pane format] (.expand pane ^String format))
  TmuxSelectable
  (select-target! [pane] (.select pane))
  TmuxKillable
  (kill-target! [pane] (.kill pane))
  TmuxResizable
  (resize-target! [pane dimensions] (.resizeTo pane ^Dimensions dimensions)))

(extend-type Client
  TmuxObservable
  (verify-observation! [client operation entry]
    (check-server-scoped-identity! (.server client) operation entry :client (.name client))
    (check-field! operation entry :client/name (.name client))
    (when (contains? entry :tmux/link)
      (invalid! operation :edited-observation :tmux/link)))
  TmuxServered
  (server-of [client] (.server client)))

(extend-type SessionSpec$Builder
  SpecBuilder
  (spec-running! [builder argv] (.running builder ^"[Ljava.lang.String;" argv))
  (spec-in! [builder dir] (.in builder ^Path dir))
  (spec-environment! [builder env] (.environment builder ^java.util.Map env))
  (spec-build [builder] (.build builder))
  SpecNamed
  (spec-named! [builder name] (.named builder ^String name)))

(extend-type WindowSpec$Builder
  SpecBuilder
  (spec-running! [builder argv] (.running builder ^"[Ljava.lang.String;" argv))
  (spec-in! [builder dir] (.in builder ^Path dir))
  (spec-environment! [builder env] (.environment builder ^java.util.Map env))
  (spec-build [builder] (.build builder))
  SpecNamed
  (spec-named! [builder name] (.named builder ^String name))
  SpecDetachable
  (spec-detached! [builder] (.detached builder)))

(extend-type SplitSpec$Builder
  SpecBuilder
  (spec-running! [builder argv] (.running builder ^"[Ljava.lang.String;" argv))
  (spec-in! [builder dir] (.in builder ^Path dir))
  (spec-environment! [builder env] (.environment builder ^java.util.Map env))
  (spec-build [builder] (.build builder))
  SpecDetachable
  (spec-detached! [builder] (.detached builder)))

(defn ^:no-doc ref!
  "Validates a raw Java handle or an unedited captured map carrying `:tmux/ref`.
  Throws `:missing-ref` for maps without `:tmux/ref`, `:edited-observation` when
  present observed fields disagree with `:tmux/ref`, and `:wrong-target` otherwise."
  [operation value classes]
  (cond
    (some #(instance? % value) classes) value
    (map? value)
    (if-not (contains? value :tmux/ref)
      (invalid! operation :missing-ref)
      (let [reference (:tmux/ref value)]
        (if-not (some #(instance? % reference) classes)
          (invalid! operation :wrong-target)
          (do
            (verify-observation! reference operation value)
            reference))))
    :else (invalid! operation :wrong-target)))

(def ^:private single-effect-operations
  #{:raw :batch :chain :select :kill :link-window :unlink-window :move-window :join-pane
    :resize :apply-layout :select-layout :next-layout :previous-layout :rotate
    :synchronize-panes :next-window :previous-window :last-window :set-history-limit
    :send-literal :send-keys :send-line :swap-panes :respawn
    :clear-history :copy-mode :exit-mode :mode :dead? :pipe-pane :stop-piping
    :source-file :run-shell :detach-client :switch-client :set-option :unset-option
    :set-environment :unset-environment :remove-environment :set-hook :append-hook
    :unset-hook :set-buffer :show-buffer :delete-buffer :paste-buffer :buffers
    :signal-channel :capture :expand})

(defn ^:no-doc rejected-kind [^CommandRejectedException cause]
  (let [lines (concat (.errorLines cause) [(or (.getMessage cause) "")])
        ^String text (.toLowerCase ^String (apply str (interpose "\n" lines)) java.util.Locale/ROOT)]
    (cond
      (or (.contains text "can't find pane")
          (.contains text "can't find window")
          (.contains text "can't find session")
          (.contains text "can't find client")
          (.contains text "no such buffer"))
      :tmux/not-found
      (or (.contains text "no server running")
          (.contains text "error connecting to"))
      :tmux/server-unavailable
      :else :tmux/command-rejected)))

(defn- translate [operation mutation? cause & [composed?]]
  (let [refused? (and (not composed?) (instance? UnsupportedFeatureException cause))
        rejected? (instance? CommandRejectedException cause)
        dispatch (cond
                   refused? :not-dispatched
                   (and (not composed?) rejected? (single-effect-operations operation)) :complete
                   (and (not composed?) (instance? ServerClosedException cause)
                        (or (not mutation?)
                            (single-effect-operations operation)
                            (and (= :run-in-pane operation)
                                 (= "NOT_DISPATCHED" (.name (.outcome ^ServerClosedException cause))))))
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
               (instance? MalformedResponseException cause) :tmux/malformed-response
               (instance? UnencodableTextException cause) :tmux/unencodable-text
               (instance? ControlEndedException cause) :tmux/control-ended
               rejected? (rejected-kind cause)
               :else :tmux/failure)
        no-effect? (or (= :not-dispatched dispatch)
                       (and rejected? (not composed?) (single-effect-operations operation)))]
    (ex-info "tmux operation failed"
             {:tmux/error kind :tmux/operation operation
              :tmux/phase (cond refused? :validation rejected? :execution :else :unknown)
              :tmux/dispatch dispatch
              :tmux/effects (if (and mutation? (not no-effect?))
                              :possible :none)} cause)))

(defn- execute! [operation kind f]
  (let [mutating? (or (= kind :mutation) (= :run-in-pane operation))]
    (io!
     (when (and *execution-check* (not= :close operation))
       (*execution-check* {:operation operation :kind kind}))
     (try (f)
          (catch LibTmuxException failure
            (throw (translate operation mutating? failure)))
          (catch IllegalArgumentException failure
            (if (and (#{:link-window :move-window :join-pane :swap-panes :switch-client} operation)
                     (#{"handles belong to different tmux servers"
                        "handles belong to different tmux server incarnations"}
                      (.getMessage failure)))
              (throw (ex-info "References belong to different tmux servers"
                              {:tmux/error :tmux/validation :tmux/operation operation
                               :tmux/phase :validation :tmux/dispatch :not-dispatched
                               :tmux/effects :none} failure))
              (throw failure)))
          (catch ServerClosedException failure
            (throw (translate operation mutating? failure)))))))

(defn error-summary
  "Returns fixed error metadata without arguments or cause messages.
  Printing the original exception and its cause chain is not sanitized.
  Use this summary when handling failures from [[new-session!]] or [[batch!]]."
  [failure]
  (select-keys (ex-data failure)
               [:tmux/error :tmux/operation :tmux/phase :tmux/dispatch :tmux/effects
                :tmux/reason :tmux/option]))

(defn- no-nul? [x] (and (string? x) (neg? (.indexOf ^String x (int 0)))))
(defn- path? [x] (or (no-nul? x) (instance? Path x)))
(defn- path [x] (if (instance? Path x) x (Path/of ^String x (make-array String 0))))
(defn- positive-int? [x] (and (integer? x) (<= 1 x Integer/MAX_VALUE)))
(defn- nonnegative-int? [x] (and (integer? x) (<= 0 x Integer/MAX_VALUE)))
(defn- argv? [x] (and (vector? x) (seq x) (every? no-nul? x)))
(defn- environment? [x] (and (map? x)
                             (every? #(and (no-nul? %) (seq %) (neg? (.indexOf ^String % (int \=)))) (keys x))
                             (every? no-nul? (vals x))))

(defn open!
  "Opens local resources for an explicit `:socket-path` or `:socket-name` endpoint.
  Supply exactly one endpoint. Paths accept String or java.nio.file.Path.
  Optional `:binary` is a command name or path; `:config-file` is a path;
  `:timeout` is a positive java.time.Duration. Unknown keys are rejected.
  Returns a Server for with-open; closing it does not kill tmux.
  Use [[snapshot!]] to acquire state and [[close!]] to release this client."
  {:arglists '([{:keys [socket-path socket-name binary config-file timeout] :as options}])
   :libtmux/directory "#### What is on here

  The functions of `libtmux.core` fall into these groups:

  **Connecting and closing.** [[open!]] returns a Server for one explicit
  `:socket-path` or `:socket-name`, which `with-open` closes. [[close!]]
  releases only that client and never kills tmux. [[start!]] starts a private
  tmux server instead, and closing that Server stops tmux and removes its
  directory. [[libtmux.control/attach!]] attaches a separate control connection
  to a captured session.

  - Open and close: [[open!]], [[start!]], [[close!]], [[within]]
  - Inspect server: [[alive?]], [[version!]], [[has-session?]], [[source-file!]]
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

  - Rename and select: [[rename!]], [[select!]], [[retitle!]], [[next-window!]],
    [[previous-window!]], [[last-window!]], [[set-history-limit!]]
  - Windows and panes: [[link-window!]], [[unlink-window!]], [[move-window!]],
    [[join-pane!]], [[break-pane!]], [[swap-panes!]], [[respawn!]],
    [[clear-history!]], [[copy-mode!]], [[exit-mode!]], [[mode!]],
    [[pipe-pane!]], [[stop-piping!]]
  - Size and layout: [[resize!]], [[apply-layout!]], [[select-layout!]],
    [[next-layout!]], [[previous-layout!]], [[rotate!]], [[synchronize-panes!]]
  - Clients: [[detach-client!]], [[switch-client!]]

  **Typing into panes and reading them.** [[send-literal!]] sends text as
  written and [[send-keys!]] sends a vector of tmux key names; a completed send
  does not mean the application is ready. [[capture!]] returns a pane's lines,
  with scrollback when `:from` is `:history`. [[await-text!]] waits within a
  positive Duration for text in a pane. [[expand!]] evaluates a tmux format at
  the scope of the value it is given.

  - Type: [[send-literal!]], [[send-keys!]], [[send-line!]], [[paste!]]
  - Read: [[capture!]], [[await-text!]], [[dead?]]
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

  **Running a command.** Anything tmux can do that is not above is reachable by
  running a command directly. [[raw!]] runs one tmux argv with no shell and
  returns its exit status and streams, and [[run-shell!]] runs a shell command
  on the server. [[batch!]] runs independent argv commands with explicit
  targets and [[chain!]] runs dependent ones, which share tmux's implicit
  target; failed or skipped commands come back as data, and a transport failure
  throws. [[error-summary]] reduces a thrown failure to fixed metadata, without
  arguments or cause messages.

  - One command: [[raw!]], [[run-shell!]], [[run-in-pane!]]
  - Several commands: [[batch!]], [[chain!]]
  - Failures: [[error-summary]]"}
  ^Server [options]
  (closed! :open options {:socket-path path? :socket-name string? :binary string?
                          :config-file path? :timeout positive-duration?})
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

(defn start!
  "Starts a private tmux server that the returned Server owns.
  The server has a directory of its own, an empty config unless `:config-file` names one,
  and none of the caller's TMUX, TMUX_PANE or LIBTMUX_SOCKET*. Optional `:binary` is a
  command name or path, `:root` a directory to make it under, `:timeout` a positive
  java.time.Duration for startup and shutdown. Unknown keys are rejected.
  Returns a Server for with-open; closing it stops tmux, removes the directory, and
  throws if the server still answers or a program left another one in it.
  Unlike [[open!]], which owns only a client."
  (^Server [] (start! {}))
  (^Server [options]
   (closed! :start options {:binary string? :config-file path? :root path? :timeout positive-duration?})
   (execute! :start :mutation
             #(let [builder (ServerLaunch/builder)]
                (when-let [x (:binary options)] (.binary builder x))
                (when-let [x (:config-file options)] (.configFile builder (path x)))
                (when-let [x (:root options)] (.root builder (path x)))
                (when-let [x (:timeout options)] (.timeout builder x))
                (Server/start (.build builder))))))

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

(defn find-session! "Finds a session by exact raw name; absence returns `nil`.
  Projects only the matched session from a single server capture without tmux name normalization.
  Use [[sessions!]] when the selection needs ordinary Clojure predicates." [server name]
  (require! :find-session (string? name))
  (let [^Server server (ref! :find-session server [Server])]
    (execute! :find-session :read #(data/from-session-named (.captureServer server) name))))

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
  (let [^Server server (if (instance? Server reference) reference (server-of reference))]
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
  (require! operation (not (and (:cells options) (:percent options))) :conflict :cells)
  (require! operation (not (and (:empty? options) (:command options))) :conflict :empty?)
  (try
    (when-let [x (:name options)] (spec-named! builder x))
    (when-let [x (:window-name options)] (.firstWindowNamed ^SessionSpec$Builder builder x))
    (when-let [x (:command options)]
      (spec-running! builder
                     (into-array String (if (= 1 (count x))
                                          (into ["/bin/sh" "-c" "exec \"$@\"" "libtmux-clojure"] x)
                                          x))))
    (when-let [x (:directory options)]
      (spec-in! builder (path x)))
    (when-let [x (:environment options)]
      (spec-environment! builder x))
    (when-let [x (:index options)] (.atIndex ^WindowSpec$Builder builder (int x)))
    (when (:detached? options) (spec-detached! builder))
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
    (spec-build builder)
    (catch IllegalArgumentException cause
      (throw (ex-info "Invalid tmux specification"
                      {:tmux/error :tmux/validation :tmux/operation operation
                       :tmux/phase :validation :tmux/dispatch :not-dispatched
                       :tmux/effects :none} cause)))))

(defn- after-mutation! [operation f]
  (try (f)
       (catch LibTmuxException failure (throw (translate operation true failure true)))
       (catch ServerClosedException failure (throw (translate operation true failure true)))
       (catch clojure.lang.ExceptionInfo failure
         (if (:tmux/error (ex-data failure))
           (throw (translate operation true failure true))
           (throw failure)))))

(defn- capture-after-mutation! [operation reference & [context]]
  (after-mutation! operation #(refresh-reference! reference context)))

(defn new-session!
  "Creates a detached session and returns a fresh captured session map.
  Options are `:name`, `:window-name`, `:command` (nonempty argv vector), `:directory`
  (path), and `:environment` (string keys and values). Unknown keys are rejected.
  A recapture failure can occur after creation; inspect [[error-summary]] before
  retrying a mutation."
  ([server] (new-session! server {}))
  ([server options]
   (let [^Server server (ref! :new-session server [Server])
         ^SessionSpec spec (build-spec :new-session options (SessionSpec/builder)
                                       (assoc creation-schema :window-name string?))]
     (execute! :new-session :mutation
               #(let [created (.newSession server spec)]
                  (after-mutation! :new-session (fn [] (data/from-session created))))))))

(defn new-window!
  "Creates a window and returns a fresh captured window occurrence.
  Takes a Session ref or unedited captured map and `:name`, `:command` (argv),
  `:directory`, `:environment`, `:index` (nonnegative integer), and `:detached?` options.
  Use [[split-pane!]] to add panes within the new window."
  ([session] (new-window! session {}))
  ([session options]
   (let [^Session session (ref! :new-window session [Session])
         ^WindowSpec spec (build-spec :new-window options (WindowSpec/builder)
                                      (assoc creation-schema :index nonnegative-int? :detached? boolean?))]
     (execute! :new-window :mutation
               #(let [created (.newWindow session spec)]
                  (after-mutation! :new-window (fn [] (data/from-window created))))))))

(defn split-pane!
  "Splits a Pane ref or unedited captured map and returns a fresh captured pane occurrence.
  Options are `:command` (argv), `:directory`, `:environment`, `:direction`
  (`:below`, `:above`, `:right`, `:left`), `:cells` or `:percent` (mutually exclusive),
  `:detached?`, `:empty?`, `:full-window?`, and `:zoomed?`. `:empty?` excludes `:command`.
  A single argv element is executed literally, without shell interpolation.
  Use [[apply-layout!]] to arrange the resulting window."
  ([pane] (split-pane! pane {}))
  ([pane options]
   (let [^Pane pane (ref! :split-pane pane [Pane])
         ^SplitSpec spec (build-spec :split-pane options (SplitSpec/builder)
                                    (merge (dissoc creation-schema :name)
                                           {:direction #{:below :above :right :left}
                                            :cells positive-int? :percent #(and (integer? %) (<= 1 % 100))
                                            :detached? boolean? :empty? boolean?
                                            :full-window? boolean? :zoomed? boolean?}))]
     (execute! :split-pane :mutation
               #(let [expected (.context (.window pane))
                      ^Pane created (.splitAtLink pane spec)]
                  (if (= expected (.context (.window created)))
                    (after-mutation! :split-pane (fn [] (data/from-pane created)))
                    (capture-after-mutation! :split-pane created expected)))))))

(defn rename! "Renames a session or window and captures its current data." [value name]
  (require! :rename (string? name))
  (let [reference (ref! :rename value [Session Window])]
    (execute! :rename :mutation
              #(let [renamed (rename-target! reference name)]
                 (after-mutation! :rename
                                  (fn []
                                    (if (instance? Session renamed)
                                      (data/from-session renamed)
                                      (data/from-window renamed))))))))

(defn select! "Selects the preserved window or pane occurrence.
  [[refresh!]] acquires the resulting selection state." [value]
  (let [reference (ref! :select value [Window Pane])]
    (execute! :select :mutation #(select-target! reference))))

(defn kill! "Kills the explicitly supplied session, window, or pane.
  [[close!]] releases a client; [[kill-server!]] ends its entire tmux daemon." [value]
  (let [reference (ref! :kill value [Session Window Pane])]
    (execute! :kill :mutation #(kill-target! reference))))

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
(defn- direction-enum [dir]
  (case dir
    :up Direction/UP
    :down Direction/DOWN
    :left Direction/LEFT
    :right Direction/RIGHT))

(defn resize!
  "Resizes a window or pane to positive cell dimensions `(resize! target width height)`,
  or resizes a pane relatively by `(resize! pane direction cells)` where `direction`
  is `:up`, `:down`, `:left`, or `:right`.
  [[apply-layout!]] arranges all panes in a window."
  [value a b]
  (if (keyword? a)
    (do
      (require! :resize (contains? #{:up :down :left :right} a) :invalid-value)
      (require! :resize (positive-int? b) :invalid-value)
      (let [^Pane pane (ref! :resize value [Pane])]
        (execute! :resize :mutation #(.resize pane (direction-enum a) (int b)))))
    (do
      (require! :resize (and (positive-int? a) (positive-int? b)))
      (let [reference (ref! :resize value [Window Pane])]
        (execute! :resize :mutation #(resize-target! reference (Dimensions. (int a) (int b))))))))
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
  Options: `:from` (`:history` or int), `:to` (`:history` or int), `:join-wrapped?`,
  `:escape-sequences?`, `:escape-non-printable?`, `:preserve-trailing-space?`,
  `:trim-trailing-space?`, `:alternate-screen?`, `:mode-screen?`, `:pending-only?`,
  `:hyperlinks?`, and `:line-numbers?`.
  [[await-text!]] waits for text; [[libtmux.control/subscribe!]] observes new output."
  ([pane] (capture! pane {}))
  ([pane options]
   (closed! :capture options {:from #(or (= :history %) (and (integer? %) (<= Integer/MIN_VALUE % Integer/MAX_VALUE)))
                             :to #(or (= :history %) (and (integer? %) (<= Integer/MIN_VALUE % Integer/MAX_VALUE)))
                             :join-wrapped? boolean? :escape-sequences? boolean?
                             :escape-non-printable? boolean? :preserve-trailing-space? boolean?
                             :trim-trailing-space? boolean? :alternate-screen? boolean?
                             :mode-screen? boolean? :pending-only? boolean?
                             :hyperlinks? boolean? :line-numbers? boolean?})
   (let [^Pane pane (ref! :capture pane [Pane]) builder (CaptureSpec/builder)]
     (when-let [x (:from options)] (if (= :history x) (.fromStartOfHistory builder) (.from builder (int x))))
     (when-let [x (:to options)] (if (= :history x) (.toEndOfHistory builder) (.to builder (int x))))
     (when (:join-wrapped? options) (.joiningWrappedLines builder))
     (when (:escape-sequences? options) (.withEscapeSequences builder))
     (when (:escape-non-printable? options) (.escapingNonPrintable builder))
     (when (:preserve-trailing-space? options) (.preservingTrailingSpace builder))
     (when (:trim-trailing-space? options) (.trimmingTrailingSpace builder))
     (when (:alternate-screen? options) (.fromAlternateScreen builder))
     (when (:mode-screen? options) (.fromModeScreen builder))
     (when (:pending-only? options) (.pendingOnly builder))
     (when (:hyperlinks? options) (.withHyperlinks builder))
     (when (:line-numbers? options) (.withLineNumbers builder))
     (let [spec (.build builder)] (execute! :capture :read #(vec (.capture pane spec)))))))

(defn expand! "Evaluates an explicit tmux format at the supplied scope.
  [[capture!]] reads terminal lines rather than evaluating a tmux format." [value format]
  (require! :expand (string? format))
  (let [reference (ref! :expand value [Server Session Window Pane])]
    (execute! :expand :read #(expand-target reference format))))

(defn raw! "Runs explicit tmux argv and returns `:command/exit-code`, `:command/stdout`, and `:command/stderr`; no shell.
  Use [[batch!]] for independent commands or [[chain!]] for dependent targets." [server argv]
  (require! :raw (argv? argv))
  (let [^Server server (ref! :raw server [Server])]
    (execute! :raw :mutation #(let [result (.cmd server ^java.util.List argv)]
                               {:command/exit-code (.exitCode result)
                                :command/stdout (vec (.stdout result))
                                :command/stderr (vec (.stderr result))}))))

(defn run-shell! "Runs an explicitly requested shell command on the server.
  [[raw!]] accepts tmux argv; [[await-channel!]] can gate an explicit completion signal." [server command]
  (require! :run-shell (string? command))
  (let [^Server server (ref! :run-shell server [Server])]
    (execute! :run-shell :mutation #(.run (.shell server) command))))

(defn- text-outcome-keyword [^io.github.libtmux.TextOutcome outcome]
  (case (.name outcome)
    "APPEARED" :appeared
    "PRESENT_AT_ENTRY" :present-at-entry
    "TIMED_OUT" :timed-out
    "SERVER_GONE" :server-gone
    "PANE_GONE" :pane-gone))

(defn await-text! "Waits within a positive Duration; returns a keyword describing the outcome.
  Use [[capture!]] to read lines after the wait; [[send-keys!]] alone proves no completion." [pane text timeout]
  (require! :await-text (and (string? text) (positive-duration? timeout)))
  (let [^Pane pane (ref! :await-text pane [Pane])]
    (execute! :await-text :wait
              #(text-outcome-keyword (.awaitText pane text timeout)))))

(defn detach-client! "Detaches the explicit client.
  [[clients!]] acquires available clients; [[switch-client!]] changes their session." [client]
  (let [^Client client (ref! :detach-client client [Client])]
    (execute! :detach-client :mutation #(.detach client))))
(defn switch-client! "Switches an explicit client to a session.
  [[detach-client!]] disconnects a client instead of switching its session." [client session]
  (let [^Client client (ref! :switch-client client [Client]) ^Session session (ref! :switch-client session [Session])]
    (execute! :switch-client :mutation #(.switchTo client session))))

(defn- options-reference ^Options [reference]
  (options-of reference))
(defn- environment-reference ^Environment [reference]
  (environment-of reference))
(defn- hooks-reference ^Hooks [reference]
  (hooks-of reference))

(defn options!
  "Reads `:local` options by default, `:effective` inherited options, or `:global`
  server options (server target only).
  [[set-option!]] sets an override; [[unset-option!]] restores inheritance."
  ([value] (options! value :local))
  ([value scope]
   (require! :options (#{:local :effective :global} scope))
   (if (= scope :global)
     (let [^Server server (ref! :options value [Server])]
       (execute! :options :read #(into {} (.all (.globalOptions server)))))
     (let [reference (ref! :options value [Server Session Window Pane])]
       (execute! :options :read
                 #(into {} (let [^Options options (options-of reference)]
                             (if (= scope :local) (.all options) (.effective options)))))))))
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
  "Returns `:environment/values` and `:environment/removed`, preserving removal versus absence.
  [[unset-environment!]] allows inheritance; [[remove-environment!]] masks a name."
  ([value] (environment! value :local))
  ([value scope]
   (require! :environment (#{:local :effective} scope))
   (let [reference (ref! :environment value [Server Session])]
     (execute! :environment :read
               #(let [^Environment environment (environment-of reference)]
                  {:environment/values (into {} (if (= scope :local) (.all environment) (.effective environment)))
                   :environment/removed (set (.removed environment))})))))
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
  (require! :await-channel (and (string? name) (positive-duration? timeout)))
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
  throws with `:tmux/results`. Use `{:kind :wait}` for groups needing a release,
  including blocking shell commands. No rollback or retry safety is promised.
  [[chain!]] carries an implicit target between dependent commands."
  ([server operations] (batch! server operations {}))
  ([server operations options] (group! :batch server operations options)))

(defn chain!
  "Runs dependent argv commands with tmux's implicit target between positions.
  Uses a fresh Java CommandChain. Failed/skipped outcomes are data; transport
  failure throws with `:tmux/results`. Use `{:kind :wait}` for groups needing a
  release, including blocking shell commands. No rollback or retry safety is
  promised.
  [[batch!]] runs commands with explicit independent targets."
  ([server operations] (chain! server operations {}))
  ([server operations options] (group! :chain server operations options)))

(defn alive?
  "Returns true if the server answers; accepts optional positive Duration timeout."
  ([server]
   (let [^Server s (ref! :alive? server [Server])]
     (execute! :alive? :read #(.isAlive s))))
  ([server timeout]
   (require! :alive? (positive-duration? timeout))
   (let [^Server s (ref! :alive? server [Server])]
     (execute! :alive? :read #(.isAlive s timeout)))))

(defn version!
  "Returns the running tmux server's version string."
  [server]
  (let [^Server s (ref! :version server [Server])]
    (execute! :version :read #(.toString (.version s)))))

(defn has-session?
  "Returns true if a session with exact name `name` exists on the server."
  [server name]
  (require! :has-session (string? name))
  (let [^Server s (ref! :has-session server [Server])]
    (execute! :has-session :read #(.hasSession s name))))

(defn source-file!
  "Loads a tmux configuration file on the server."
  [server file]
  (require! :source-file (path? file))
  (let [^Server s (ref! :source-file server [Server])]
    (execute! :source-file :mutation #(.sourceFile s (path file)))))

(defn within
  "Returns a derived Server sharing transport with default timeout `timeout` (positive Duration)."
  ^Server [server timeout]
  (require! :within (positive-duration? timeout))
  (let [^Server s (ref! :within server [Server])]
    (.within s timeout)))

(defn- layout-enum [layout]
  (case layout
    :even-horizontal Layout/EVEN_HORIZONTAL
    :even-vertical Layout/EVEN_VERTICAL
    :main-horizontal Layout/MAIN_HORIZONTAL
    :main-vertical Layout/MAIN_VERTICAL
    :tiled Layout/TILED
    :main-horizontal-mirrored Layout/MAIN_HORIZONTAL_MIRRORED
    :main-vertical-mirrored Layout/MAIN_VERTICAL_MIRRORED))

(defn select-layout!
  "Applies a named built-in layout keyword (`:even-horizontal`, `:even-vertical`,
  `:main-horizontal`, `:main-vertical`, `:tiled`, `:main-horizontal-mirrored`,
  `:main-vertical-mirrored`) to a window."
  [window layout]
  (require! :select-layout (contains? #{:even-horizontal :even-vertical :main-horizontal
                                         :main-vertical :tiled :main-horizontal-mirrored
                                         :main-vertical-mirrored} layout))
  (let [^Window w (ref! :select-layout window [Window])]
    (execute! :select-layout :mutation #(.selectLayout w (layout-enum layout)))))

(defn next-layout! "Cycles a window to its next tmux layout." [window]
  (let [^Window w (ref! :next-layout window [Window])]
    (execute! :next-layout :mutation #(.nextLayout w))))

(defn previous-layout! "Cycles a window to its previous tmux layout." [window]
  (let [^Window w (ref! :previous-layout window [Window])]
    (execute! :previous-layout :mutation #(.previousLayout w))))

(defn rotate! "Rotates panes inside a window." [window]
  (let [^Window w (ref! :rotate window [Window])]
    (execute! :rotate :mutation #(.rotate w))))

(defn synchronize-panes!
  "Enables or disables `synchronize-panes` on a window."
  [window enabled?]
  (require! :synchronize-panes (boolean? enabled?))
  (let [^Window w (ref! :synchronize-panes window [Window])]
    (execute! :synchronize-panes :mutation
              #(if enabled? (.synchronizePanes w) (.stopSynchronizingPanes w)))))

(defn next-window! "Selects the next window in a session." [session]
  (let [^Session s (ref! :next-window session [Session])]
    (execute! :next-window :mutation #(.nextWindow s))))

(defn previous-window! "Selects the previous window in a session." [session]
  (let [^Session s (ref! :previous-window session [Session])]
    (execute! :previous-window :mutation #(.previousWindow s))))

(defn last-window! "Selects the previously active window in a session." [session]
  (let [^Session s (ref! :last-window session [Session])]
    (execute! :last-window :mutation #(.lastWindow s))))

(defn set-history-limit! "Sets a session's scrollback history limit." [session lines]
  (require! :set-history-limit (positive-int? lines))
  (let [^Session s (ref! :set-history-limit session [Session])]
    (execute! :set-history-limit :mutation #(.setHistoryLimit s (int lines)))))

(defn- pane-mode-keyword [^PaneMode mode]
  (case (.name mode)
    "COPY" :copy
    "VIEW" :view
    "CLOCK" :clock
    "TREE" :tree
    "CLIENT" :client
    "BUFFER" :buffer
    "OPTIONS" :options))

(defn- pane-run-outcome-keyword [^io.github.libtmux.PaneRun$Outcome outcome]
  (case (.name outcome)
    "FINISHED" :finished
    "TIMED_OUT" :timed-out
    "SERVER_GONE" :server-gone))

(defn run-in-pane!
  "Runs `command` in a pane's idle POSIX shell at its exact captured link while
  `synchronize-panes` is off, using Java `Pane.runHere`. Options accept `:timeout`
  (positive Duration, default 30s). Returns a map with `:run/outcome` (`:finished`,
  `:timed-out`, or `:server-gone`), `:run/exit-status` (int or nil), `:run/output`
  (vector of lines), `:run/exact?`, and `:run/succeeded?`."
  ([pane command] (run-in-pane! pane command {}))
  ([pane command options]
   (closed! :run-in-pane options {:timeout positive-duration?})
   (require! :run-in-pane (no-nul? command))
   (let [^Pane p (ref! :run-in-pane pane [Pane])
         timeout (get options :timeout (Duration/ofSeconds 30))]
     (execute! :run-in-pane :wait
               #(try
                  (let [^PaneRun res (.runHere p command timeout)
                        exit (.exitStatus res)]
                    {:run/outcome (pane-run-outcome-keyword (.outcome res))
                     :run/exit-status (when (.isPresent exit) (.getAsInt exit))
                     :run/output (vec (.output res))
                     :run/exact? (.exact res)
                     :run/succeeded? (.succeeded res)})
                  (catch ServerClosedException failure
                    (throw failure))
                  (catch IllegalStateException failure
                    (throw (ex-info "pane precondition refused run-in-pane"
                                    {:tmux/error :tmux/validation
                                     :tmux/operation :run-in-pane
                                     :tmux/phase :validation
                                     :tmux/dispatch :not-dispatched
                                     :tmux/effects :none}
                                    failure))))))))

(defn send-line! "Sends a line of text followed by Enter to a pane." [pane line]
  (require! :send-line (no-nul? line))
  (let [^Pane p (ref! :send-line pane [Pane])]
    (execute! :send-line :mutation #(.sendLine p line))))

(defn paste! "Pastes literal text into a pane through a temporary buffer." [pane text]
  (require! :paste (no-nul? text))
  (let [^Pane p (ref! :paste pane [Pane])]
    (execute! :paste :mutation #(.paste p text))))

(defn break-pane!
  "Breaks a pane out into its own window, optionally named, and returns the new window map."
  ([pane]
   (let [^Pane p (ref! :break-pane pane [Pane])]
     (execute! :break-pane :mutation
               #(let [w (.breakOut p)]
                  (after-mutation! :break-pane (fn [] (data/from-window w)))))))
  ([pane window-name]
   (require! :break-pane (no-nul? window-name))
   (let [^Pane p (ref! :break-pane pane [Pane])]
     (execute! :break-pane :mutation
               #(let [w (.breakOut p window-name)]
                  (after-mutation! :break-pane (fn [] (data/from-window w))))))))

(defn swap-panes! "Swaps two panes on the same server." [pane other]
  (let [^Pane a (ref! :swap-panes pane [Pane])
        ^Pane b (ref! :swap-panes other [Pane])]
    (execute! :swap-panes :mutation #(.swapWith a b))))

(defn respawn!
  "Restarts a pane's or window's command. The two-argument arity accepts a pane
  and replaces its command with `argv`, wrapping a single element so tmux does
  not shell-interpolate it."
  ([value]
   (let [reference (ref! :respawn value [Pane Window])]
     (execute! :respawn :mutation
               #(if (instance? Pane reference)
                  (.respawn ^Pane reference)
                  (.respawn ^Window reference)))))
  ([pane argv]
   (require! :respawn (argv? argv))
   (let [^Pane p (ref! :respawn pane [Pane])
         wrapped (if (= 1 (count argv))
                   (into ["/bin/sh" "-c" "exec \"$@\"" "libtmux-clojure"] argv)
                   argv)]
     (execute! :respawn :mutation #(.respawn p (into-array String wrapped))))))

(defn clear-history! "Clears a pane's scrollback history." [pane]
  (let [^Pane p (ref! :clear-history pane [Pane])]
    (execute! :clear-history :mutation #(.clearHistory p))))

(defn copy-mode! "Enters copy mode in a pane." [pane]
  (let [^Pane p (ref! :copy-mode pane [Pane])]
    (execute! :copy-mode :mutation #(.copyMode p))))

(defn exit-mode! "Exits the active mode in a pane." [pane]
  (let [^Pane p (ref! :exit-mode pane [Pane])]
    (execute! :exit-mode :mutation #(.exitMode p))))

(defn mode! "Returns the pane's current mode keyword, or `nil` when not in a mode." [pane]
  (let [^Pane p (ref! :mode pane [Pane])]
    (execute! :mode :read #(let [opt (.mode p)]
                             (when (.isPresent opt)
                               (pane-mode-keyword (.get opt)))))))

(defn pipe-pane! "Pipes a pane's output to a shell command." [pane shell-command]
  (require! :pipe-pane (no-nul? shell-command))
  (let [^Pane p (ref! :pipe-pane pane [Pane])]
    (execute! :pipe-pane :mutation #(.pipeTo p shell-command))))

(defn stop-piping! "Stops piping a pane's output." [pane]
  (let [^Pane p (ref! :stop-piping pane [Pane])]
    (execute! :stop-piping :mutation #(.stopPiping p))))

(defn dead? "Queries whether a pane's process has exited." [pane]
  (let [^Pane p (ref! :dead? pane [Pane])]
    (execute! :dead? :read #(.dead p))))

(defn retitle! "Sets a pane's title and returns a fresh captured pane map." [pane title]
  (require! :retitle (no-nul? title))
  (let [^Pane p (ref! :retitle pane [Pane])]
    (execute! :retitle :mutation
              #(let [updated (.retitle p title)]
                 (after-mutation! :retitle (fn [] (data/from-pane updated)))))))
