(ns libtmux.core-integration-test
  (:require [clojure.test :refer [deftest is]]
            [libtmux.control :as control]
            [libtmux.core :as tmux]
            [libtmux.data :as data]
            [libtmux.internal.control-gate :as gate]
            [libtmux.internal.fixture :as fixture])
  (:import [io.github.libtmux Server TmuxVersion]
           [java.lang AutoCloseable]))

(deftest typed-effects-preserve-captured-data-and-explicit-reference
  (fixture/with-owned-server
   (fn [{:keys [server]}]
     (let [session (tmux/new-session! server {:name "effects" :window-name "first"})
           window (first (data/windows session))
           pane (first (data/panes window))
           renamed (tmux/rename! (:tmux/ref session) "renamed")]
       (is (thrown? clojure.lang.ExceptionInfo (tmux/rename! (assoc session :session/name "edited") "rejected")))
       (is (= "effects" (:session/name session)))
       (is (= "renamed" (:session/name renamed)))
       (is (nil? (tmux/find-session! server "missing")))
       (is (= "renamed" (:session/name (tmux/refresh! (:tmux/ref session)))))
       (tmux/set-option! (:tmux/ref session) "@clj" "literal #{pane_id}")
       (is (= "literal #{pane_id}" (get (tmux/options! (:tmux/ref session)) "@clj")))
       (tmux/unset-option! (:tmux/ref session) "@clj")
       (is (nil? (get (tmux/options! (:tmux/ref session)) "@clj")))
       (tmux/set-environment! (:tmux/ref session) "CLJ_TEST" "literal")
       (is (= "literal" (get-in (tmux/environment! (:tmux/ref session)) [:environment/values "CLJ_TEST"])))
       (tmux/remove-environment! (:tmux/ref session) "CLJ_TEST")
       (is (contains? (:environment/removed (tmux/environment! (:tmux/ref session))) "CLJ_TEST"))
       (tmux/unset-environment! (:tmux/ref session) "CLJ_TEST")
       (is (not (contains? (:environment/removed (tmux/environment! (:tmux/ref session))) "CLJ_TEST")))
       (tmux/set-hook! (:tmux/ref session) "after-new-window" ["display-message" "first"])
       (tmux/append-hook! (:tmux/ref session) "after-new-window" ["display-message" "second"])
       (is (= 2 (count (get (tmux/hooks! (:tmux/ref session)) "after-new-window"))))
       (tmux/unset-hook! (:tmux/ref session) "after-new-window")
       (tmux/set-buffer! server "clj" "literal\ntext")
       (is (= "literal\ntext" (tmux/show-buffer! server "clj")))
       (is (some #(= "clj" (:buffer/name %)) (tmux/buffers! server)))
       (if (.atLeast (.version ^io.github.libtmux.Server server)
                     (io.github.libtmux.TmuxVersion. 3 4 ""))
         (tmux/delete-buffer! server "clj")
         (let [error (try (tmux/delete-buffer! server "clj")
                          (catch clojure.lang.ExceptionInfo e e))]
           (is (= :tmux/unsupported-feature (:tmux/error (ex-data error))))
           (is (= :not-dispatched (:tmux/dispatch (ex-data error))))))
       (is (= (:pane/id pane) (tmux/expand! (:tmux/ref pane) "#{pane_id}")))
       (is (vector? (tmux/capture! (:tmux/ref pane) {:from :history})))
       (let [created (tmux/new-window! (:tmux/ref session) {:name "second" :detached? true})
             split (tmux/split-pane! (:tmux/ref (first (data/panes created)))
                                    {:direction :right :percent 30})]
         (is (= "second" (:window/name created)))
         (is (string? (:pane/id split)))
         (tmux/select! (:tmux/ref split))
         (is (:pane/active? (tmux/refresh! (:tmux/ref split))))
         (tmux/resize! (:tmux/ref split) 20 10)
         (tmux/kill! (:tmux/ref split))
         (is (nil? (tmux/refresh! (:tmux/ref split)))))
       (tmux/kill! (:tmux/ref renamed))
       (is (nil? (tmux/find-session! server "renamed")))))))

(deftest contextual-refresh-does-not-escape-unlinked-session
  (fixture/with-owned-server
   (fn [{:keys [server]}]
     (let [first-session (tmux/new-session! server {:name "link-first"})
           second-session (tmux/new-session! server {:name "link-second"})
           window (first (data/windows first-session))]
       (tmux/link-window! (:tmux/ref window) (:tmux/ref second-session))
       (let [linked (first (filter #(= (:window/id window) (:window/id %))
                                   (data/windows (tmux/refresh! (:tmux/ref second-session)))))
             pane (first (data/panes linked))]
         (is (data/same-entity? (first (data/panes window)) pane))
         (is (not (data/same-link? (first (data/panes window)) pane)))
         (tmux/unlink-window! (:tmux/ref linked))
         (is (nil? (tmux/refresh! (:tmux/ref linked))))
         (is (nil? (tmux/refresh! (:tmux/ref pane))))
         (is (some? (tmux/refresh! (:tmux/ref window)))))))))

(deftest typed-client-operations-switch-and-detach-the-captured-client
  (gate/with-control-server
   (fn [{:keys [server]}]
     (let [source (tmux/new-session! server {:name "client-source"})
           target (tmux/new-session! server {:name "client-target"})]
       (with-open [^AutoCloseable connection (control/attach! (:tmux/ref source))]
         (let [client (data/one-or-none (tmux/clients! server))]
           (is (some? client))
           (is (nil? (tmux/switch-client! (:tmux/ref client) (:tmux/ref target))))
           (is (= "client-target"
                  (get-in (tmux/refresh! (:tmux/ref client))
                          [:client/session :session/name])))
           (is (nil? (tmux/detach-client! (:tmux/ref client))))
           (is (nil? (tmux/refresh! (:tmux/ref client))))
           (is (seq (tmux/sessions! server)))))))))

(deftest closing-resources-does-not-kill-borrowed-server
  (fixture/with-owned-server
   (fn [{:keys [server socket binary]}]
     (let [owned (tmux/open! {:socket-path socket :binary binary})
           captured (tmux/snapshot! owned)]
       (tmux/close! owned)
       (is (seq (:tmux/sessions captured)))
       (is (seq (tmux/sessions! server)))
       (let [error (try (tmux/snapshot! owned) (catch clojure.lang.ExceptionInfo e e))]
         (is (= :tmux/closed (:tmux/error (ex-data error)))))))))

(deftest mutation-followed-by-capture-failure-is-not-safe-to-retry
  (fixture/with-owned-server
   (fn [{:keys [server]}]
     (let [cause (ex-info "capture failed" {:tmux/error :tmux/transport :tmux/dispatch :not-dispatched})
           error (with-redefs [data/from-session (fn [_] (throw cause))]
                   (try (tmux/new-session! server {:name "mutation-applied"})
                        (catch clojure.lang.ExceptionInfo e e)))]
       (is (identical? cause (.getCause ^Throwable error)))
       (is (= :unknown (:tmux/dispatch (ex-data error))))
       (is (= :possible (:tmux/effects (ex-data error))))
       (is (some? (tmux/find-session! server "mutation-applied")))))))

(deftest refresh-fences-reindex-and-replacement-slots
  (fixture/with-owned-server
   (fn [{:keys [server]}]
     (let [session (tmux/new-session! server {:name "reindex"})
           original (first (data/windows session))
           original-pane (first (data/panes original))]
       (tmux/move-window! (:tmux/ref original) (:tmux/ref session) 7)
       (is (nil? (tmux/refresh! (:tmux/ref original))))
       (is (nil? (tmux/refresh! (:tmux/ref original-pane))))
       (let [moved (first (data/windows (tmux/refresh! (:tmux/ref session))))
             replacement (tmux/new-window! (:tmux/ref session)
                                          {:name "replacement" :index (:window/index original)})
             error (try (tmux/select! (:tmux/ref original))
                        (catch clojure.lang.ExceptionInfo e e))]
         (is (data/same-entity? original moved))
         (is (not (data/same-link? original moved)))
         (is (not (data/same-entity? original replacement)))
         (is (nil? (tmux/refresh! (:tmux/ref original))))
         (is (= :tmux/not-found (:tmux/error (ex-data error))))
         (is (:window/active? (tmux/refresh! (:tmux/ref replacement)))))))))

(deftest split-retains-the-callers-linked-window-context
  (fixture/with-owned-server
   (fn [{:keys [server]}]
     (let [session (tmux/new-session! server {:name "split-links"})
           window (first (data/windows session))
           target (str (:session/id session) ":9")]
       (is (zero? (:command/exit-code (tmux/raw! server ["link-window" "-s" (:window/id window) "-t" target]))))
       (let [linked (first (filter #(= 9 (:window/index %)) (tmux/windows! server)))
             pane (first (data/panes linked))
             created (tmux/split-pane! (:tmux/ref pane) {:direction :right})]
         (is (= (:tmux/link pane) (:tmux/link created)))
         (is (not= (:pane/id pane) (:pane/id created)))
         (tmux/unlink-window! (:tmux/ref linked))
         (is (nil? (tmux/refresh! (:tmux/ref pane))))
         (is (nil? (tmux/refresh! (:tmux/ref created))))
         (is (zero? (:command/exit-code (tmux/raw! server ["link-window" "-s" (:window/id window) "-t" target]))))
         (let [restored (tmux/refresh! (:tmux/ref created))]
           (is (data/same-link? created restored))))))))

(deftest two-handle-effects-reject-cross-endpoint-references
  (fixture/with-owned-server
   (fn [{left :server}]
     (fixture/with-owned-server
      (fn [{right :server}]
        (let [left-session (first (tmux/sessions! left))
              left-window (first (data/windows left-session))
              left-pane (first (data/panes left-window))
              right-session (first (tmux/sessions! right))
              right-window (first (data/windows right-session))]
          (doseq [operation [#(tmux/link-window! (:tmux/ref left-window) (:tmux/ref right-session))
                             #(tmux/move-window! (:tmux/ref left-window) (:tmux/ref right-session) 9)
                             #(tmux/join-pane! (:tmux/ref left-pane) (:tmux/ref right-window))]]
            (let [error (try (operation) (catch clojure.lang.ExceptionInfo e e))]
              (is (= :tmux/validation (:tmux/error (ex-data error))))
              (is (= :not-dispatched (:tmux/dispatch (ex-data error))))
              (is (instance? IllegalArgumentException (.getCause ^Throwable error)))))
          (is (= 1 (count (tmux/windows! left))))
          (is (= 1 (count (tmux/windows! right))))))))))

(deftest singleton-command-is-a-literal-executable-with-no-arguments
  (fixture/with-owned-server
   (fn [{:keys [server socket binary]}]
     (let [script (.resolve (.getParent ^java.nio.file.Path socket) "literal executable;name")]
       (java.nio.file.Files/writeString script "#!/bin/sh\n[ \"$#\" -eq 0 ] || exit 1\n\"$CLJ_TMUX\" -S \"$CLJ_SOCKET\" wait-for -S singleton-started\nexec /bin/cat\n"
                                       (make-array java.nio.file.OpenOption 0))
       (java.nio.file.Files/setPosixFilePermissions
        script (java.nio.file.attribute.PosixFilePermissions/fromString "rwx------"))
       (try
         (let [session (tmux/new-session! server {:name "literal-executable" :command [(str script)]
                                                   :environment {"CLJ_TMUX" binary "CLJ_SOCKET" (str socket)}})]
           (is (= :signalled (tmux/await-channel! server "singleton-started"
                                                (java.time.Duration/ofMillis 500))))
           (is (= "literal-executable" (:session/name session)))
           (is (= 1 (count (data/panes session)))))
         (finally (java.nio.file.Files/deleteIfExists script)))))))

(deftest command-groups-attribute-reads-partial-failure-and-dependent-layout
  (fixture/with-owned-server
   (fn [{:keys [server]}]
     (let [session (first (tmux/sessions! server))
           pane (first (data/panes session))
           reads (mapv (fn [index] ["display-message" "-p" "-t" (:pane/id pane)
                                    (str index ":#{pane_id}")]) (range 4))]
       (doseq [run [tmux/batch! tmux/chain!]]
         (let [results (run server reads)]
           (is (= [:complete :complete :complete :complete] (mapv :operation/outcome results)))
           (is (= (mapv #(vector (str % ":" (:pane/id pane))) (range 4))
                  (mapv :operation/stdout results))))
         (let [results (run server [["set-buffer" "-b" "group-before" "applied"]
                                    ["select-pane" "-t" "%999999999"]
                                    ["set-buffer" "-b" "group-after" "skipped"]])]
           (is (= [:complete :failed :skipped] (mapv :operation/outcome results)))
           (is (= "applied" (tmux/show-buffer! server "group-before")))
           (is (not-any? #(= "group-after" (:buffer/name %)) (tmux/buffers! server)))))
       (let [results (tmux/chain! server [["new-window" "-t" (:session/id session) "-n" "group-layout"]
                                          ["split-window" "-h"]
                                          ["select-layout" "even-horizontal"]
                                          ["display-message" "-p" "#{window_name}:#{window_panes}"]])]
         (is (= [:complete :complete :complete :complete] (mapv :operation/outcome results)))
         (is (= ["group-layout:2"] (:operation/stdout (last results)))))))))

(deftest waiting-groups-reserve-release-capacity
  (fixture/with-owned-server
   (fn [{:keys [server]}]
     (with-open [transport (io.github.libtmux.transport.ProcessTransport. 2)
                 shared (io.github.libtmux.Server/using (.config ^io.github.libtmux.Server server) transport)]
       (doseq [run [tmux/batch! tmux/chain!]]
         (let [result (promise)
               worker (Thread/startVirtualThread
                       ^Runnable (fn []
                                   (deliver result
                                            (try (run shared [["wait-for" "-S" "group-started"]
                                                               ["wait-for" "group-release"]]
                                                      {:kind :wait})
                                                 (catch Exception e e)))))]
           (try
             (is (= :signalled (tmux/await-channel! server "group-started" (java.time.Duration/ofMillis 800))))
             (let [refused (try (run shared [["wait-for" "second-wait"]] {:kind :wait})
                                (catch clojure.lang.ExceptionInfo e e))]
               (is (= :not-dispatched (:tmux/dispatch (ex-data refused))))
               (is (= [:skipped] (mapv :operation/outcome (:tmux/results (ex-data refused))))))
             (tmux/signal-channel! shared "group-release")
             (let [finished (deref result 800 ::timeout)]
               (is (vector? finished))
               (is (= [:complete :complete] (mapv :operation/outcome finished))))
             (finally
               (.interrupt worker)
               (.join worker 800)
               (is (not (.isAlive worker)))))))))))

(deftest cancelled-groups-report-unknown-positions-and-preserve-partial-effects
  (fixture/with-owned-server
   (fn [{:keys [server]}]
     (let [result (promise)
           worker (Thread/startVirtualThread
                   ^Runnable (fn []
                               (deliver result
                                        (try (tmux/batch! server
                                                          [["set-buffer" "-b" "cancel-before" "applied"]
                                                           ["wait-for" "-S" "cancel-started"]
                                                           ["wait-for" "cancel-blocked"]
                                                           ["set-buffer" "-b" "cancel-after" "uncertain"]]
                                                          {:kind :wait})
                                             (catch Exception e e)))))]
       (try
         (is (= :signalled (tmux/await-channel! server "cancel-started" (java.time.Duration/ofMillis 800))))
         (.interrupt worker)
         (let [error (deref result 800 ::timeout)]
           (is (instance? clojure.lang.ExceptionInfo error))
           (is (= :unknown (:tmux/dispatch (ex-data error))))
           (is (= [:unknown :unknown :unknown :unknown]
                  (mapv :operation/outcome (:tmux/results (ex-data error)))))
           (is (instance? io.github.libtmux.exception.DispatchException
                          (.getCause ^Throwable error))))
         (is (= "applied" (tmux/show-buffer! server "cancel-before")))
         (finally
           (tmux/signal-channel! server "cancel-blocked")
           (.interrupt worker)
           (.join worker 800)
           (is (not (.isAlive worker)))))))))

(deftest link-guarded-split-and-run-here-against-real-tmux
  (fixture/with-owned-server
   (fn [{:keys [server]}]
     (let [source (tmux/new-session! server {:name "guard-src" :command ["/bin/sh"]})
           dest (tmux/new-session! server {:name "guard-dst" :command ["/bin/cat"]})
           win (first (data/windows source))
           pane (first (data/panes win))
           ^io.github.libtmux.Pane pane-ref (:tmux/ref pane)]
       ;; Normal runHere returns exit status 3 and exact output
       (let [res (.runHere pane-ref "printf 'guarded\\n'; exit 3" (java.time.Duration/ofSeconds 3))]
         (is (= io.github.libtmux.PaneRun$Outcome/FINISHED (.outcome res)))
         (is (= 3 (.orElseThrow (.exitStatus res))))
         (is (= ["guarded"] (vec (.output res))))
         (is (true? (.exact res))))
       ;; Normal link-guarded split succeeds at the same link
       (let [split (tmux/split-pane! pane-ref {:direction :right :command ["/bin/sh"]})]
         (is (= (:tmux/link pane) (:tmux/link split)))
         ;; Synchronized pane must be refused before sending
         (tmux/set-option! (:tmux/ref win) "synchronize-panes" "on")
         (try
           (is (thrown? IllegalStateException
                        (.runHere pane-ref "printf 'should-not-run\\n'" (java.time.Duration/ofSeconds 2))))
           (finally
             (tmux/set-option! (:tmux/ref win) "synchronize-panes" "off"))))
       ;; Moving the window invalidates the stale link for split-pane! and runHere
       (tmux/move-window! (:tmux/ref win) (:tmux/ref dest) 5)
       (let [stale-split (try (tmux/split-pane! pane-ref {:direction :below :command ["/bin/cat"]})
                              nil
                              (catch clojure.lang.ExceptionInfo e e))]
         (is (= :tmux/not-found (:tmux/error (ex-data stale-split)))))
       (is (thrown? io.github.libtmux.exception.TargetGoneException
                    (.runHere pane-ref "printf 'stale\\n'" (java.time.Duration/ofSeconds 2))))
       ;; Vanished pane on a live server classifies as :tmux/not-found
       (let [ephemeral (tmux/new-window! (:tmux/ref dest) {:name "ephemeral" :command ["/bin/cat"]})
             e-pane (:tmux/ref (first (data/panes ephemeral)))]
         (tmux/kill! e-pane)
         (let [err (try (tmux/send-literal! e-pane "nope")
                        nil
                        (catch clojure.lang.ExceptionInfo e e))]
           (is (= :tmux/not-found (:tmux/error (ex-data err))))))))))

(deftest everyday-verbs-run-in-pane-and-scoped-find-session
  (fixture/with-owned-server
   (fn [{:keys [server]}]
     (is (true? (tmux/alive? server)))
     (is (string? (tmux/version! server)))
     (let [session (tmux/new-session! server {:name "exact-demo" :command ["/bin/sh"]})
           win (first (data/windows session))
           pane (first (data/panes win))]
       (is (true? (tmux/has-session? server "exact-demo")))
       (is (false? (tmux/has-session? server "missing\u0000name")))
       (is (= "exact-demo" (:session/name (tmux/find-session! server "exact-demo"))))
       (is (nil? (tmux/find-session! server "missing\u0000name")))
       (is (nil? (tmux/find-session! server "exact_demo")))
       (is (nil? (tmux/find-session! server "exact.punct")))
       ;; Native run-in-pane! returns pure EDN map with exit status 3
       (let [res (tmux/run-in-pane! pane "printf 'run-ok\\n'; exit 3" {:timeout (java.time.Duration/ofSeconds 3)})]
         (is (= :finished (:run/outcome res)))
         (is (= 3 (:run/exit-status res)))
         (is (= ["run-ok"] (:run/output res)))
         (is (true? (:run/exact? res)))
         (is (false? (:run/succeeded? res))))
       ;; Everyday pane/window/session verbs using unedited captured maps (without unwrapping :tmux/ref)
       (tmux/retitle! pane "my-pane")
       (if (.atLeast (.version ^Server server) (TmuxVersion/parse "3.4"))
         (do
           (tmux/paste! pane "echo pasted-val")
           (tmux/send-keys! pane ["Enter"])
           (is (some #(.contains ^String % "pasted-val") (tmux/capture! pane {:from :history :to :history}))))
         (let [err (try (tmux/paste! pane "echo pasted-val")
                        nil
                        (catch clojure.lang.ExceptionInfo e e))]
           (is (= :tmux/unsupported-feature (:tmux/error (ex-data err))))
           (is (= :not-dispatched (:tmux/dispatch (ex-data err))))
           (is (= :none (:tmux/effects (ex-data err))))
           (tmux/send-line! pane "echo pasted-val")
           (is (some #(.contains ^String % "pasted-val") (tmux/capture! pane {:from :history :to :history})))))
       (tmux/copy-mode! pane)
       (is (= :copy (tmux/mode! pane)))
       (tmux/exit-mode! pane)
       (is (nil? (tmux/mode! pane)))
       (tmux/clear-history! pane)
       (tmux/synchronize-panes! win true)
       (tmux/synchronize-panes! win false)
       (let [split (tmux/split-pane! pane {:direction :right :command ["/bin/cat"]})]
         (tmux/select-layout! win :even-horizontal)
         (tmux/next-layout! win)
         (tmux/previous-layout! win)
         (tmux/rotate! win)
         (tmux/swap-panes! pane split)
         (let [broken (tmux/break-pane! split "broken-win")]
           (is (= "broken-win" (:window/name broken)))))
       (tmux/new-window! session {:name "second" :command ["/bin/cat"]})
       (tmux/next-window! session)
       (tmux/previous-window! session)
       (tmux/last-window! session)
       (tmux/set-history-limit! session 5000)
       (is (map? (tmux/options! server :global)))
       ;; Additional verbs: source-file!, within, dead?, relative resize!, pipe-pane!/stop-piping!, respawn!
       (let [cfg (java.nio.file.Files/createTempFile "libtmux-clj-src-" ".conf"
                                                     (make-array java.nio.file.attribute.FileAttribute 0))]
         (try
           (spit (.toFile cfg) "set-option -g @clj_sourced yes\n")
           (tmux/source-file! server cfg)
           (is (= "yes" (get (tmux/options! server :global) "@clj_sourced")))
           (finally
             (java.nio.file.Files/deleteIfExists cfg))))
       (let [bounded (tmux/within server (java.time.Duration/ofSeconds 2))]
         (is (true? (tmux/alive? bounded))))
       (is (false? (tmux/dead? pane)))
       (tmux/resize! pane :up 1)
       (let [pipe-out (java.nio.file.Files/createTempFile "libtmux-clj-pipe-" ".log"
                                                          (make-array java.nio.file.attribute.FileAttribute 0))]
         (try
           (tmux/pipe-pane! pane (str "cat >> " (.toString pipe-out)))
           (tmux/send-line! pane "printf 'pipe-%s\\n' proof")
           (is (#{:appeared :present-at-entry}
                (tmux/await-text! pane "pipe-proof" (java.time.Duration/ofSeconds 3))))
           (tmux/stop-piping! pane)
           (let [deadline (+ (System/nanoTime) (.toNanos (java.time.Duration/ofSeconds 2)))]
             (loop []
               (let [text (slurp (.toFile pipe-out))]
                 (when (and (not (.contains ^String text "pipe-proof"))
                            (< (System/nanoTime) deadline))
                   (Thread/sleep 25)
                   (recur))))
             (is (.contains ^String (slurp (.toFile pipe-out)) "pipe-proof")))
           (finally
             (tmux/stop-piping! pane)
             (java.nio.file.Files/deleteIfExists pipe-out))))
       (tmux/respawn! pane ["/bin/cat"])
       (is (false? (tmux/dead? pane)))))))

(deftest control-watch-observes-rename-on-37-plus-or-refuses-cleanly
  (fixture/with-owned-server
   (fn [{:keys [server]}]
     (let [session (tmux/new-session! server {:name "watch-me" :command ["/bin/cat"]})]
       (if-not (libtmux.internal.control-gate/supported? server)
         (let [err (try (with-open [w (libtmux.control/watch! session)] w)
                        nil
                        (catch clojure.lang.ExceptionInfo e e))]
           (is (= :tmux/unsupported-feature (:tmux/error (ex-data err))))
           (is (= :not-dispatched (:tmux/dispatch (ex-data err))))
           (is (empty? (tmux/clients! server))))
         (with-open [w (libtmux.control/watch! session {:attach-timeout (java.time.Duration/ofSeconds 5)})]
           (let [{:keys [epoch snapshot]} (libtmux.control/current w)]
             (is (= 0 epoch))
             (is (some #(= "watch-me" (:session/name %)) (:tmux/sessions snapshot)))
             (tmux/rename! session "watched-renamed")
             (let [next-ev (libtmux.control/await-newer! w epoch (java.time.Duration/ofSeconds 5))]
               (is (= :event (:stream/status next-ev)))
               (is (> (:epoch next-ev) epoch))
               (is (some #(= "watched-renamed" (:session/name %))
                         (get-in next-ev [:snapshot :tmux/sessions])))))
           (libtmux.control/close! w)
           (let [ended (libtmux.control/await-newer! w 999999 (java.time.Duration/ZERO))]
             (is (= :terminal (:stream/status ended)))
             (is (= :closed (get-in ended [:stream/terminal :reason]))))
           (with-open [^AutoCloseable conn (libtmux.control/attach! session (java.time.Duration/ofSeconds 5))
                       ^AutoCloseable events (libtmux.control/subscribe-events! conn {:capacity 16})]
             (is (true? (libtmux.control/alive? conn)))
             (tmux/rename! session "watched-event-check")
             (let [ev (loop [tries 0]
                        (let [msg (libtmux.control/next! events (java.time.Duration/ofSeconds 2))]
                          (cond
                            (and (= :event (:stream/status msg))
                                 (= :session-renamed (get-in msg [:event :event/type]))
                                 (= "watched-event-check" (get-in msg [:event :session/name])))
                            msg
                            (and (= :event (:stream/status msg)) (< tries 10))
                            (recur (inc tries))
                            :else msg)))]
               (is (= :event (:stream/status ev)))
               (is (= :session-renamed (get-in ev [:event :event/type])))
               (is (= "session-renamed" (get-in ev [:event :event/kind])))
               (is (= "watched-event-check" (get-in ev [:event :session/name])))))))))))
