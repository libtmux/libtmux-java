(ns libtmux.spec-test
  (:require [clojure.spec.alpha :as s]
            [clojure.test :refer [deftest is]]
            [libtmux.core :as core]
            [libtmux.data :as data]
            [libtmux.spec :as spec])
  (:import [java.time Duration]))

(deftest specs-validate-core-shapes-and-instrument
  (is (true? (spec/conforms? :tmux/new-session-options {:name "demo" :command ["/bin/sh"]})))
  (is (false? (spec/conforms? :tmux/new-session-options {:name 42})))
  (is (true? (spec/conforms? :tmux/split-pane-options {:direction :right :percent 30})))
  (is (false? (spec/conforms? :tmux/split-pane-options {:direction :sideways})))
  (is (true? (spec/conforms? :tmux/capture-options {:from :history :to 0 :hyperlinks? true})))
  (is (false? (spec/conforms? :tmux/capture-options {:from :bogus})))
  (is (true? (spec/conforms? :tmux/run-in-pane-options {:timeout (Duration/ofSeconds 5)})))
  (is (false? (spec/conforms? :tmux/run-in-pane-options {:timeout Duration/ZERO})))
  (is (true? (spec/conforms? :tmux/watch-options {:attach-timeout (Duration/ofSeconds 2)})))
  (is (false? (spec/conforms? :tmux/watch-options {:attach-timeout 500})))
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
    (is (= :only (data/exactly-one [:only])))
    (is (map? (core/error-summary (ex-info "e" {:tmux/error :tmux/not-found}))))
    #_{:clj-kondo/ignore [:type-mismatch]}
    (is (thrown? clojure.lang.ExceptionInfo (data/one-or-none :not-sequential)))
    (is (thrown? clojure.lang.ExceptionInfo (core/capture! nil {:from :bogus})))
    (finally
      (spec/unstrument))))
