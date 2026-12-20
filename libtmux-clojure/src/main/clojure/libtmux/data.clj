(ns libtmux.data
  "Pure captured values from [[libtmux.core/snapshot!]].
  Traverse with [[windows]] and [[panes]], select with [[matching]], or detach with [[data]]."
  (:require [clojure.core.protocols :as p])
  (:import [io.github.libtmux CapturedServer Client Pane PaneId ServerIdentity Session SessionId
            Window WindowId WindowLayout WindowLayout$Json]
           [io.github.libtmux.control ControlEvent Notification$ClientDetached
            Notification$ClientSessionChanged Notification$ConfigError Notification$Continue
            Notification$Exit Notification$LayoutChanged Notification$Message
            Notification$PaneModeChanged Notification$PasteBufferChanged
            Notification$PasteBufferDeleted Notification$Pause Notification$SessionChanged
            Notification$SessionRenamed Notification$SessionWindowChanged
            Notification$SessionsChanged Notification$SubscriptionChanged
            Notification$WindowAdded Notification$WindowClosed Notification$WindowPaneChanged
            Notification$WindowRenamed]
           [io.github.libtmux.query FilterExpr]
           [io.github.libtmux.snapshot WindowContext]
           [java.time Instant]
           [java.util List UUID]))

(set! *warn-on-reflection* true)

(defn- cardinality-error [operation reason]
  (ex-info "Selection cardinality does not match the requested result"
           {:tmux/error :tmux/cardinality
            :tmux/operation operation
            :tmux/phase :selection
            :tmux/dispatch :not-dispatched
            :cardinality/reason reason}))

(defn one-or-none
  "Returns the only value, `nil` for none, or throws for multiple values.
  Stops requesting matches once ambiguity is known. Finding zero or one may
  scan all input; chunked producers may realize more. `nil` and `false` are values.
  Use [[exactly-one]] when zero matches must also fail."
  [values]
  (when-let [items (seq values)]
    (when (next items)
      (throw (cardinality-error :one-or-none :multiple)))
    (first items)))

(defn exactly-one
  "Returns the only value or throws `ex-info` for zero or multiple values.
  Stops requesting matches once ambiguity is known. Finding zero or one may
  scan all input; chunked producers may realize more. `nil` and `false` are values.
  [[one-or-none]] accepts an empty selection; establish cardinality before effects."
  [values]
  (let [items (seq values)]
    (when-not items
      (throw (cardinality-error :exactly-one :none)))
    (when (next items)
      (throw (cardinality-error :exactly-one :multiple)))
    (first items)))

(defn data
  "Projects captured data to EDN, removing `:tmux/ref` at every map level.
  Instants become ISO-8601 strings; sequences and Java lists become vectors.
  Unsupported JVM objects throw rather than producing unreadable EDN.
  Detached results cannot be used by [[predicate]]; [[entity-key]] remains explicit data."
  [value]
  (cond
    (map? value) (into {} (comp (remove #(= :tmux/ref (key %)))
                              (map (fn [[k v]] [(data k) (data v)]))) value)
    (set? value) (into #{} (map data) value)
    (or (sequential? value) (instance? List value)) (mapv data value)
    (instance? Instant value) (str value)
    (or (nil? value) (string? value) (number? value) (boolean? value)
        (keyword? value) (symbol? value) (char? value) (instance? UUID value)) value
    :else (throw (ex-info "Value has no supported EDN projection"
                          {:tmux/error :tmux/invalid-data
                           :tmux/operation :data
                           :tmux/phase :projection
                           :tmux/dispatch :not-dispatched}))))

(defn entity-key
  "Returns a captured physical identity, qualified by endpoint and server PID.
  PID reuse is not a stronger daemon-incarnation guarantee.
  [[link-key]] also includes placement; [[same-entity?]] compares physical identities."
  [entry]
  (or (:tmux/identity entry)
      (throw (ex-info "Value has no captured entity identity"
                      {:tmux/error :tmux/invalid-data
                       :tmux/operation :entity-key
                       :tmux/phase :selection
                       :tmux/dispatch :not-dispatched}))))

(defn link-key
  "Returns the physical identity and contextual window placement.
  Only window and pane occurrences carry a link; missing context throws.
  [[entity-key]] omits placement; [[same-link?]] compares contextual occurrences."
  [entry]
  (let [identity (entity-key entry)]
    (if-let [link (:tmux/link entry)]
      [identity link]
      (throw (ex-info "Value has no captured window placement"
                      {:tmux/error :tmux/invalid-data
                       :tmux/operation :link-key
                       :tmux/phase :selection
                       :tmux/dispatch :not-dispatched})))))

(defn same-entity?
  "Compares physical entity identities without acquiring current state.
  Uses [[entity-key]]; [[same-link?]] also checks placement."
  [left right]
  (= (entity-key left) (entity-key right)))

(defn same-link?
  "Compares occurrences, including the session, window ID, and index.
  Uses [[link-key]]; [[same-entity?]] ignores placement."
  [left right]
  (= (link-key left) (link-key right)))

(defn predicate
  "Adapts a Java FilterExpr to a predicate over captured entries.
  Evaluates the preserved `:tmux/ref`, including Java relation semantics;
  editing fields in an entry does not change the reference being queried.
  [[matching]] provides transducer and sequence arities; [[data]] removes refs."
  [^FilterExpr expression]
  (when-not (instance? FilterExpr expression)
    (throw (IllegalArgumentException. "Expected a Java FilterExpr")))
  (fn [entry]
    (if-let [reference (:tmux/ref entry)]
      (.test expression reference)
      (throw (ex-info "Detached data has no query reference"
                      {:tmux/error :tmux/invalid-data
                       :tmux/operation :predicate
                       :tmux/phase :selection
                       :tmux/dispatch :not-dispatched})))))

(defn matching
  "Filters captured entries using a Java FilterExpr over their preserved refs.
  One argument returns a transducer; two return a lazy sequence. Both are local
  and preserve order and multiplicity. Detached maps have no query reference.
  Delegates to [[predicate]]; [[exactly-one]] checks the resulting cardinality."
  ([expression] (filter (predicate expression)))
  ([expression entries] (filter (predicate expression) entries)))

(defn windows
  "Returns the captured window occurrences in a snapshot or session.
  Use [[libtmux.core/windows!]] for a new acquisition; [[panes]] stays local."
  [value]
  (or (:tmux/windows value) (:session/windows value)
      (throw (IllegalArgumentException. "Expected a snapshot or session"))))

(defn panes
  "Returns captured pane occurrences in a snapshot, session, or window.
  Use [[libtmux.core/panes!]] for a new acquisition; [[active-pane]] selects locally."
  [value]
  (or (:tmux/panes value) (:window/panes value)
      (when-let [ws (:session/windows value)]
        (into [] (mapcat :window/panes) ws))
      (throw (IllegalArgumentException. "Expected a snapshot, session, or window"))))

(defn active-window
  "Returns the captured active window of a session, or `nil`.
  [[windows]] returns all captured occurrences; [[active-pane]] follows the active one."
  [session]
  (one-or-none (filter :window/active? (windows session))))

(defn active-pane
  "Returns the captured active pane of a window or session, or `nil`.
  [[panes]] returns all captured occurrences; [[libtmux.core/select!]] changes selection."
  [value]
  (if (contains? value :session/windows)
    (some-> (active-window value) active-pane)
    (one-or-none (filter :pane/active? (panes value)))))

(defn- placement [^WindowContext context]
  {:session/id (.value (.session context))
   :window/id (.value (.window context))
   :window/index (.value (.index context))})

(defn- physical [server kind id]
  (assoc server :tmux/kind kind :tmux/id id))

(defn- pane-entry [server ^Pane pane]
  (let [size (.size pane)
        position (.position pane)
        edges (.edges pane)
        pid (.pid pane)]
    {:tmux/ref pane
     :tmux/identity (physical server :pane (.value (.id pane)))
     :tmux/link (placement (.context (.window pane)))
     :pane/id (.value (.id pane))
     :pane/index (.index pane)
     :pane/active? (.active pane)
     :pane/current-command (.currentCommand pane)
     :pane/floating? (.orElse (.floating pane) nil)
     :pane/width (.width size)
     :pane/height (.height size)
     :pane/left (.left position)
     :pane/top (.top position)
     :pane/title (.title pane)
     :pane/current-path (.currentPathText pane)
     :pane/pid (when (.isPresent pid) (.getAsLong pid))
     :pane/edges {:top? (.top edges) :bottom? (.bottom edges)
                  :left? (.left edges) :right? (.right edges)}}))

(defn- window-entry [server by-link ^Window window]
  (let [link (placement (.context window))
        size (.size window)]
    {:tmux/ref window
     :tmux/identity (physical server :window (.value (.id window)))
     :tmux/link link
     :window/id (.value (.id window))
     :window/index (.value (.index window))
     :window/name (.name window)
     :window/active? (.active window)
     :window/linked? (.linked window)
     :window/width (.width size)
     :window/height (.height size)
     :window/layout (.value (.layout window))
     :window/panes (get by-link link [])}))

(defn- session-entry [server by-session ^Session session]
  {:tmux/ref session
   :tmux/identity (physical server :session (.value (.id session)))
   :session/id (.value (.id session))
   :session/name (.name session)
   :session/attached? (.attached session)
   :session/windows (get by-session (.value (.id session)) [])})

(defn- client-entry [server by-id ^Client client]
  (let [^Session session (.orElse (.session client) nil)
        entry (when session (get by-id (.value (.id session))))]
    {:tmux/ref client
     :tmux/identity (physical server :client (.name client))
     :client/name (.name client)
     :client/session entry
     :client/active-window (when entry (active-window entry))
     :client/active-pane (when entry (active-pane entry))}))

(defn- server-map [^ServerIdentity server-identity]
  (let [pid (.processId server-identity)]
    {:tmux/realm (.realm server-identity)
     :tmux/server (.server server-identity)
     :tmux/pid (when (.isPresent pid) (.getAsLong pid))}))

(defn ^:no-doc from-pane
  "Converts a captured Java Pane handle to a persistent pane map without tmux I/O."
  [^Pane pane]
  (pane-entry (server-map (.serverIdentity pane)) pane))

(defn ^:no-doc from-window
  "Converts a captured Java Window handle to a persistent window map without tmux I/O."
  [^Window window]
  (let [server (server-map (.serverIdentity window))
        ps (mapv #(pane-entry server %) (.panes window))
        by-link (group-by :tmux/link ps)]
    (window-entry server by-link window)))

(defn ^:no-doc from-session
  "Converts a captured Java Session handle to a persistent session map without tmux I/O."
  [^Session session]
  (let [server (server-map (.serverIdentity session))
        ws (mapv (fn [^Window w]
                   (let [ps (mapv #(pane-entry server %) (.panes w))]
                     (window-entry server (group-by :tmux/link ps) w)))
                 (.windows session))
        by-session (group-by (comp :session/id :tmux/link) ws)]
    (session-entry server by-session session)))

(defn ^:no-doc from-client
  "Converts a captured Java Client handle to a persistent client map without tmux I/O."
  [^Client client]
  (let [^Session session (.orElse (.session client) nil)
        server (server-map (.identity (.server client)))
        entry (when session (from-session session))]
    {:tmux/ref client
     :tmux/identity (physical server :client (.name client))
     :client/name (.name client)
     :client/session entry
     :client/active-window (when entry (active-window entry))
     :client/active-pane (when entry (active-pane entry))}))

(defn ^:no-doc from-session-named
  "Projects only the session whose exact raw name equals `session-name` from a
  CapturedServer, avoiding full-graph projection and tmux name normalization."
  [^CapturedServer capture session-name]
  (let [matches (filter #(= session-name (.name ^Session %)) (.sessions capture))]
    (some-> (one-or-none matches) from-session)))

(defn from-capture
  "Converts an authenticated Java CapturedServer to eager persistent values.
  Reads no live getters and issues no commands. Relations share these values;
  window links and pane occurrences retain their captured order and placement.
  [[libtmux.core/snapshot!]] acquires this Java capture and projects it for callers."
  [^CapturedServer capture]
  (let [^ServerIdentity server-identity (.identity capture)
        server (server-map server-identity)
        snapshot (.snapshot capture)
        start-time (.serverStartTime snapshot)
        ps (mapv #(pane-entry server %) (.panes capture))
        by-link (group-by :tmux/link ps)
        ws (mapv #(window-entry server by-link %) (.windows capture))
        by-session (group-by (comp :session/id :tmux/link) ws)
        ss (mapv #(session-entry server by-session %) (.sessions capture))
        by-id (into {} (map (juxt :session/id identity)) ss)]
    {:tmux/ref (.server capture)
     :tmux/identity (physical server :server (.server server-identity))
     :tmux/server-start-time (when (.isPresent start-time) (.getAsLong start-time))
     :tmux/captured-at (.capturedAt snapshot)
     :tmux/version (some-> (.orElse (.serverVersion snapshot) nil) str)
     :tmux/sessions ss
     :tmux/windows ws
     :tmux/panes ps
     :tmux/clients (mapv #(client-entry server by-id %) (.clients capture))}))

(defn- notification-data [notification]
  (cond
    (instance? Notification$WindowAdded notification)
    (let [^Notification$WindowAdded n notification]
      {:event/type :window-added
       :window/id (.value ^WindowId (.window n))
       :event/attached? (.attached n)})
    (instance? Notification$WindowClosed notification)
    (let [^Notification$WindowClosed n notification]
      {:event/type :window-closed
       :window/id (.value ^WindowId (.window n))
       :event/attached? (.attached n)})
    (instance? Notification$WindowRenamed notification)
    (let [^Notification$WindowRenamed n notification]
      {:event/type :window-renamed
       :window/id (.value ^WindowId (.window n))
       :window/name (.name n)
       :event/attached? (.attached n)})
    (instance? Notification$WindowPaneChanged notification)
    (let [^Notification$WindowPaneChanged n notification]
      {:event/type :window-pane-changed
       :window/id (.value ^WindowId (.window n))
       :pane/id (.value ^PaneId (.pane n))})
    (instance? Notification$LayoutChanged notification)
    (let [^Notification$LayoutChanged n notification
          ^WindowLayout layout (.layout n)]
      {:event/type :layout-changed
       :window/id (.value ^WindowId (.window n))
       :window/layout (.value layout)
       :window/layout-format (if (instance? WindowLayout$Json layout) :json :classic)})
    (instance? Notification$SessionChanged notification)
    (let [^Notification$SessionChanged n notification]
      {:event/type :session-changed
       :session/id (.value ^SessionId (.session n))
       :session/name (.name n)})
    (instance? Notification$SessionRenamed notification)
    (let [^Notification$SessionRenamed n notification]
      {:event/type :session-renamed
       :session/id (.value ^SessionId (.session n))
       :session/name (.name n)})
    (instance? Notification$SessionsChanged notification)
    {:event/type :sessions-changed}
    (instance? Notification$SessionWindowChanged notification)
    (let [^Notification$SessionWindowChanged n notification]
      {:event/type :session-window-changed
       :session/id (.value ^SessionId (.session n))
       :window/id (.value ^WindowId (.window n))})
    (instance? Notification$ClientSessionChanged notification)
    (let [^Notification$ClientSessionChanged n notification]
      {:event/type :client-session-changed
       :client/name (.client n)
       :session/id (.value ^SessionId (.session n))
       :session/name (.name n)})
    (instance? Notification$ClientDetached notification)
    (let [^Notification$ClientDetached n notification]
      {:event/type :client-detached
       :client/name (.client n)})
    (instance? Notification$PaneModeChanged notification)
    (let [^Notification$PaneModeChanged n notification]
      {:event/type :pane-mode-changed
       :pane/id (.value ^PaneId (.pane n))})
    (instance? Notification$PasteBufferChanged notification)
    (let [^Notification$PasteBufferChanged n notification]
      {:event/type :paste-buffer-changed
       :buffer/name (.buffer n)})
    (instance? Notification$PasteBufferDeleted notification)
    (let [^Notification$PasteBufferDeleted n notification]
      {:event/type :paste-buffer-deleted
       :buffer/name (.buffer n)})
    (instance? Notification$SubscriptionChanged notification)
    (let [^Notification$SubscriptionChanged n notification
          ^SessionId sid (.orElse (.session n) nil)
          ^WindowId wid (.orElse (.window n) nil)
          ^PaneId pid (.orElse (.pane n) nil)]
      (cond-> {:event/type :subscription-changed
               :subscription/name (.name n)
               :subscription/value (.value n)}
        sid (assoc :session/id (.value sid))
        wid (assoc :window/id (.value wid))
        pid (assoc :pane/id (.value pid))))
    (instance? Notification$Pause notification)
    (let [^Notification$Pause n notification]
      {:event/type :pause
       :pane/id (.value ^PaneId (.pane n))})
    (instance? Notification$Continue notification)
    (let [^Notification$Continue n notification]
      {:event/type :continue
       :pane/id (.value ^PaneId (.pane n))})
    (instance? Notification$Message notification)
    (let [^Notification$Message n notification]
      {:event/type :message
       :event/text (.text n)})
    (instance? Notification$ConfigError notification)
    (let [^Notification$ConfigError n notification]
      {:event/type :config-error
       :event/cause (.cause n)})
    (instance? Notification$Exit notification)
    (let [^Notification$Exit n notification]
      (cond-> {:event/type :exit}
        (.isPresent (.reason n)) (assoc :event/reason (.get (.reason n)))))
    :else {:event/type :unknown}))

(defn from-control-event
  "Converts a Java `ControlEvent` into an EDN-safe Clojure map.
  Always carries `:event/kind`, `:event/type`, `:event/fields`, and `:event/value`,
  plus variant-specific namespaced keys for each typed `Notification`."
  [^ControlEvent event]
  (merge {:event/kind (.kind event)
          :event/fields (vec (.fields event))
          :event/value (.orElse (.value event) nil)}
         (notification-data (.notification event))))

(extend-protocol p/Datafiable
  CapturedServer
  (datafy [capture] (from-capture capture))
  Session
  (datafy [session] (from-session session))
  Window
  (datafy [window] (from-window window))
  Pane
  (datafy [pane] (from-pane pane))
  Client
  (datafy [client] (from-client client))
  ControlEvent
  (datafy [event] (from-control-event event)))

(defn- invalid-diff! [message reason]
  (throw (ex-info message
                  {:tmux/error :tmux/invalid-data
                   :tmux/operation :diff
                   :tmux/phase :validation
                   :tmux/dispatch :not-dispatched
                   :tmux/reason reason})))

(defn- validate-snapshot! [snap]
  (when-not (map? snap)
    (invalid-diff! "Expected a snapshot map" :invalid-value))
  (let [ident (:tmux/identity snap)
        start-time (:tmux/server-start-time snap)]
    (when-not (and (map? ident)
                   (string? (:tmux/realm ident))
                   (string? (:tmux/server ident))
                   (integer? (:tmux/pid ident))
                   (integer? start-time))
      (invalid-diff! "Snapshot is missing required server identity or start time" :missing-identity))
    (doseq [k [:tmux/sessions :tmux/windows :tmux/panes :tmux/clients]]
      (when-not (sequential? (get snap k))
        (invalid-diff! (str "Snapshot is missing collection " k) :invalid-value))))
  ;; Validate row shapes and detect inconsistent duplicates BEFORE checking server replacement.
  (let [check-dups (fn [kind rows key-fn proj-fn]
                     (reduce (fn [acc row]
                               (when-not (map? row)
                                 (invalid-diff! (str "Malformed " kind " row") :invalid-value))
                               (let [k (key-fn row)
                                     p (proj-fn row)]
                                 (when (nil? k)
                                   (invalid-diff! (str "Malformed " kind " key") :invalid-value))
                                 (when (and (contains? acc k) (not= (get acc k) p))
                                   (invalid-diff! (str "Inconsistent duplicate " kind " observation") :inconsistent-duplicate))
                                 (assoc acc k p)))
                             {}
                             rows))
        sessions (check-dups :session (:tmux/sessions snap) :session/id
                             #(do (when-not (and (string? (:session/id %))
                                                 (string? (:session/name %))
                                                 (boolean? (:session/attached? %)))
                                    (invalid-diff! "Malformed session row" :invalid-value))
                                  (select-keys % [:session/name :session/attached?])))
        windows (check-dups :window (:tmux/windows snap) :window/id
                            #(do (when-not (and (string? (:window/id %))
                                                (string? (:window/name %))
                                                (integer? (:window/width %))
                                                (integer? (:window/height %))
                                                (string? (:window/layout %)))
                                   (invalid-diff! "Malformed window row" :invalid-value))
                                 (select-keys % [:window/name :window/width :window/height :window/layout])))
        links (check-dups :link (:tmux/windows snap)
                          #(let [l (:tmux/link %)]
                             (when-not (and (map? l) (string? (:session/id l)) (integer? (:window/index l)))
                               (invalid-diff! "Malformed window link" :invalid-value))
                             [(:session/id l) (:window/index l)])
                          #(do (when-not (and (string? (:window/id %)) (boolean? (:window/active? %)))
                                 (invalid-diff! "Malformed link projection" :invalid-value))
                               (select-keys % [:window/id :window/active?])))
        panes (check-dups :pane (:tmux/panes snap) :pane/id
                          #(let [l (:tmux/link %)]
                             (when-not (and (string? (:pane/id %))
                                            (map? l) (string? (:window/id l))
                                            (integer? (:pane/index %))
                                            (boolean? (:pane/active? %))
                                            (string? (:pane/current-command %))
                                            (or (nil? (:pane/floating? %)) (boolean? (:pane/floating? %)))
                                            (integer? (:pane/width %))
                                            (integer? (:pane/height %))
                                            (integer? (:pane/left %))
                                            (integer? (:pane/top %))
                                            (string? (:pane/title %))
                                            (string? (:pane/current-path %))
                                            (or (nil? (:pane/pid %)) (integer? (:pane/pid %)))
                                            (map? (:pane/edges %)))
                               (invalid-diff! "Malformed pane row" :invalid-value))
                             (assoc (select-keys % [:pane/index :pane/active? :pane/current-command
                                                    :pane/floating? :pane/width :pane/height
                                                    :pane/left :pane/top :pane/title
                                                    :pane/current-path :pane/pid :pane/edges])
                                    :window/id (:window/id l))))
        clients (check-dups :client (:tmux/clients snap) :client/name
                            #(do (when-not (and (string? (:client/name %))
                                                (or (nil? (:client/session %))
                                                    (and (map? (:client/session %))
                                                         (string? (:session/id (:client/session %))))))
                                   (invalid-diff! "Malformed client row" :invalid-value))
                                 {:client/session-id (some-> (:client/session %) :session/id)}))]
    {:realm (get-in snap [:tmux/identity :tmux/realm])
     :server (get-in snap [:tmux/identity :tmux/server])
     :pid (get-in snap [:tmux/identity :tmux/pid])
     :start-time (:tmux/server-start-time snap)
     :session sessions :window windows :link links :pane panes :client clients}))

(defn- diff-kind [kind before-map after-map]
  (let [all-keys (sort (into (set (keys before-map)) (keys after-map)))]
    (keep (fn [k]
            (let [b (get before-map k)
                  a (get after-map k)]
              (when (not= b a)
                {:change/kind kind :change/key k :change/before b :change/after a})))
          all-keys)))

(defn diff
  "Computes a pure, deterministic vector of changes between two snapshots.
  Accepts full or detached EDN snapshots. Rejects malformed snapshots, unrelated
  endpoints, missing PID/start-time, and inconsistent duplicate observations with
  `:tmux/error` `:tmux/invalid-data`. Emits a single `:server-replaced` change
  when the same endpoint changed PID or `:tmux/server-start-time`."
  [before after]
  (let [b (validate-snapshot! before)
        a (validate-snapshot! after)]
    (when-not (and (= (:realm b) (:realm a))
                   (= (:server b) (:server a)))
      (invalid-diff! "Snapshots belong to different tmux endpoints" :different-endpoint))
    (if (or (not= (:pid b) (:pid a))
            (not= (:start-time b) (:start-time a)))
      [{:change/kind :server-replaced
        :change/key [(:realm a) (:server a)]
        :change/before {:tmux/pid (:pid b) :tmux/server-start-time (:start-time b)}
        :change/after {:tmux/pid (:pid a) :tmux/server-start-time (:start-time a)}}]
      (vec (mapcat #(diff-kind % (get b %) (get a %))
                   [:session :window :link :pane :client])))))
