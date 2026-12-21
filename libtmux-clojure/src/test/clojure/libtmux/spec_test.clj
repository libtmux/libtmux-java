(ns libtmux.spec-test
  (:require [clojure.spec.alpha :as s]
            [clojure.test :refer [deftest is]]
            [libtmux.async :as async]
            [libtmux.control :as control]
            [libtmux.core :as core]
            [libtmux.core-test :as core-test]
            [libtmux.data :as data]
            [libtmux.spec :as spec])
  (:import [io.github.libtmux Session_]
           [io.github.libtmux.control ControlEvent]
           [java.time Duration]
           [java.util ArrayList Optional]))

(deftest specs-validate-core-shapes-and-instrument
  (is (true? (spec/conforms? :tmux/open-options {:socket-name "demo"})))
  (is (false? (spec/conforms? :tmux/open-options {:socket-name "demo" :socket-path "/tmp/x"})))
  (is (false? (spec/conforms? :tmux/open-options {:socket-name "demo" :bogus true})))
  (is (true? (spec/conforms? :tmux/new-session-options {:name "demo" :command ["/bin/sh"]})))
  (is (false? (spec/conforms? :tmux/new-session-options {:name 42})))
  (is (false? (spec/conforms? :tmux/new-session-options {:name "demo" :extra 1})))
  (is (true? (spec/conforms? :tmux/split-pane-options {:direction :right :percent 30})))
  (is (false? (spec/conforms? :tmux/split-pane-options {:direction :sideways})))
  (is (false? (spec/conforms? :tmux/split-pane-options {:cells 10 :percent 30})))
  (is (false? (spec/conforms? :tmux/split-pane-options {:empty? true :command ["/bin/cat"]})))
  (is (true? (spec/conforms? :tmux/capture-options {:from :history :to 0 :hyperlinks? true})))
  (is (false? (spec/conforms? :tmux/capture-options {:from :bogus})))
  (is (false? (spec/conforms? :tmux/capture-options {:unknown true})))
  (is (true? (spec/conforms? :tmux/run-in-pane-options {:timeout (Duration/ofSeconds 5)})))
  (is (false? (spec/conforms? :tmux/run-in-pane-options {:timeout Duration/ZERO})))
  (is (true? (spec/conforms? :tmux/watch-options {:attach-timeout (Duration/ofSeconds 2)
                                                  :refresh-every Duration/ZERO})))
  (is (false? (spec/conforms? :tmux/watch-options {:refresh-timeout (Duration/ofSeconds 2)})))
  (is (false? (spec/conforms? :tmux/watch-options {:attach-timeout 500})))
  (is (true? (spec/conforms? :tmux/subscribe-options {:encoding :utf-8 :capacity 16 :max-bytes 1024})))
  (is (false? (spec/conforms? :tmux/subscribe-options {:encoding :latin1})))
  (let [ev-empty (data/from-control-event (ControlEvent. "sessions-changed" [] (Optional/empty)))
        ev-renamed (data/from-control-event (ControlEvent. "session-renamed" ["$0" "demo"] (Optional/empty)))
        ev-valued (data/from-control-event (ControlEvent. "subscription-changed" ["sub" "$0" "@0" "0" "%0"] (Optional/of "val")))
        ev-layout (data/from-control-event (ControlEvent. "layout-change" ["@0" "bb62,80x24,0,0,0"] (Optional/empty)))]
    (is (true? (spec/conforms? :stream/event ev-empty)))
    (is (true? (spec/conforms? :stream/event ev-renamed)))
    (is (true? (spec/conforms? :stream/event ev-valued)))
    (is (= "val" (:event/value ev-valued)))
    (is (true? (spec/conforms? :stream/event ev-layout)))
    (is (= :layout-changed (:event/type ev-layout)))
    (is (true? (spec/conforms? :stream/delivery {:stream/status :event
                                                 :event/sequence 1
                                                 :tmux/identity {:tmux/realm "r" :tmux/server "s" :tmux/pid 1}
                                                 :event ev-renamed
                                                 :loss {:upstream/events 0}})))
    (is (false? (spec/conforms? :stream/event (assoc ev-renamed :event/fields {}))))
    (is (false? (spec/conforms? :stream/event (assoc ev-renamed :event/value 123))))
    (is (false? (spec/conforms? :stream/event (dissoc ev-renamed :event/value))))
    (is (false? (spec/conforms? :stream/delivery {:stream/status :event
                                                  :event (assoc ev-renamed :event/fields {})}))))
  (with-open [server (core-test/mock-server-with-graph (atom []))]
    (let [snap (core/snapshot! server)]
      (is (true? (spec/conforms? :tmux/session (first (:tmux/sessions snap)))))
      (is (true? (spec/conforms? :tmux/window (first (:tmux/windows snap)))))
      (is (true? (spec/conforms? :tmux/pane (first (:tmux/panes snap)))))
      (is (true? (spec/conforms? :tmux/client (first (:tmux/clients snap)))))
      (is (true? (spec/conforms? :tmux/client {:client/name "/dev/pts/detached"
                                               :client/session nil
                                               :client/active-window nil
                                               :client/active-pane nil})))))
  (is (true? (spec/conforms? :stream/delivery {:stream/status :event
                                               :event/sequence 1 :pane/id "%0"
                                               :output/text "hi"
                                               :decoder/reset :capacity
                                               :decoder/resets 1
                                               :loss {:upstream/events 0}})))
  (is (false? (spec/conforms? :stream/delivery {:stream/status :event
                                                :tmux/identity {:tmux/realm "r"}})))
  (is (false? (spec/conforms? :stream/delivery {:stream/status :event
                                                :decoder/reset :bogus})))
  (is (false? (spec/conforms? :stream/delivery {:stream/status :event
                                                :event {:event/type :session-renamed}})))
  (is (true? (spec/conforms? :stream/delivery {:stream/status :gap :gap/events 3
                                               :decoder/reset :gap :decoder/resets 1
                                               :loss {:upstream/events 3}})))
  (is (true? (spec/conforms? :stream/delivery {:stream/status :terminal :stream/terminal {:reason :closed}})))
  (is (false? (spec/conforms? :stream/delivery {:stream/status :terminal})))
  (is (true? (spec/conforms? :tmux/runtime-options {:max-running 2 :queue-limit 8
                                                    :close-timeout (Duration/ofSeconds 1)})))
  (is (false? (spec/conforms? :tmux/runtime-options {:max-running 1})))
  (is (false? (spec/conforms? :tmux/runtime-options {:max-running Integer/MAX_VALUE :queue-limit 1})))
  (is (false? (spec/conforms? :tmux/runtime-options {:max-running Integer/MAX_VALUE})))
  (is (true? (spec/conforms? :tmux/subscribe-events-options {:capacity 16})))
  (is (false? (spec/conforms? :tmux/subscribe-events-options {:capacity 0})))
  (is (true? (spec/conforms? :tmux/submit-options {:kind :wait :timeout (Duration/ofSeconds 1)})))
  (is (false? (spec/conforms? :tmux/submit-options {:kind :unknown})))
  (is (true? (spec/conforms? :tmux/environment {"FOO" "bar"})))
  (is (false? (spec/conforms? :tmux/environment {"FOO=BAR" "baz"})))
  (is (true? (spec/conforms? :tmux/run-result
                             {:run/outcome :finished :run/exit-status 3
                              :run/output ["built"] :run/exact? true :run/succeeded? false})))
  (is (true? (spec/conforms? :tmux/error-summary
                             (core/error-summary
                              (ex-info "bad" {:tmux/error :tmux/validation
                                              :tmux/operation :new-session
                                              :tmux/phase :validation
                                              :tmux/dispatch :not-dispatched
                                              :tmux/effects :none
                                              :tmux/reason :invalid-value
                                              :tmux/option :name})))))
  (is (string? (s/explain-str :tmux/capture-options {:from :bogus})))
  (spec/instrument)
  (try
    (is (= :only (data/one-or-none [:only])))
    (is (= :only (data/one-or-none #{:only})))
    (is (= :only (data/one-or-none (doto (ArrayList.) (.add :only)))))
    (is (= :only (data/exactly-one #{:only})))
    (let [expr (.is (Session_/name) "demo")]
      (is (fn? (data/matching expr)))
      (is (= [] (vec (data/matching expr [])))))
    (is (map? (core/error-summary (ex-info "e" {:tmux/error :tmux/not-found}))))
    (let [err (try (core/capture! nil {:from :bogus}) nil (catch clojure.lang.ExceptionInfo e e))]
      (is (contains? (ex-data err) ::s/problems)))
    (let [err (try (control/watch! nil {:refresh-timeout (Duration/ofSeconds 1)})
                   nil
                   (catch clojure.lang.ExceptionInfo e e))]
      (is (contains? (ex-data err) ::s/problems)))
    (let [err (try (control/subscribe-events! nil {:capacity 0})
                   nil
                   (catch clojure.lang.ExceptionInfo e e))]
      (is (contains? (ex-data err) ::s/problems)))
    (let [err (try (async/runtime! {:max-running 1})
                   nil
                   (catch clojure.lang.ExceptionInfo e e))]
      (is (contains? (ex-data err) ::s/problems)))
    (let [err (try (core/new-session! nil {:name 42})
                   nil
                   (catch clojure.lang.ExceptionInfo e e))]
      (is (contains? (ex-data err) ::s/problems)))
    ;; resize! spec accepts 3-arg absolute [target width height] and relative [pane dir cells],
    ;; rejecting invalid width <= 0 with ::s/problems
    (let [resize-args (:args (s/get-spec `core/resize!))]
      (is (s/valid? resize-args [nil 80 24]))
      (is (s/valid? resize-args [nil :up 2]))
      (is (not (s/valid? resize-args [nil 0 24])))
      (is (not (s/valid? resize-args [nil {:width 80 :height 24}]))))
    (let [err (try (core/resize! nil 0 24)
                   nil
                   (catch clojure.lang.ExceptionInfo e e))]
      (is (contains? (ex-data err) ::s/problems)))
    #_{:clj-kondo/ignore [:type-mismatch]}
    (let [err (try (data/one-or-none 42) nil (catch clojure.lang.ExceptionInfo e e))]
      (is (contains? (ex-data err) ::s/problems)))
    (finally
      (spec/unstrument))))
