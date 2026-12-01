(ns libtmux.private-server-test
  (:require [clojure.test :refer [deftest is]]
            [libtmux.async :as async]
            [libtmux.core :as tm])
  (:import [java.nio.file Files Path]
           [java.nio.file.attribute FileAttribute]
           [java.time Duration]))

(defn- ^Path test-root []
  (let [base (Path/of "/tmp/libtmux-java-test" (make-array String 0))]
    (Files/createDirectories base (make-array FileAttribute 0))
    (Files/createTempDirectory base "clj-" (make-array FileAttribute 0))))

(defn- options [root]
  (cond-> {:root root}
    (System/getProperty "libtmux.tmux") (assoc :binary (System/getProperty "libtmux.tmux"))))

(defn- expected-exit? [status exit]
  (contains? #{{:program/outcome :exited :program/status status}
               {:program/outcome :unavailable :program/reason :status-missing}}
             exit))

(deftest a-started-server-answers-and-close-removes-its-directory
  (let [root (test-root)
        server (tm/start! (options root))
        directory (atom nil)]
    (try
      (tm/new-session! server {:name "started"})
      (is (= ["started"] (mapv :session/name (tm/sessions! server))))
      (reset! directory (first (iterator-seq (.iterator (Files/list root)))))
      (is (some? @directory))
      (finally (tm/close! server)))
    (is (not (Files/exists @directory (make-array java.nio.file.LinkOption 0))))
    (Files/delete root)))

(deftest unknown-start-options-are-rejected-before-anything-starts
  (let [root (test-root)
        error (try (tm/start! {:root root :socket-path "/tmp/x"}) nil
                   (catch clojure.lang.ExceptionInfo e e))]
    (is (= :tmux/validation (:tmux/error (ex-data error))))
    (is (= 0 (count (iterator-seq (.iterator (Files/list root))))))
    (Files/delete root)))

(deftest a-program-observation-timeout-keeps-the-program-open
  (let [root (test-root)]
    (try
      (with-open [program (tm/start-program!
                           {:executable "/bin/sh"
                            :args ["-c" "read answer; printf 'answer: %s\\n' \"$answer\"; exit 7"]
                            :launch (options root)})]
        (is (= {:program/outcome :timed-out}
               (tm/wait-program! program (Duration/ofMillis 150))))
        (let [pane (tm/program-pane program)]
          (tm/send-literal! pane "computed")
          (tm/send-keys! pane ["Enter"])
          (is (expected-exit? 7 (tm/wait-program! program (Duration/ofSeconds 5))))
          (is (some #{"answer: computed"} (tm/capture! pane)))))
      (finally (Files/delete root)))))

(deftest an-owned-run-returns-the-exit-observation-and-screen
  (let [root (test-root)]
    (try
      (let [result (tm/run-program!
                    {:executable "/bin/sh" :args ["-c" "printf 'built\\n'; exit 7"]
                     :launch (options root)}
                    (Duration/ofSeconds 5))]
        (is (expected-exit? 7 (:program/exit result)))
        (is (some #{"built"} (:program/screen result))))
      (finally (Files/delete root)))))

(deftest cancelling-an-owned-task-settles-after-application-cleanup
  (let [root (test-root)
        marker (.resolve root "started")
        links (make-array java.nio.file.LinkOption 0)]
    (try
      (with-open [^libtmux.async.AsyncRuntime runtime (async/runtime! {:max-running 2})]
        (let [run (async/submit!
                   runtime {:kind :wait}
                   #(tm/run-program!
                     {:executable "/bin/sh"
                      :args ["-c" "touch \"$1\"; exec sleep 30" "worker" (str marker)]
                      :launch (options root)}
                     (Duration/ofSeconds 20)))]
          (is (loop [attempts 200]
                (cond
                  (Files/exists marker links) true
                  (zero? attempts) false
                  :else (do (Thread/sleep 15) (recur (dec attempts))))))
          (is (true? (async/cancel! run)))
          (let [failure (try (deref run 5000 ::timeout) (catch Exception e e))]
            (is (= :cancelled (:tmux/error (ex-data failure)))))
          (with-open [children (Files/list root)]
            (is (= [marker] (vec (.toList children)))))))
      (finally
        (Files/deleteIfExists marker)
        (Files/delete root)))))
