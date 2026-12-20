(ns libtmux.spec-test
  (:require [clojure.spec.alpha :as s]
            [clojure.spec.test.alpha :as stest]
            [clojure.test :refer [deftest is]]
            [libtmux.core :as core]
            [libtmux.data :as data]
            [libtmux.spec :as spec]))

(deftest specs-validate-core-shapes-and-instrument
  (is (true? (spec/conforms? :tmux/new-session-options {:name "demo" :command ["/bin/sh"]})))
  (is (false? (spec/conforms? :tmux/new-session-options {:name 42})))
  (is (true? (spec/conforms? :tmux/split-pane-options {:direction :right :percent 30})))
  (is (false? (spec/conforms? :tmux/split-pane-options {:direction :sideways})))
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
  (stest/instrument `[data/one-or-none core/error-summary])
  (try
    (is (= :only (data/one-or-none [:only])))
    (is (map? (core/error-summary (ex-info "e" {:tmux/error :tmux/not-found}))))
    (finally
      (stest/unstrument `[data/one-or-none core/error-summary]))))
