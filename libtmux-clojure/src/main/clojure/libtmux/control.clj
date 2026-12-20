(ns libtmux.control
  "Explicit control replies through [[attach!]] and [[send!]].
  [[subscribe!]], [[next!]], and [[terminal]] expose owned bounded output streams.
  Control needs tmux 3.7 or newer; an older daemon is refused before
  any client is attached, with `:tmux/error` `:tmux/unsupported-feature`."
  (:require [libtmux.core :as tmux]
            [libtmux.data :as data])
  (:import [io.github.libtmux PaneId Session Server]
           [io.github.libtmux.control ControlClient ControlReply Delivery$Event Delivery$Gap
            EventSubscription EventSubscription$Termination PaneOutput PaneOutputDecoder]
           [io.github.libtmux.snapshot ServerMirror ServerMirror$Capture]
           [io.github.libtmux.exception CommandRejectedException ControlEndedException
            DispatchException DispatchException$TimedOut LibTmuxException
            MalformedResponseException ServerClosedException ServerUnavailableException
            TargetGoneException UnencodableTextException UnsupportedFeatureException]
           [java.lang AutoCloseable]
           [java.nio ByteBuffer]
           [java.time Duration]
           [java.util Optional]
           [java.util.concurrent TimeUnit]
           [java.util.concurrent.locks ReentrantLock]))

(set! *warn-on-reflection* true)

(defn- invalid!
  ([operation] (invalid! operation :invalid-value nil))
  ([operation reason] (invalid! operation reason nil))
  ([operation reason option]
   (throw (ex-info (case reason
                     :unknown-key "Unknown option key for control operation"
                     :missing-ref "Captured data has no :tmux/ref handle"
                     :edited-observation "Captured map identity or placement fields do not match its :tmux/ref handle"
                     :wrong-target "Unexpected target handle for control operation"
                     "Invalid control operation arguments")
                   (cond-> {:tmux/error :tmux/validation :tmux/operation operation
                            :tmux/phase :validation :tmux/dispatch :not-dispatched
                            :tmux/effects :none :tmux/reason reason}
                     option (assoc :tmux/option option))))))

(defn- positive? [value limit]
  (and (integer? value) (<= 1 value limit)))

(defn- duration? [value]
  (and (instance? Duration value) (not (.isNegative ^Duration value))))

(defn- perform! [operation f]
  (io!
   (let [read? (#{:control/next :control/await-newer} operation)
         translate (fn [cause]
                     (let [refused? (instance? UnsupportedFeatureException cause)
                           rejected? (instance? CommandRejectedException cause)
                           dispatch (cond
                                      refused? :not-dispatched
                                      (instance? DispatchException cause)
                                      (case (.name (.outcome ^DispatchException cause))
                                        "NOT_DISPATCHED" :not-dispatched
                                        :unknown)
                                      (instance? ServerClosedException cause)
                                      (case (.name (.outcome ^ServerClosedException cause))
                                        "NOT_DISPATCHED" :not-dispatched
                                        "COMPLETE" :complete
                                        :unknown)
                                      :else :unknown)
                           error (cond
                                   refused? :tmux/unsupported-feature
                                   (instance? TargetGoneException cause) :tmux/not-found
                                   (instance? ServerUnavailableException cause) :tmux/server-unavailable
                                   (instance? ServerClosedException cause) :tmux/closed
                                   rejected? (tmux/rejected-kind cause)
                                   (instance? MalformedResponseException cause) :tmux/malformed-response
                                   (instance? UnencodableTextException cause) :tmux/unencodable-text
                                   (instance? ControlEndedException cause) :tmux/control-ended
                                   (instance? DispatchException$TimedOut cause) :tmux/timeout
                                   :else :tmux/transport)]
                       (ex-info "Control operation failed"
                                {:tmux/error error
                                 :tmux/operation operation
                                 :tmux/phase (cond refused? :validation rejected? :execution :else :protocol)
                                 :tmux/dispatch dispatch
                                 :tmux/effects (if (or read? refused? (= :not-dispatched dispatch))
                                                 :none :possible)} cause)))]
     (when (and tmux/*execution-check* (not= :control/close operation))
       (tmux/*execution-check* {:operation operation :kind (if read? :wait :mutation)}))
     (try (f)
          (catch LibTmuxException cause (throw (translate cause)))
          (catch ServerClosedException cause (throw (translate cause)))))))

(deftype ^:private Connection [^ControlClient client identity]
  AutoCloseable
  (close [_] (io! (.close client))))
(alter-meta! #'->Connection assoc :private true)

(defn attach!
  "Attaches an owned control client to an explicit Session handle or unedited captured map.
  Close releases this client, never its server. Use a dedicated connection
  when cancellation must not affect other requests and subscriptions.
  [[send!]] sends protocol argv; [[subscribe!]] observes output on this connection."
  (^java.lang.AutoCloseable [session] (attach! session (Duration/ofSeconds 10)))
  (^java.lang.AutoCloseable [session timeout]
   (let [^Session session (tmux/ref! :control/attach session [Session])]
     (when-not (and (duration? timeout) (not (.isZero ^Duration timeout)))
       (invalid! :control/attach))
     (perform! :control/attach
               #(let [captured (tmux/refresh! session)
                      ^Session reference (:tmux/ref captured)]
                  (when-not reference
                    (throw (ex-info "Control session no longer exists"
                                    {:tmux/error :tmux/not-found
                                     :tmux/operation :control/attach
                                     :tmux/phase :validation :tmux/dispatch :not-dispatched
                                     :tmux/effects :none})))
                  (Connection. (.control ^Server (.server reference) reference timeout)
                               (dissoc (:tmux/identity captured) :tmux/kind :tmux/id)))))))

(defn- reply-data [^ControlReply reply]
  {:reply/status (case (.name (.outcome reply))
                   "COMPLETE" :complete "FAILED" :failed
                   "SKIPPED" :skipped :unknown)
   :reply/lines (vec (.lines reply))
   :operation/completion :unverified})

(defn send!
  "Sends argv and returns protocol status, lines, and unverified completion.
  A complete reply does not prove deferred work finished. Cancelling an active
  send can end this connection and its other requests and subscriptions.
  [[libtmux.core/raw!]] uses process execution; [[subscribe!]] observes unsolicited output."
  ([connection argv] (send! connection argv (Duration/ofMillis 900)))
  ([connection argv timeout]
   (when-not (and (instance? Connection connection)
                  (vector? argv) (seq argv) (every? string? argv)
                  (duration? timeout) (not (.isZero ^Duration timeout)))
     (invalid! :control/send))
   (perform! :control/send
             #(reply-data (.send ^ControlClient (.-client ^Connection connection)
                                 ^java.util.List argv timeout)))))

;; One reader at a time: the Java subscription refuses overlapping reads, so reads queue on
;; read-lock and a timed read counts that wait against its budget.
(deftype ^:private OutputStream [^EventSubscription subscription identity options state read-lock]
  AutoCloseable
  (close [_] (io! (.close subscription))))
(alter-meta! #'->OutputStream assoc :private true)

(defn subscribe!
  "Creates a closeable output subscription borrowing its connection.
  `:encoding` is `:bytes` (caller-owned byte arrays) or `:utf-8` (incremental text
  per pane, reset after this subscription's gaps; malformed bytes use \\xHH).
  `:decoder-capacity` bounds partial-pane state (default 1024); an eviction is
  reported with `:decoder/reset` `:capacity` and a cumulative `:decoder/resets`.
  `:capacity` bounds queued events; `:max-bytes` bounds their unescaped payload
  (default 16 MiB).
  Oldest events are dropped until both bounds fit; an oversized event drops
  the queued prefix and itself. The next read is a `:gap` with byte/event loss.
  Readers compete; create separate subscriptions for independent fan-out.
  [[next!]] reads deliveries; [[terminal]] reports the drained end; [[close!]] stops locally."
  (^java.lang.AutoCloseable [connection] (subscribe! connection {}))
  (^java.lang.AutoCloseable [connection options]
   (when-not (and (instance? Connection connection) (map? options)
                  (every? #{:encoding :capacity :max-bytes :decoder-capacity} (keys options)))
     (invalid! :control/subscribe))
   (let [options (merge {:encoding :bytes :capacity 256 :max-bytes 16777216
                         :decoder-capacity 1024} options)
         {:keys [encoding capacity max-bytes decoder-capacity]} options]
     (when-not (and (#{:bytes :utf-8} encoding) (positive? capacity Integer/MAX_VALUE)
                    (positive? max-bytes Long/MAX_VALUE)
                    (positive? decoder-capacity Integer/MAX_VALUE))
       (invalid! :control/subscribe))
     (perform! :control/subscribe
               #(OutputStream.
                 (.subscribeOutput ^ControlClient (.-client ^Connection connection) (int capacity) (long max-bytes))
                 (.-identity ^Connection connection) options
                 (atom (cond-> {:sequence 0}
                         (= encoding :utf-8) (assoc :decoder (PaneOutputDecoder. (int decoder-capacity)))))
                 (ReentrantLock.))))))

(defn- loss-data [^EventSubscription subscription]
  {:upstream/events (.droppedCount subscription)
   :upstream/bytes (.droppedBytes subscription)})

(defn terminal
  "Returns the single recorded stream outcome, or `nil` until a reader drains it.
  `:reason` is `:closed`, `:completed`, `:control-exit`, `:transport-failure`,
  `:protocol-failure`, or `:unknown`. A control exit does not prove daemon death;
  `:cause` preserves the original exception and may contain sensitive content.
  Text streams include `:trailing-text` keyed by pane ID for
  incomplete final bytes rendered as \\xHH.
  [[next!]] records this outcome after buffered deliveries have drained."
  [^OutputStream stream]
  (:terminal @(.-state stream)))

(defn- end! [^OutputStream stream]
  (let [^EventSubscription subscription (.-subscription stream)
        ^EventSubscription$Termination ended (.orElseThrow (.termination subscription))
        cause (.orElse (.cause ended) nil)
        ^PaneOutputDecoder decoder (:decoder @(.-state stream))
        outcome (cond-> {:reason (case (.name (.reason ended))
                                  "CLOSED" :closed "COMPLETED" :completed
                                  "CONTROL_EXIT" :control-exit
                                  "TRANSPORT_FAILURE" :transport-failure
                                  "PROTOCOL_FAILURE" :protocol-failure
                                  :unknown)
                         :loss (loss-data subscription)}
                  decoder (assoc :trailing-text
                                 (into {} (map (fn [[pane text]] [(.value ^PaneId pane) text]))
                                       (.finish decoder))
                                 :decoder/resets (.resetCount decoder))
                  cause (assoc :cause cause))]
    (:terminal (swap! (.-state stream)
                      #(if (:terminal %) % (assoc % :terminal outcome))))))

(defn- bytes-of [^PaneOutput output]
  (let [^ByteBuffer buffer (.bytes output)
        octets (byte-array (.remaining buffer))]
    (.get buffer octets)
    octets))

(defn- delivery-data [^OutputStream stream delivery]
  (let [state (.-state stream)
        ^EventSubscription subscription (.-subscription stream)
        ^PaneOutputDecoder decoder (:decoder @state)]
    (if (instance? Delivery$Gap delivery)
      (do
        (when decoder (.reset decoder))
        (cond-> {:stream/status :gap
                 :gap/events (.missed ^Delivery$Gap delivery)
                 :loss (loss-data subscription)}
          decoder (assoc :decoder/reset :gap :decoder/resets (.resetCount decoder))))
      (let [^PaneOutput output (.value ^Delivery$Event delivery)
            before (when decoder (.resetCount decoder))
            payload (if decoder (.decode decoder output) (bytes-of output))
            current (swap! state update :sequence inc)]
        (cond-> {:stream/status :event
                 :event/sequence (:sequence current)
                 :tmux/identity (assoc (.-identity stream) :tmux/kind :pane :tmux/id (.value (.pane output)))
                 :pane/id (.value (.pane output))
                 (if decoder :output/text :output/bytes) payload
                 :loss (loss-data subscription)}
          decoder (assoc :decoder/resets (.resetCount decoder))
          (and decoder (> (.resetCount decoder) before)) (assoc :decoder/reset :capacity))))))

(defn- read-delivery! ^Optional [^EventSubscription subscription ^Duration timeout]
  (if timeout (.next subscription timeout) (.next subscription)))

(defn next!
  "Reads one event, gap, timeout, or terminal map; never uses `nil` for termination.
  A `:gap` names the events dropped since the previous read and precedes the
  events that remain. The optional nonnegative Duration includes waiting for
  another reader. Sequence numbers order the events of this stream. Close wakes
  a reader. Termination drains queued deliveries before the final outcome;
  intentionally closing this subscription discards its pending deliveries.
  [[subscribe!]] sets bounds; [[close!]] wakes a blocked reader."
  ([stream] (next! stream nil))
  ([stream timeout]
   (when-not (and (instance? OutputStream stream) (or (nil? timeout) (duration? timeout)))
     (invalid! :control/next))
   (let [^OutputStream stream stream]
     (perform! :control/next
               #(let [^ReentrantLock lock (.-read-lock stream)
                      started (System/nanoTime)
                      budget (when timeout
                               (try (.toNanos ^Duration timeout)
                                    (catch ArithmeticException _ Long/MAX_VALUE)))
                      acquired (if budget (.tryLock lock budget TimeUnit/NANOSECONDS)
                                   (do (.lockInterruptibly lock) true))]
                  (if-not acquired
                    {:stream/status :timeout}
                    (try
                      (if-let [outcome (terminal stream)]
                        {:stream/status :terminal :stream/terminal outcome}
                        (let [^EventSubscription subscription (.-subscription stream)
                              ^Optional delivery (read-delivery!
                                                  subscription
                                                  (when budget
                                                    (Duration/ofNanos
                                                     (max 0 (- budget (- (System/nanoTime) started))))))]
                          (cond
                            (.isPresent delivery) (delivery-data stream (.get delivery))
                            (.isClosed subscription)
                            (let [^Optional pending (.poll subscription)]
                              (if (.isPresent pending)
                                (delivery-data stream (.get pending))
                                {:stream/status :terminal :stream/terminal (end! stream)}))
                            :else {:stream/status :timeout})))
                      (finally (.unlock lock)))))))))

(deftype ^:private Watch [^ServerMirror mirror]
  AutoCloseable
  (close [_] (io! (.close mirror))))
(alter-meta! #'->Watch assoc :private true)

(defn close!
  "Closes a connection, subscription, or watch. Closing a subscription or watch
  leaves its borrowed connection/server open; closing a connection affects all its subscribers.
  Local closure remains available after [[libtmux.async/cancel!]].
  [[terminal]] inspects a drained subscription; [[attach!]] opens another connection."
  [resource]
  (when-not (or (instance? Connection resource)
                (instance? OutputStream resource)
                (instance? Watch resource))
    (invalid! :control/close))
  (perform! :control/close #(.close ^AutoCloseable resource)))

(defn alive?
  "Returns true if this control connection is still open and running."
  [connection]
  (when-not (instance? Connection connection)
    (invalid! :control/alive? :wrong-target))
  (io! (.isAlive ^ControlClient (.-client ^Connection connection))))

(defn watch!
  "Opens an owned latest-state watcher backed by Java ServerMirror over an anchor
  Session handle or unedited session map. Options are `:attach-timeout` (positive
  Duration, default 10s) and `:refresh-every` (nonnegative Duration, default zero
  which disables periodic rebuilds). Needs tmux 3.7+; older daemons refuse cleanly
  leaving zero clients. Close with `with-open` or [[close!]]."
  (^AutoCloseable [session] (watch! session {}))
  (^AutoCloseable [session options]
   (when-not (map? options)
     (invalid! :control/watch :invalid-value))
   (when-not (every? #{:attach-timeout :refresh-every} (keys options))
     (invalid! :control/watch :unknown-key))
   (let [attach-timeout (get options :attach-timeout (Duration/ofSeconds 10))
         refresh-every (get options :refresh-every Duration/ZERO)]
     (when-not (and (duration? attach-timeout) (not (.isZero ^Duration attach-timeout)))
       (invalid! :control/watch :invalid-value :attach-timeout))
     (when-not (duration? refresh-every)
       (invalid! :control/watch :invalid-value :refresh-every))
     (let [^Session ref (tmux/ref! :control/watch session [Session])]
       (perform! :control/watch
                 #(Watch. (ServerMirror/open ref attach-timeout refresh-every)))))))

(defn current
  "Returns `{:epoch n :snapshot snap}` for the latest published capture without I/O.
  Readable after [[close!]]."
  [watch]
  (when-not (instance? Watch watch)
    (invalid! :control/current :wrong-target))
  (let [^ServerMirror$Capture cap (.currentCapture ^ServerMirror (.-mirror ^Watch watch))]
    {:epoch (.epoch cap)
     :snapshot (data/from-capture (.capture cap))}))

(defn await-newer!
  "Waits for a publication newer than `epoch` within a nonnegative Duration (zero polls).
  Always delivers a final unread publication before reporting terminal.
  Returns `{:stream/status :event :epoch n :snapshot snap :skipped-epochs k}`,
  `{:stream/status :timeout}`, or `{:stream/status :terminal :stream/terminal {...}}`."
  [watch epoch timeout]
  (when-not (instance? Watch watch)
    (invalid! :control/await-newer :wrong-target))
  (when-not (and (integer? epoch) (<= 0 epoch))
    (invalid! :control/await-newer :invalid-value))
  (when-not (duration? timeout)
    (invalid! :control/await-newer :invalid-value))
  (let [^ServerMirror mirror (.-mirror ^Watch watch)]
    (perform! :control/await-newer
              #(let [opt (.awaitNewer mirror (long epoch) ^Duration timeout)]
                 (if (.isPresent opt)
                   (let [;; ServerMirror.awaitNewer returns Optional<View> without CapturedServer.
                         cap (.currentCapture mirror)
                         new-epoch (.epoch cap)]
                     {:stream/status :event
                      :epoch new-epoch
                      :snapshot (data/from-capture (.capture cap))
                      :skipped-epochs (max 0 (dec (- new-epoch (long epoch))))})
                   (if (.isEnded mirror)
                     (let [cause (.orElse (.cause mirror) nil)
                           reason (cond
                                    (nil? cause) :closed
                                    (instance? TargetGoneException cause) :target-gone
                                    :else :failed)]
                       {:stream/status :terminal
                        :stream/terminal (cond-> {:reason reason}
                                           cause (assoc :cause cause))})
                     {:stream/status :timeout}))))))

(defn subscribe-events!
  "Creates an owned raw control-event subscription returning a Java
  `EventSubscription<ControlEvent>` (`AutoCloseable`) for low-level interop.
  `:capacity` bounds queued events (default 256).
  Use [[subscribe!]] for Clojure output maps and [[watch!]] for mirrored snapshots."
  (^AutoCloseable [connection] (subscribe-events! connection {}))
  (^AutoCloseable [connection options]
   (when-not (and (instance? Connection connection) (map? options)
                  (every? #{:capacity} (keys options)))
     (invalid! :control/subscribe-events))
   (let [capacity (get options :capacity 256)]
     (when-not (positive? capacity Integer/MAX_VALUE)
       (invalid! :control/subscribe-events :invalid-value :capacity))
     (perform! :control/subscribe-events
               #(.subscribeEvents ^ControlClient (.-client ^Connection connection) (int capacity))))))
