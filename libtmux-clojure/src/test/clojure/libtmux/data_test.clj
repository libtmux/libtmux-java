(ns libtmux.data-test
  (:require [clojure.core.protocols :as p]
            [clojure.edn :as edn]
            [clojure.test :refer [deftest is]]
            [libtmux.data :as data])
  (:import [io.github.libtmux PaneId SessionId WindowId WindowLayout]
           [io.github.libtmux.control ControlEvent Notification
            Notification$ClientDetached Notification$ClientSessionChanged Notification$ConfigError
            Notification$Continue Notification$Exit Notification$LayoutChanged Notification$Message
            Notification$PaneModeChanged Notification$PasteBufferChanged
            Notification$PasteBufferDeleted Notification$Pause Notification$SessionChanged
            Notification$SessionRenamed Notification$SessionWindowChanged
            Notification$SessionsChanged Notification$SubscriptionChanged Notification$Unknown
            Notification$WindowAdded Notification$WindowClosed Notification$WindowPaneChanged
            Notification$WindowRenamed]
           [io.github.libtmux.query FilterExpr]
           [java.time Instant]
           [java.util Optional]))

(deftest cardinality-is-strict-and-bounded
  (is (nil? (data/one-or-none [])))
  (is (= false (data/exactly-one [false])))
  (is (nil? (data/exactly-one [nil])))
  (is (= :item (data/one-or-none [:item])))
  (doseq [[f values reason] [[data/exactly-one [] :none]
                            [data/exactly-one [1 2] :multiple]
                            [data/one-or-none [1 2] :multiple]]]
    (let [error (try (f values) (catch clojure.lang.ExceptionInfo e e))]
      (is (= :tmux/cardinality (:tmux/error (ex-data error))))
      (is (= reason (:cardinality/reason (ex-data error))))))
  (let [observed (atom 0)
        items ((fn step [n]
                 (lazy-seq
                  (swap! observed inc)
                  (cons n (step (inc n))))) 0)]
    (is (thrown? clojure.lang.ExceptionInfo (data/one-or-none items)))
    (is (= 2 @observed))))

(deftest projection-is-edn-and-drops-references-recursively
  (let [at (Instant/parse "2026-09-20T00:00:00Z")
        value {:tmux/ref (Object.)
               :tmux/captured-at at
               :pane/floating? nil
               :pane/active? false
               :pane/current-path "raw\\xFF"
               :children [{:tmux/ref (Object.) :pane/id "%0"}]
               :tags #{:a :b}}
        projected (data/data value)]
    (is (= projected (edn/read-string (pr-str projected))))
    (is (= "2026-09-20T00:00:00Z" (:tmux/captured-at projected)))
    (is (false? (:pane/active? projected)))
    (is (contains? projected :pane/floating?))
    (is (not (contains? projected :pane/dead?)))
    (is (= "raw\\xFF" (:pane/current-path projected)))
    (is (= [{:pane/id "%0"}] (:children projected)))
    (is (not (contains? projected :tmux/ref))))
  (is (thrown? clojure.lang.ExceptionInfo (data/data (Object.)))))

(deftest physical-and-occurrence-identity-differ
  (let [entity {:tmux/realm "local" :tmux/server "opaque" :tmux/pid 12
                :tmux/kind :pane :tmux/id "%0"}
        first-link {:session/id "$0" :window/id "@0" :window/index 0}
        second-link (assoc first-link :window/index 1)
        a {:tmux/identity entity :tmux/link first-link}
        b {:tmux/identity entity :tmux/link second-link}]
    (is (data/same-entity? a b))
    (is (not (data/same-link? a b)))
    (is (data/same-link? a (assoc a :pane/title "renamed")))
    (is (not (data/same-entity? a (assoc-in b [:tmux/identity :tmux/pid] 13))))
    (is (not (data/same-entity? a (assoc-in b [:tmux/identity :tmux/server] "other"))))
    (is (thrown? clojure.lang.ExceptionInfo (data/entity-key {})))
    (is (thrown? clojure.lang.ExceptionInfo (data/link-key {:tmux/identity entity})))))

(deftest java-expression-adapters-follow-native-filter-arities
  (let [expression (FilterExpr/and [])
        a {:tmux/ref (Object.) :label :first}
        b {:tmux/ref (Object.) :label :second}
        entries [a b a]
        predicate (data/predicate expression)]
    (is (ifn? predicate))
    (is (true? (predicate a)))
    (is (thrown? clojure.lang.ExceptionInfo (predicate (data/data a))))
    (is (= entries (into [] (data/matching expression) entries)))
    (is (= entries (vec (data/matching expression entries))))
    (is (= [] (into [] (data/matching (FilterExpr/or [])) entries)))))

(defn- base-snapshot []
  {:tmux/identity {:tmux/realm "local" :tmux/server "/tmp/s" :tmux/pid 100 :tmux/kind :server :tmux/id "/tmp/s"}
   :tmux/server-start-time 1700000000
   :tmux/sessions [{:session/id "$0" :session/name "main" :session/attached? false}]
   :tmux/windows [{:tmux/link {:session/id "$0" :window/id "@0" :window/index 0}
                   :window/id "@0" :window/name "editor" :window/active? true
                   :window/width 80 :window/height 24 :window/layout "layout-0"}]
   :tmux/panes [{:tmux/link {:session/id "$0" :window/id "@0" :window/index 0}
                 :pane/id "%0" :pane/index 0 :pane/active? true
                 :pane/current-command "sh" :pane/floating? nil
                 :pane/width 80 :pane/height 24 :pane/left 0 :pane/top 0
                 :pane/title "t" :pane/current-path "/tmp" :pane/pid 200
                 :pane/edges {:top? true :bottom? true :left? true :right? true}}]
   :tmux/clients [{:client/name "/dev/pts/1" :client/session {:session/id "$0"}}]})

(deftest diff-is-deterministic-across-512-permutations-and-detects-replacement
  (let [s1 (base-snapshot)
        s2 (-> (base-snapshot)
               (update :tmux/sessions conj {:session/id "$1" :session/name "extra" :session/attached? true})
               (assoc-in [:tmux/windows 0 :window/name] "code")
               (update :tmux/windows conj {:tmux/link {:session/id "$1" :window/id "@1" :window/index 2}
                                           :window/id "@1" :window/name "logs" :window/active? true
                                           :window/width 80 :window/height 24 :window/layout "layout-1"})
               (update :tmux/panes conj {:tmux/link {:session/id "$1" :window/id "@1" :window/index 2}
                                         :pane/id "%1" :pane/index 0 :pane/active? true
                                         :pane/current-command "cat" :pane/floating? false
                                         :pane/width 80 :pane/height 24 :pane/left 0 :pane/top 0
                                         :pane/title "c" :pane/current-path "/tmp" :pane/pid 201
                                         :pane/edges {:top? true :bottom? true :left? true :right? true}})
               (assoc-in [:tmux/clients 0 :client/session] nil))
        expected (data/diff s1 s2)
        rng (java.util.Random. 42)]
    (is (= [] (data/diff s1 s1)))
    (is (seq expected))
    ;; 512 random permutations of collection order must yield the exact same diff vector
    (dotimes [_ 512]
      (let [shuffle-vec (fn [v]
                          (let [al (java.util.ArrayList. ^java.util.Collection v)]
                            (java.util.Collections/shuffle al rng)
                            (vec al)))
            p1 (-> s1
                   (update :tmux/sessions shuffle-vec)
                   (update :tmux/windows shuffle-vec)
                   (update :tmux/panes shuffle-vec)
                   (update :tmux/clients shuffle-vec))
            p2 (-> s2
                   (update :tmux/sessions shuffle-vec)
                   (update :tmux/windows shuffle-vec)
                   (update :tmux/panes shuffle-vec)
                   (update :tmux/clients shuffle-vec))]
        (is (= expected (data/diff p1 p2)))))
    ;; Server replacement emits single :server-replaced event
    (let [replaced (assoc-in s1 [:tmux/identity :tmux/pid] 999)]
      (is (= [{:change/kind :server-replaced
               :change/key ["local" "/tmp/s"]
               :change/before {:tmux/pid 100 :tmux/server-start-time 1700000000}
               :change/after {:tmux/pid 999 :tmux/server-start-time 1700000000}}]
             (data/diff s1 replaced))))
    (let [restarted (assoc s1 :tmux/server-start-time 1700000099)]
      (is (= [:server-replaced] (mapv :change/kind (data/diff s1 restarted)))))))

(deftest diff-rejects-malformed-and-unrelated-snapshots
  (let [s (base-snapshot)]
    (doseq [bad [nil
                 {}
                 (dissoc s :tmux/server-start-time)
                 (update s :tmux/identity dissoc :tmux/pid)
                 (update s :tmux/sessions conj "not-a-map")
                 (update s :tmux/sessions conj {:session/id "$0" :session/name "CONFLICT" :session/attached? false})
                 (update s :tmux/windows conj {:tmux/link {:session/id "$0" :window/id "@0" :window/index 0}
                                               :window/id "@0" :window/name "CONFLICT" :window/active? true
                                               :window/width 80 :window/height 24 :window/layout "x"})
                 (assoc s :tmux/panes "not-seq")]]
      (let [err (try (data/diff s bad) nil (catch clojure.lang.ExceptionInfo e e))]
        (is (= :tmux/invalid-data (:tmux/error (ex-data err))) (pr-str bad))))
    ;; Different endpoint rejected
    (let [other (assoc-in s [:tmux/identity :tmux/server] "/tmp/other")
          err (try (data/diff s other) nil (catch clojure.lang.ExceptionInfo e e))]
      (is (= :different-endpoint (:tmux/reason (ex-data err)))))
    ;; Malformed row fails BEFORE deciding on server replacement
    (let [bad-replaced (-> s
                           (assoc-in [:tmux/identity :tmux/pid] 999)
                           (update :tmux/sessions conj {:session/id "$bad"}))
          err (try (data/diff s bad-replaced) nil (catch clojure.lang.ExceptionInfo e e))]
      (is (= :tmux/invalid-data (:tmux/error (ex-data err)))))))

(deftest datafy-extends-java-handles-without-io
  (doseq [cls [io.github.libtmux.CapturedServer
               io.github.libtmux.Session
               io.github.libtmux.Window
               io.github.libtmux.Pane
               io.github.libtmux.Client
               ControlEvent]]
    (is (true? (extends? p/Datafiable cls)) (str cls))))

(deftest from-control-event-covers-every-notification-and-round-trips-edn
  (let [samples {Notification$WindowAdded (ControlEvent. "window-add" ["@1"] (Optional/empty)
                                                         (Notification$WindowAdded. (WindowId. "@1") true))
                 Notification$WindowClosed (ControlEvent. "unlinked-window-close" ["@2"] (Optional/empty)
                                                          (Notification$WindowClosed. (WindowId. "@2") false))
                 Notification$WindowRenamed (ControlEvent. "window-renamed" ["@3" "dev"] (Optional/empty)
                                                           (Notification$WindowRenamed. (WindowId. "@3") "dev" true))
                 Notification$WindowPaneChanged (ControlEvent. "window-pane-changed" ["@1" "%4"] (Optional/empty)
                                                               (Notification$WindowPaneChanged. (WindowId. "@1") (PaneId. "%4")))
                 Notification$LayoutChanged (ControlEvent. "layout-change" ["@1" "c3a4,80x24,0,0,1"] (Optional/empty)
                                                           (Notification$LayoutChanged. (WindowId. "@1") (WindowLayout/of "c3a4,80x24,0,0,1")))
                 Notification$SessionChanged (ControlEvent. "session-changed" ["$1" "main"] (Optional/empty)
                                                            (Notification$SessionChanged. (SessionId. "$1") "main"))
                 Notification$SessionRenamed (ControlEvent. "session-renamed" ["$1" "work"] (Optional/empty)
                                                            (Notification$SessionRenamed. (SessionId. "$1") "work"))
                 Notification$SessionsChanged (ControlEvent. "sessions-changed" [] (Optional/empty)
                                                             (Notification$SessionsChanged.))
                 Notification$SessionWindowChanged (ControlEvent. "session-window-changed" ["$1" "@2"] (Optional/empty)
                                                                  (Notification$SessionWindowChanged. (SessionId. "$1") (WindowId. "@2")))
                 Notification$ClientSessionChanged (ControlEvent. "client-session-changed" ["/dev/pts/1" "$1" "main"] (Optional/empty)
                                                                  (Notification$ClientSessionChanged. "/dev/pts/1" (SessionId. "$1") "main"))
                 Notification$ClientDetached (ControlEvent. "client-detached" ["/dev/pts/1"] (Optional/empty)
                                                            (Notification$ClientDetached. "/dev/pts/1"))
                 Notification$PaneModeChanged (ControlEvent. "pane-mode-changed" ["%2"] (Optional/empty)
                                                             (Notification$PaneModeChanged. (PaneId. "%2")))
                 Notification$PasteBufferChanged (ControlEvent. "paste-buffer-changed" ["buf0"] (Optional/empty)
                                                                (Notification$PasteBufferChanged. "buf0"))
                 Notification$PasteBufferDeleted (ControlEvent. "paste-buffer-deleted" ["buf0"] (Optional/empty)
                                                                (Notification$PasteBufferDeleted. "buf0"))
                 Notification$SubscriptionChanged (ControlEvent. "subscription-changed" ["sub" "$1" "@2" "0" "%3"] (Optional/of "ok")
                                                                 (Notification$SubscriptionChanged. "sub" "ok"
                                                                                                    (Optional/of (SessionId. "$1"))
                                                                                                    (Optional/of (WindowId. "@2"))
                                                                                                    (Optional/of (PaneId. "%3"))))
                 Notification$Pause (ControlEvent. "pause" ["%5"] (Optional/empty)
                                                   (Notification$Pause. (PaneId. "%5")))
                 Notification$Continue (ControlEvent. "continue" ["%5"] (Optional/empty)
                                                      (Notification$Continue. (PaneId. "%5")))
                 Notification$Message (ControlEvent. "message" ["hello"] (Optional/empty)
                                                     (Notification$Message. "hello"))
                 Notification$ConfigError (ControlEvent. "config-error" ["bad line"] (Optional/empty)
                                                         (Notification$ConfigError. "bad line"))
                 Notification$Exit (ControlEvent. "exit" ["bye"] (Optional/empty)
                                                  (Notification$Exit. (Optional/of "bye")))
                 Notification$Unknown (ControlEvent. "future-event" ["x"] (Optional/empty)
                                                     (Notification$Unknown. "future-event"))}
        permitted (set (.getPermittedSubclasses Notification))]
    (is (= permitted (set (keys samples))) "sample map must cover every sealed Notification subtype")
    (let [decoded (into {} (map (fn [[cls ev]] [cls (data/from-control-event ev)])) samples)
          types (map :event/type (vals decoded))]
      (is (= (count permitted) (count (set types))) "each Notification subtype must map to a distinct :event/type")
      (doseq [[cls m] decoded]
        (if (= cls Notification$Unknown)
          (is (= :unknown (:event/type m)))
          (is (not= :unknown (:event/type m)) (str "unmapped Notification subtype: " cls)))
        (is (= m (edn/read-string (pr-str m))) (str "must round-trip through EDN: " cls))))
    (is (= (data/from-control-event (get samples Notification$WindowRenamed))
           (p/datafy (get samples Notification$WindowRenamed))))
    (is (= :json (:window/layout-format
                  (data/from-control-event
                   (ControlEvent. "layout-change" ["@1" "{}"] (Optional/empty)
                                  (Notification$LayoutChanged. (WindowId. "@1") (WindowLayout/of "{}")))))))))
