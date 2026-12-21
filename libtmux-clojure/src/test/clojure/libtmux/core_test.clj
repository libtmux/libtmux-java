(ns libtmux.core-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [libtmux.core :as tmux]
            [libtmux.data :as data])
  (:import [io.github.libtmux Server ServerConfig]
           [io.github.libtmux.transport TmuxTransport CommandRequest CommandResult DispatchOutcome]
           [io.github.libtmux.exception CommandRejectedException ControlEndedException
            DispatchException$Failed MalformedResponseException
            ServerClosedException UnencodableTextException]))

(defn- version-probe?
  "The hook-free admission probe: run-shell -C '<marker>#{version}'."
  [^CommandRequest request]
  (let [commands (.commands request)]
    (and (= 1 (count commands))
         (let [argv (vec (first commands))]
           (and (= 3 (count argv)) (= ["run-shell" "-C"] (subvec argv 0 2))
                (.startsWith ^String (argv 2) "libtmux-version-"))))))

(defn- probe-reply [^CommandRequest request]
  (let [^String format (nth (first (.commands request)) 2)]
    (CommandResult. 1 [] [(str "unknown command: "
                               (subs format 0 (- (count format) (count "#{version}")))
                               "3.7c")])))

(defn fake-server
  "A server over a fake transport. Admission is answered, so `dispatch` sees only the
  requests a call itself makes."
  ^Server [dispatch]
  (Server/using (.build (ServerConfig/builder))
                (reify TmuxTransport
                  (execute [_ request]
                    (if (version-probe? request) (probe-reply request) (dispatch request)))
                  (close [_]))))

(defn- failure [f]
  (try (f) nil (catch clojure.lang.ExceptionInfo e e)))

(deftest validation-rejects-before-dispatch
  (let [calls (atom 0)]
    (with-open [server (fake-server (fn [_] (swap! calls inc) (CommandResult. 0 [] [])))]
      (doseq [options [{:unknown true} {:command "echo nope"} {:name 1} {:environment {:a "b"}}]]
        (let [error (failure #(tmux/new-session! server options))]
          (is (= :tmux/validation (:tmux/error (ex-data error))))
          (is (= :not-dispatched (:tmux/dispatch (ex-data error))))))
      (is (= :wrong-target
             (:tmux/reason (ex-data (failure #(tmux/snapshot! {:tmux/ref "not-a-server"}))))))
      (is (= :tmux/validation
             (:tmux/error (ex-data (failure #(tmux/snapshot! {:tmux/ref "not-a-server"}))))))
      (is (zero? @calls)))
    (is (= :tmux/validation (:tmux/error (ex-data (failure #(tmux/open! {}))))))
    (is (= :tmux/validation (:tmux/error (ex-data (failure #(tmux/kill! {:pane/id "%0"}))))))))

(deftest stm-and-execution-hook-precede-dispatch
  (let [calls (atom 0)]
    (with-open [server (fake-server (fn [_] (swap! calls inc) (CommandResult. 0 [] [])))]
      (is (thrown? IllegalStateException (dosync (tmux/raw! server ["list-sessions"]))))
      (binding [tmux/*execution-check* (fn [metadata]
                                       (is (= {:operation :raw :kind :mutation} metadata))
                                       (throw (ex-info "expired" {:expired true})))]
        (is (:expired (ex-data (failure #(tmux/raw! server ["list-sessions"]))))))
      (is (zero? @calls)))))

(deftest original-cause-and-conservative-dispatch-survive
  (let [cause (DispatchException$Failed. "sensitive payload" DispatchOutcome/NOT_DISPATCHED nil)]
    (with-open [server (fake-server (fn [_] (throw cause)))]
      (let [error (failure #(tmux/raw! server ["set-buffer" "private"]))]
        (is (identical? cause (.getCause ^Throwable error)))
        (is (= {:tmux/error :tmux/transport :tmux/operation :raw
                :tmux/phase :unknown :tmux/dispatch :not-dispatched :tmux/effects :none}
               (tmux/error-summary error)))
        (is (not (.contains (pr-str (tmux/error-summary error)) "sensitive")))))))

(deftest programmer-errors-and-interruption-are-not-reclassified
  (doseq [cause [(IllegalArgumentException. "caller bug")
                 (InterruptedException. "cancelled")]]
    (with-open [server (fake-server (fn [_] (throw cause)))]
      (let [caught (try (tmux/raw! server ["list-sessions"])
                        (catch Exception e e))]
        (is (identical? cause caught))))))


(deftest typed-single-effect-preserves-transport-certainty
  (doseq [[outcome dispatch effects] [[DispatchOutcome/NOT_DISPATCHED :not-dispatched :none]
                                      [DispatchOutcome/UNKNOWN :unknown :possible]
                                      [DispatchOutcome/COMPLETE :complete :possible]]]
    (let [cause (DispatchException$Failed. "transport detail" outcome nil)]
      (with-open [server (fake-server (fn [_] (throw cause)))]
        (let [error (failure #(tmux/set-buffer! server "buffer" "contents"))]
          (is (identical? cause (.getCause ^Throwable error)))
          (is (= dispatch (:tmux/dispatch (ex-data error))))
          (is (= effects (:tmux/effects (ex-data error)))))))))

(deftest typed-closure-preserves-structure-and-dispatch-certainty
  (doseq [[message outcome dispatch effects]
          [["server is closed" DispatchOutcome/NOT_DISPATCHED :not-dispatched :none]
           ["transport is closed" DispatchOutcome/NOT_DISPATCHED :not-dispatched :none]
           ["transport closed before dispatch" DispatchOutcome/NOT_DISPATCHED :not-dispatched :none]
           ["transport closed while tmux was running" DispatchOutcome/UNKNOWN :unknown :possible]]]
    (let [cause (ServerClosedException. message outcome)]
      (with-open [server (fake-server (fn [_] (throw cause)))]
        (let [error (try (tmux/raw! server ["set-buffer" "value"])
                         (catch Exception failure failure))]
          (is (instance? clojure.lang.ExceptionInfo error))
          (is (identical? cause (.getCause ^Throwable error)))
          (is (= {:tmux/error :tmux/closed :tmux/operation :raw
                  :tmux/phase :unknown :tmux/dispatch dispatch :tmux/effects effects}
                 (tmux/error-summary error)))))))
  (let [calls (atom 0)]
    (with-open [server (fake-server (fn [_] (swap! calls inc) (CommandResult. 0 [] [])))]
      (let [closed (binding [tmux/*execution-check* (fn [_] (throw (ex-info "cancelled" {:tmux/error :cancelled})))]
                     (try (tmux/close! server) :closed
                          (catch clojure.lang.ExceptionInfo failure failure)))]
        (is (= :closed closed)))
      (.close server)
      (let [error (failure #(tmux/snapshot! server))]
        (is (= :tmux/closed (:tmux/error (ex-data error))))
        (is (= :not-dispatched (:tmux/dispatch (ex-data error))))
        (is (= :none (:tmux/effects (ex-data error)))))
      (is (zero? @calls)))))

(defn- run-group [kind server operations]
  ((ns-resolve 'libtmux.core kind) server operations))

(defn- marked-reply
  "Answers a group the way tmux does. Admission puts a version fence ahead of the caller's
  commands, which prints nothing; each caller command is then followed by its marker."
  [request exit]
  (let [commands (rest (.commands ^io.github.libtmux.transport.CommandRequest request))]
    (CommandResult. exit
                    (vec (mapcat (fn [[index marker]] [(str "value-" index) (last marker)])
                                 (map-indexed vector (take-nth 2 (rest commands)))))
                    (if (zero? exit) [] ["late failure"]))))

(deftest groups-use-fresh-builders-and-positioned-output
  (doseq [kind ['batch! 'chain!]]
    (let [sizes (atom [])]
      (with-open [server (fake-server (fn [request]
                                       (swap! sizes conj (count (.commands ^io.github.libtmux.transport.CommandRequest request)))
                                       (marked-reply request 0)))]
        (dotimes [_ 2]
          (let [results (run-group kind server [["display-message" "-p" "one"]
                                                ["display-message" "-p" "two"]])]
            (is (= [0 1] (mapv :operation/index results)))
            (is (= [:complete :complete] (mapv :operation/outcome results)))
            (is (= [["value-0"] ["value-1"]] (mapv :operation/stdout results)))))
        (is (= [5 5] @sizes) "one fence, then each command and its marker")))))

(deftest groups-preserve-unknown-and-reject-invalid-input
  (doseq [kind ['batch! 'chain!]]
    (let [calls (atom 0)]
      (with-open [server (fake-server (fn [request] (swap! calls inc) (marked-reply request 1)))]
        (let [results (run-group kind server [["display-message" "-p" "one"]
                                              ["display-message" "-p" "two"]])]
          (is (= [:complete :unknown] (mapv :operation/outcome results))))
        (doseq [operations ['(["list-sessions"]) [["list-sessions"] []] [[1]]]]
          (is (= :tmux/validation (:tmux/error (ex-data (failure #(run-group kind server operations)))))))
        (is (= 1 @calls))
        (is (thrown? IllegalStateException (dosync (run-group kind server [["list-sessions"]]))))
        (is (= 1 @calls))))))

(deftest group-transport-errors-preserve-all-unresolved-positions
  (doseq [kind ['batch! 'chain!]
          constructor [#(DispatchException$Failed. "transport failed" % nil)
                       #(ServerClosedException. "transport is closed" %)]
          [outcome dispatch result-outcome] [[DispatchOutcome/NOT_DISPATCHED :not-dispatched :skipped]
                                              [DispatchOutcome/UNKNOWN :unknown :unknown]]]
    (let [cause (constructor outcome)]
      (with-open [server (fake-server (fn [_] (throw cause)))]
        (let [error (try (run-group kind server [["set-buffer" "a"] ["set-buffer" "b"]])
                         (catch Exception failure failure))]
          (is (identical? cause (.getCause ^Throwable error)))
          (is (= dispatch (:tmux/dispatch (ex-data error))))
          (is (= [result-outcome result-outcome]
                 (mapv :operation/outcome (:tmux/results (ex-data error))))))))))

(deftest blocking-groups-require-explicit-wait-classification
  (let [calls (atom 0)]
    (with-open [server (fake-server (fn [request] (swap! calls inc) (marked-reply request 0)))]
      (doseq [kind ['batch! 'chain!]]
        (is (= :tmux/validation
               (:tmux/error (ex-data (failure #(run-group kind server [["wait-for" "blocked"]]))))))
        (is (= :tmux/validation
               (:tmux/error (ex-data (failure #(run-group kind server [["wait-for" "-L" "lock"]])))))))
      (binding [tmux/*execution-check* (fn [metadata]
                                        (is (= :wait (:kind metadata)))
                                        (throw (ex-info "classified wait" {:classified true})))]
        (doseq [kind ['batch! 'chain!]]
          (is (:classified
               (ex-data (failure #((ns-resolve 'libtmux.core kind)
                                    server [["wait-for" "blocked"]] {:kind :wait})))))))
      (is (zero? @calls)))))

(deftest a-failed-start-reports-possible-effects
  (let [root (java.nio.file.Files/createTempDirectory
              (java.nio.file.Path/of (System/getProperty "java.io.tmpdir") (make-array String 0))
              "c-" (make-array java.nio.file.attribute.FileAttribute 0))
        binary (.resolve root "tmux-exits")]
    (try
      (java.nio.file.Files/writeString binary "#!/bin/sh\nexit 3\n"
                                       (make-array java.nio.file.OpenOption 0))
      (.setExecutable (.toFile binary) true)
      (let [error (failure #(tmux/start! {:binary (str binary) :root (.resolve root "r")}))]
        (is (= :start (:tmux/operation (ex-data error))))
        (is (= :possible (:tmux/effects (ex-data error)))))
      (finally
        (doseq [f (reverse (file-seq (.toFile root)))] (.delete ^java.io.File f))))))

(deftest text-outcome-mapping-is-exhaustive
  (let [mapper (ns-resolve 'libtmux.core 'text-outcome-keyword)]
    (doseq [outcome (io.github.libtmux.TextOutcome/values)]
      (is (keyword? (mapper outcome)) (str "unmapped TextOutcome: " outcome)))))

(deftest enum-mappings-are-exhaustive
  (doseq [outcome (io.github.libtmux.batch.OperationOutcome/values)]
    (let [result (io.github.libtmux.batch.OperationResult. ["true"] outcome [] [])]
      (is (keyword? (:operation/outcome (#'tmux/operation-result 0 result)))
          (str "unmapped OperationOutcome: " outcome))))
  (doseq [outcome (io.github.libtmux.transport.DispatchOutcome/values)]
    (let [cause (DispatchException$Failed. "d" outcome nil)
          err (#'tmux/translate :raw true cause)]
      (is (keyword? (:tmux/dispatch (ex-data err)))
          (str "unmapped DispatchOutcome: " outcome))))
  (doseq [mode (io.github.libtmux.PaneMode/values)]
    (is (keyword? (#'tmux/pane-mode-keyword mode)) (str "unmapped PaneMode: " mode)))
  (doseq [outcome (io.github.libtmux.PaneRun$Outcome/values)]
    (is (keyword? (#'tmux/pane-run-outcome-keyword outcome)) (str "unmapped PaneRun$Outcome: " outcome)))
  (doseq [layout [:even-horizontal :even-vertical :main-horizontal :main-vertical
                  :tiled :main-horizontal-mirrored :main-vertical-mirrored]]
    (is (instance? io.github.libtmux.Layout (#'tmux/layout-enum layout))))
  (doseq [dir [:up :down :left :right]]
    (is (instance? io.github.libtmux.Direction (#'tmux/direction-enum dir)))))

(deftest java-operations-coverage-audit
  (let [wrapped {'alive? :server/isAlive
                 'version! :server/version
                 'has-session? :server/hasSession
                 'source-file! :server/sourceFile
                 'within :server/within
                 'open! :server/open
                 'start! :server/start
                 'snapshot! :server/captureServer
                 'find-session! :server/session
                 'new-session! :server/newSession
                 'kill-server! :server/killServer
                 'run-in-pane! :pane/runHere
                 'split-pane! :pane/splitAtLink
                 'send-line! :pane/sendLine
                 'send-literal! :pane/sendLiteral
                 'send-keys! :pane/sendKeys
                 'paste! :pane/paste
                 'break-pane! :pane/breakOut
                 'swap-panes! :pane/swapWith
                 'respawn! :pane/respawn
                 'clear-history! :pane/clearHistory
                 'copy-mode! :pane/copyMode
                 'exit-mode! :pane/exitMode
                 'mode! :pane/mode
                 'pipe-pane! :pane/pipeTo
                 'stop-piping! :pane/stopPiping
                 'retitle! :pane/retitle
                 'select-layout! :window/selectLayout
                 'next-layout! :window/nextLayout
                 'previous-layout! :window/previousLayout
                 'rotate! :window/rotate
                 'synchronize-panes! :window/synchronizePanes
                 'next-window! :session/nextWindow
                 'previous-window! :session/previousWindow
                 'last-window! :session/lastWindow
                 'set-history-limit! :session/setHistoryLimit}
        publics (ns-publics 'libtmux.core)]
    (doseq [[sym _] wrapped]
      (is (contains? publics sym) (str "missing wrapped Clojure var: " sym)))))

(deftest error-classification-covers-vanished-targets-and-typed-failures
  (doseq [[cause expected-error expected-dispatch expected-effects]
          [[(CommandRejectedException. "refused" "send-keys" 1 ["can't find pane: %99"])
            :tmux/not-found :complete :none]
           [(CommandRejectedException. "refused" "select-window" 1 ["can't find window: @99"])
            :tmux/not-found :complete :none]
           [(CommandRejectedException. "refused" "kill-session" 1 ["can't find session: missing"])
            :tmux/not-found :complete :none]
           [(CommandRejectedException. "refused" "detach-client" 1 ["can't find client: /dev/pts/9"])
            :tmux/not-found :complete :none]
           [(CommandRejectedException. "refused" "list-sessions" 1 ["no server running on /tmp/s"])
            :tmux/server-unavailable :complete :none]
           [(CommandRejectedException. "refused" "set-option" 1 ["unknown option: nope"])
            :tmux/command-rejected :complete :none]
           [(MalformedResponseException. "bad row")
            :tmux/malformed-response :unknown :possible]
           [(UnencodableTextException. "bad bytes")
            :tmux/unencodable-text :unknown :possible]
           [(ControlEndedException. "ended" false nil)
            :tmux/control-ended :unknown :possible]]]
    (with-open [server (fake-server (fn [_] (throw cause)))]
      (let [error (failure #(tmux/set-buffer! server "b" "v"))
            summary (tmux/error-summary error)]
        (is (= expected-error (:tmux/error summary)) (str cause))
        (is (= expected-dispatch (:tmux/dispatch summary)) (str cause))
        (is (= expected-effects (:tmux/effects summary)) (str cause))
        (is (identical? cause (.getCause ^Throwable error)))))))

(deftest validation-reports-structured-reason-without-leaking-secrets
  (with-open [server (fake-server (fn [_] (CommandResult. 0 [] [])))]
    (let [secret-key (keyword "super-secret-typo")
          unknown-err (failure #(tmux/new-session! server {secret-key "top-secret-val"}))
          unknown-summary (tmux/error-summary unknown-err)]
      (is (= :tmux/validation (:tmux/error unknown-summary)))
      (is (= :unknown-key (:tmux/reason unknown-summary)))
      (is (not (.contains (pr-str unknown-summary) "super-secret-typo")))
      (is (not (.contains (pr-str unknown-summary) "top-secret-val"))))
    (let [bad-name (failure #(tmux/new-session! server {:name 42}))
          bad-summary (tmux/error-summary bad-name)]
      (is (= :invalid-value (:tmux/reason bad-summary)))
      (is (= :name (:tmux/option bad-summary))))
    (let [bad-env (failure #(tmux/new-session! server {:environment {"BAD=KEY" "secret"}}))
          bad-summary (tmux/error-summary bad-env)]
      (is (= :invalid-value (:tmux/reason bad-summary)))
      (is (= :environment (:tmux/option bad-summary)))
      (is (not (.contains (pr-str bad-summary) "secret"))))
    (let [nul-cmd (failure #(tmux/raw! server ["display-message" "bad\u0000arg"]))]
      (is (= :invalid-value (:tmux/reason (ex-data nul-cmd)))))
    (is (= :missing-ref (:tmux/reason (ex-data (failure #(tmux/kill! {:pane/id "%0"}))))))
    (is (= :wrong-target (:tmux/reason (ex-data (failure #(tmux/kill! "not-a-ref"))))))
    (is (true? (#'tmux/positive-int? Integer/MAX_VALUE)))))

(deftest mutations-avoid-redundant-capture-and-keep-pid
  (let [calls (atom [])
        list-sessions-count (fn [] (count (filter #(= "list-sessions" %) @calls)))
        sep (.separator (io.github.libtmux.format.RowFormat/of (into-array String ["x"])))
        row (fn [& xs] (str/join sep xs))
        answer (fn [argv]
                 (case (first argv)
                   "new-session" (CommandResult. 0 ["$0"] [])
                   "new-window" (CommandResult. 0 [(row "$0" "@1" "1")] [])
                   "split-window" (CommandResult. 0 ["%1"] [])
                   "rename-session" (CommandResult. 0 [] [])
                   "rename-window" (CommandResult. 0 [] [])
                   "display-message" (CommandResult. 0 [(row "4242" "3.7c" "10")] [])
                   "list-sessions" (CommandResult. 0 [(row "$0" "demo" "0" "2")] [])
                   "list-windows" (CommandResult. 0 [(row "$0" "@0" "0" "main" "1" "2" "1" "80" "24" "layout")
                                                     (row "$0" "@1" "1" "logs" "0" "1" "0" "80" "24" "layout")] [])
                   "list-panes" (CommandResult. 0 [(row "$0" "@0" "0" "%0" "0" "1" "sh" "80" "24" "0" "0" "t" "/tmp" "11" "1" "1" "1" "1" "0")
                                                   (row "$0" "@0" "0" "%1" "1" "0" "sh" "80" "24" "0" "0" "t" "/tmp" "12" "1" "1" "1" "1" "0")
                                                   (row "$0" "@1" "1" "%2" "0" "1" "sh" "80" "24" "0" "0" "t" "/tmp" "13" "1" "1" "1" "1" "0")] [])
                   "list-clients" (CommandResult. 0 [] [])
                   (CommandResult. 0 [] [])))
        run-cmd (fn [cmd]
                  (swap! calls conj (first cmd))
                  (if (and (= "display-message" (first cmd))
                           (= 3 (count cmd))
                           (not (.contains ^String (nth cmd 2) "#{")))
                    [(nth cmd 2)]
                    (.stdout ^CommandResult (answer cmd))))]
    (with-open [server (fake-server
                        (fn [^CommandRequest request]
                          (let [out (mapcat (fn [argv]
                                              (let [v (vec argv)]
                                                (if (= "if-shell" (first v))
                                                  (let [^String branch (nth v (- (count v) 2))]
                                                    (if (.contains branch "if-shell")
                                                      ["%1"]
                                                      (when (seq branch)
                                                        (mapcat (fn [part]
                                                                  (let [words (mapv second (re-seq #"'([^']*)'" part))]
                                                                    (when (seq words) (run-cmd words))))
                                                                (str/split branch #" ; " -1)))))
                                                  (run-cmd v))))
                                            (.commands request))]
                            (CommandResult. 0 (vec out) []))))]
      (let [created (tmux/new-session! server {:name "demo"})
            _ (is (= 1 (list-sessions-count)) "new-session! must not issue a second captureServer()")
            _ (is (= 4242 (get-in created [:tmux/identity :tmux/pid])))
            _ (is (seq (:session/windows created)))
            _ (reset! calls [])
            win (tmux/new-window! (:tmux/ref created) {:name "logs"})
            _ (is (= 1 (list-sessions-count)) "new-window! must not issue a second captureServer()")
            _ (is (= 4242 (get-in win [:tmux/identity :tmux/pid])))
            _ (is (seq (:window/panes win)))
            _ (reset! calls [])
            pane (first (:window/panes (first (:session/windows created))))
            split (tmux/split-pane! (:tmux/ref pane) {})
            _ (is (= 1 (list-sessions-count)) "split-pane! must not issue a second captureServer()")
            _ (is (= 4242 (get-in split [:tmux/identity :tmux/pid])))
            _ (reset! calls [])
            renamed (tmux/rename! (:tmux/ref created) "demo2")
            _ (is (= 1 (list-sessions-count)) "rename! (session) must not issue a second captureServer()")
            _ (is (= 4242 (get-in renamed [:tmux/identity :tmux/pid])))
            _ (is (data/same-entity? created renamed))
            _ (reset! calls [])
            renamed-win (tmux/rename! (:tmux/ref win) "logs2")]
        (is (= 1 (list-sessions-count)) "rename! (window) must not issue a second captureServer()")
        (is (= 4242 (get-in renamed-win [:tmux/identity :tmux/pid])))
        (is (data/same-entity? win renamed-win))))))

(defn mock-server-with-graph
  (^Server [calls] (mock-server-with-graph calls "4242" nil))
  (^Server [calls pid] (mock-server-with-graph calls pid nil))
  (^Server [calls pid override]
   (let [sep (.separator (io.github.libtmux.format.RowFormat/of (into-array String ["x"])))
         row (fn [& xs] (str/join sep xs))
         answer (fn [argv]
                  (or (when override (override argv))
                      (case (first argv)
                    "new-session" (CommandResult. 0 ["$0"] [])
                    "new-window" (CommandResult. 0 [(row "$0" "@1" "1")] [])
                    "split-window" (CommandResult. 0 ["%1"] [])
                    "rename-session" (CommandResult. 0 [] [])
                    "rename-window" (CommandResult. 0 [] [])
                    "display-message" (CommandResult. 0 [(row pid "3.7c" "10")] [])
                   "list-sessions" (CommandResult. 0 [(row "$0" "demo" "0" "2")] [])
                   "list-windows" (CommandResult. 0 [(row "$0" "@0" "0" "main" "1" "2" "1" "80" "24" "layout")
                                                     (row "$0" "@1" "1" "logs" "0" "1" "0" "80" "24" "layout")] [])
                   "list-panes" (CommandResult. 0 [(row "$0" "@0" "0" "%0" "0" "1" "sh" "80" "24" "0" "0" "t" "/tmp" "11" "1" "1" "1" "1" "0")
                                                   (row "$0" "@0" "0" "%1" "1" "0" "sh" "80" "24" "0" "0" "t" "/tmp" "12" "1" "1" "1" "1" "0")
                                                   (row "$0" "@1" "1" "%2" "0" "1" "sh" "80" "24" "0" "0" "t" "/tmp" "13" "1" "1" "1" "1" "0")] [])
                   "list-clients" (CommandResult. 0 [(row "/dev/pts/1" "$0")] [])
                   "show-environment" (CommandResult. 0 ["FOO=\"bar\"; export FOO;" "unset OLD;"] [])
                   (CommandResult. 0 [] []))))
        run-cmd (fn [cmd]
                  (swap! calls conj (vec cmd))
                  (if (and (= "display-message" (first cmd))
                           (= 3 (count cmd))
                           (not (.contains ^String (nth cmd 2) "#{")))
                    [(nth cmd 2)]
                    (.stdout ^CommandResult (answer cmd))))]
    (fake-server
     (fn [^CommandRequest request]
       (let [commands (.commands request)]
         (if (and (= 1 (count commands)) (= "show-environment" (first (first commands))))
           (answer (vec (first commands)))
           (let [out (mapcat (fn [argv]
                               (let [v (vec argv)]
                                 (if (= "if-shell" (first v))
                                   (let [^String branch (nth v (- (count v) 2))]
                                     (if (.contains branch "if-shell")
                                       ["%1"]
                                       (when (seq branch)
                                         (mapcat (fn [part]
                                                   (let [words (mapv second (re-seq #"'([^']*)'" part))]
                                                     (when (seq words) (run-cmd words))))
                                                 (str/split branch #" ; " -1)))))
                                   (run-cmd v))))
                             commands)]
             (CommandResult. 0 (vec out) [])))))))))

(deftest unedited-captured-maps-work-and-edited-or-detached-are-refused
  (let [calls (atom [])]
    (with-open [server (mock-server-with-graph calls)]
      (let [snap (tmux/snapshot! server)
            session (first (:tmux/sessions snap))
            window (first (:tmux/windows snap))
            pane (first (:tmux/panes snap))
            client (first (:tmux/clients snap))]
        ;; Unedited captured maps work directly in core effects without (:tmux/ref ...)
        (is (map? (tmux/snapshot! snap)))
        (is (map? (tmux/new-session! server)))
        (is (map? (tmux/new-window! session)))
        (is (map? (tmux/split-pane! pane)))
        (is (map? (tmux/rename! session "demo2")))
        (is (map? (tmux/rename! window "main2")))
        (is (nil? (tmux/select! window)))
        (is (nil? (tmux/select! pane)))
        (is (nil? (tmux/detach-client! client)))
        (is (nil? (tmux/switch-client! client session)))
        (is (nil? (tmux/kill! pane)))

        ;; Detached data/data maps are refused with :missing-ref
        (reset! calls [])
        (doseq [[label f]
                [["session new-window!" #(tmux/new-window! (data/data session))]
                 ["window rename!" #(tmux/rename! (data/data window) "x")]
                 ["pane split-pane!" #(tmux/split-pane! (data/data pane))]
                 ["client detach-client!" #(tmux/detach-client! (data/data client))]
                 ["snapshot!" #(tmux/snapshot! (data/data snap))]]]
          (let [err (failure f)]
            (is (= :tmux/validation (:tmux/error (ex-data err))) label)
            (is (= :missing-ref (:tmux/reason (ex-data err))) label)))

        ;; Edited captured maps are refused with :edited-observation
        (doseq [[label f]
                [["session id" #(tmux/new-window! (assoc session :session/id "$99"))]
                 ["session name" #(tmux/new-window! (assoc session :session/name "other"))]
                 ["session nil name" #(tmux/new-window! (assoc session :session/name nil))]
                 ["session link added" #(tmux/new-window! (assoc session :tmux/link {:session/id "$0"}))]
                 ["session identity" #(tmux/new-window! (assoc-in session [:tmux/identity :tmux/id] "$99"))]
                 ["window id" #(tmux/rename! (assoc window :window/id "@99") "x")]
                 ["window index" #(tmux/rename! (assoc window :window/index 9) "x")]
                 ["window name" #(tmux/rename! (assoc window :window/name "other") "x")]
                 ["window link" #(tmux/rename! (assoc-in window [:tmux/link :window/index] 9) "x")]
                 ["window identity" #(tmux/rename! (assoc-in window [:tmux/identity :tmux/id] "@99") "x")]
                 ["pane id" #(tmux/split-pane! (assoc pane :pane/id "%99"))]
                 ["pane index" #(tmux/split-pane! (assoc pane :pane/index 9))]
                 ["pane link" #(tmux/split-pane! (assoc-in pane [:tmux/link :session/id] "$99"))]
                 ["pane identity" #(tmux/split-pane! (assoc-in pane [:tmux/identity :tmux/id] "%99"))]
                 ["client name" #(tmux/detach-client! (assoc client :client/name "/dev/pts/9"))]
                 ["client identity" #(tmux/detach-client! (assoc-in client [:tmux/identity :tmux/id] "/dev/pts/9"))]
                 ["client identity realm" #(tmux/detach-client! (assoc-in client [:tmux/identity :tmux/realm] "other"))]
                 ["client identity non-map" #(tmux/detach-client! (assoc client :tmux/identity "bad"))]
                 ["client link added" #(tmux/detach-client! (assoc client :tmux/link {:session/id "$0"}))]
                 ["snapshot link added" #(tmux/snapshot! (assoc snap :tmux/link {:session/id "$0"}))]]]
          (let [err (failure f)]
            (is (= :tmux/validation (:tmux/error (ex-data err))) label)
            (is (= :edited-observation (:tmux/reason (ex-data err))) label)))

        (is (empty? @calls) "validation must reject edited and detached maps before dispatch")))))

(deftest raw-and-environment-return-namespaced-keys
  (with-open [server (fake-server (fn [^CommandRequest request]
                                    (if (some #(= "show-environment" (first %)) (.commands request))
                                      (CommandResult. 0 ["FOO=\"bar\"; export FOO;" "unset OLD;"] [])
                                      (CommandResult. 0 ["hello"] ["warn"]))))]
    (let [res (tmux/raw! server ["display-message" "-p" "hello"])]
      (is (= {:command/exit-code 0 :command/stdout ["hello"] :command/stderr ["warn"]} res)))
    (let [env (tmux/environment! server)]
      (is (= {:environment/values {"FOO" "bar"} :environment/removed #{"OLD"}} env)))))

(deftest swap-panes-cross-server-translates-to-validation
  (let [calls-a (atom [])
        calls-b (atom [])]
    (with-open [a (mock-server-with-graph calls-a "4242")
                b (mock-server-with-graph calls-b "9999")]
      (let [pane-a (first (tmux/panes! a))
            pane-b (first (tmux/panes! b))
            err (try (tmux/swap-panes! pane-a pane-b)
                     nil
                     (catch clojure.lang.ExceptionInfo e e))]
        (is (= :tmux/validation (:tmux/error (ex-data err))))
        (is (= :swap-panes (:tmux/operation (ex-data err))))
        (is (= :not-dispatched (:tmux/dispatch (ex-data err))))
        (is (= :none (:tmux/effects (ex-data err))))))))

(deftest respawn-wraps-single-element-argv-and-nul-is-rejected
  (let [calls (atom [])]
    (with-open [server (mock-server-with-graph calls)]
      (let [pane (first (tmux/panes! server))]
        (reset! calls [])
        (tmux/respawn! pane ["echo $(touch /tmp/never)"])
        (let [respawn-cmd (first (filter #(= "respawn-pane" (first %)) @calls))]
          (is (some? respawn-cmd))
          (is (= ["/bin/sh" "-c" "exec \"$@\"" "libtmux-clojure" "echo $(touch /tmp/never)"]
                 (vec (drop (inc (.indexOf ^java.util.List respawn-cmd "--")) respawn-cmd)))))
        (doseq [[label f]
                [["send-line! NUL" #(tmux/send-line! pane "a\u0000b")]
                 ["send-literal! NUL" #(tmux/send-literal! pane "a\u0000b")]
                 ["rename! NUL" #(tmux/rename! (first (tmux/sessions! server)) "a\u0000b")]
                 ["paste! NUL" #(tmux/paste! pane "a\u0000b")]
                 ["retitle! NUL" #(tmux/retitle! pane "a\u0000b")]]]
          (let [err (try (f) nil (catch clojure.lang.ExceptionInfo e e))]
            (is (= :tmux/validation (:tmux/error (ex-data err))) label)
            (is (= :not-dispatched (:tmux/dispatch (ex-data err))) label)
            (is (= :none (:tmux/effects (ex-data err))) label)))))))

(deftest mode-and-dead-rejections-report-complete-and-no-effects
  (let [translate #'tmux/translate]
    (doseq [op [:mode :dead?]]
      (let [err (translate op false (CommandRejectedException. "rejected" "display-message" 1 ["can't find pane: %1"]))]
        (is (= :tmux/not-found (:tmux/error (ex-data err))) (str op))
        (is (= :complete (:tmux/dispatch (ex-data err))) (str op))
        (is (= :none (:tmux/effects (ex-data err))) (str op))))))

(deftest capture-forwards-all-spec-options
  (let [calls (atom [])]
    (with-open [server (mock-server-with-graph calls)]
      (let [pane (first (tmux/panes! server))]
        (reset! calls [])
        (tmux/capture! pane {:from :history :to 0 :join-wrapped? true
                             :escape-sequences? true :escape-non-printable? true
                             :preserve-trailing-space? true :trim-trailing-space? true
                             :alternate-screen? true :mode-screen? true
                             :pending-only? true :hyperlinks? true :line-numbers? true})
        (let [cmd (set (first (filter #(= "capture-pane" (first %)) @calls)))]
          (doseq [flag ["-p" "-S" "-" "-E" "0" "-J" "-e" "-C" "-N" "-T" "-a" "-M" "-P" "-H" "-L"]]
            (is (contains? cmd flag) flag)))))))

(deftest server-identity-edit-and-build-spec-error-include-effects
  (let [calls (atom [])]
    (with-open [server (mock-server-with-graph calls)]
      (let [snap (tmux/snapshot! server)
            err (try (tmux/snapshot! (assoc-in snap [:tmux/identity :tmux/server] "tampered"))
                     nil
                     (catch clojure.lang.ExceptionInfo e e))]
        (is (= :tmux/validation (:tmux/error (ex-data err))))
        (is (= :edited-observation (:tmux/reason (ex-data err))))
        (is (= :none (:tmux/effects (ex-data err))))
        ;; Unedited snapshot map still works despite :tmux/pid
        (is (map? (tmux/snapshot! snap)))
        (let [build-spec #'tmux/build-spec
              spec-err (try (build-spec :new-window {:index -1}
                                        (io.github.libtmux.WindowSpec/builder)
                                        {:index integer?})
                            nil
                            (catch clojure.lang.ExceptionInfo e e))]
          (is (= :tmux/validation (:tmux/error (ex-data spec-err))))
          (is (= :not-dispatched (:tmux/dispatch (ex-data spec-err))))
          (is (= :none (:tmux/effects (ex-data spec-err)))))))))

(deftest run-in-pane-wraps-synchronized-precondition-as-validation
  (let [override (fn [argv]
                   (when (and (= "display-message" (first argv))
                              (some #(.contains ^String % "pane_synchronized") argv))
                     (CommandResult.
                      0
                      [(-> ^String (last argv)
                           (.replace "#{pane_current_command}" "sh")
                           (.replace "#{socket_path}" "/tmp/s")
                           (.replace "#{pane_synchronized}" "1"))]
                      [])))]
    (with-open [server (mock-server-with-graph (atom []) "4242" override)]
      (let [pane (first (tmux/panes! server))
            err (failure #(tmux/run-in-pane! pane "echo hi"))]
        (is (some? err))
        (is (= :tmux/validation (:tmux/error (ex-data err))))
        (is (= :run-in-pane (:tmux/operation (ex-data err))))
        (is (= :validation (:tmux/phase (ex-data err))))
        (is (= :not-dispatched (:tmux/dispatch (ex-data err))))
        (is (= :none (:tmux/effects (ex-data err))))))))

(deftest run-in-pane-preserves-server-closed-exception
  (with-open [server (mock-server-with-graph (atom []))]
    (let [pane (first (tmux/panes! server))]
      (tmux/close! server)
      (let [err (failure #(tmux/run-in-pane! pane "echo hi"))]
        (is (some? err))
        (is (= :tmux/closed (:tmux/error (ex-data err))))
        (is (= :run-in-pane (:tmux/operation (ex-data err))))
        (is (= :not-dispatched (:tmux/dispatch (ex-data err))))
        (is (= :none (:tmux/effects (ex-data err)))))))
  (let [override (fn [argv]
                   (when (and (= "display-message" (first argv))
                              (some #(.contains ^String % "pane_synchronized") argv))
                     (throw (ServerClosedException. "closing mid-flight" DispatchOutcome/UNKNOWN))))]
    (with-open [server (mock-server-with-graph (atom []) "4242" override)]
      (let [pane (first (tmux/panes! server))
            err (failure #(tmux/run-in-pane! pane "echo hi"))]
        (is (some? err))
        (is (= :tmux/closed (:tmux/error (ex-data err))))
        (is (= :run-in-pane (:tmux/operation (ex-data err))))
        (is (= :unknown (:tmux/dispatch (ex-data err))))
        (is (= :possible (:tmux/effects (ex-data err)))))))
  (let [translate #'tmux/translate
        err (translate :run-in-pane true (CommandRejectedException. "rejected" "send-keys" 1 ["boom"]))]
    (is (= :tmux/command-rejected (:tmux/error (ex-data err))))
    (is (= :unknown (:tmux/dispatch (ex-data err))))
    (is (= :possible (:tmux/effects (ex-data err)))))
  (let [translate #'tmux/translate]
    (doseq [op [:break-pane :retitle :paste :source-file :run-shell]]
      (let [rej (translate op true (CommandRejectedException. "rejected" "cmd" 1 ["boom"]))
            closed (translate op true (ServerClosedException. "closed" DispatchOutcome/NOT_DISPATCHED))]
        (is (= :unknown (:tmux/dispatch (ex-data rej))) (str op " rejected"))
        (is (= :possible (:tmux/effects (ex-data rej))) (str op " rejected"))
        (is (= :unknown (:tmux/dispatch (ex-data closed))) (str op " closed"))
        (is (= :possible (:tmux/effects (ex-data closed))) (str op " closed"))))))
