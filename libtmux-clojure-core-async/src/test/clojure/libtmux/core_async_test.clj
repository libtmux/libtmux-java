(ns libtmux.core-async-test
  (:require [clojure.core.async :as async]
            [clojure.test :refer [deftest is]]
            [libtmux.async :as tasync]
            [libtmux.control :as control]
            [libtmux.core-async :as adapter])
  (:import [java.io StringWriter]
           [java.util.concurrent CountDownLatch TimeUnit]))

(defn- take-within [channel]
  (let [timeout (async/timeout 500)
        [value port] (async/alts!! [channel timeout] :priority true)]
    (if (identical? port timeout) ::timeout value)))

(deftest forwards-events-and-publishes-terminal-after-cleanup
  (let [calls (atom 0)
        closed (CountDownLatch. 1)]
    (with-redefs [control/subscribe! (fn [_ _] ::subscription)
                  control/next! (fn [_]
                                  (case (int (swap! calls inc))
                                    1 {:stream/status :timeout}
                                    2 {:stream/status :event :output/bytes (byte-array [1 2])
                                       :loss {:upstream/events 3 :adapter/events 0}}
                                    {:stream/status :terminal
                                     :stream/terminal {:reason :ended}}))
                  control/close! (fn [_] (.countDown closed))]
      (let [owner (adapter/observe! ::connection)]
        (is (= [1 2] (vec (:output/bytes (take-within (adapter/events owner))))))
        (is (= :ended (:reason (take-within (adapter/terminal owner)))))
        (is (.await closed 500 TimeUnit/MILLISECONDS))
        (is (= {:events 1} (adapter/limits owner)))))))

(deftest consumer-close-reports-adapter-stop-after-a-java-read-returns
  (let [entered (CountDownLatch. 1)
        released (CountDownLatch. 1)]
    (with-redefs [control/subscribe! (fn [_ _] ::subscription)
                  control/next! (fn [_]
                                  (.countDown entered)
                                  (.await released)
                                  {:stream/status :terminal
                                   :stream/terminal {:reason :closed}})
                  control/close! (fn [_] (.countDown released))]
      (let [owner (adapter/observe! ::connection)]
        (is (.await entered 500 TimeUnit/MILLISECONDS))
        (async/close! (adapter/events owner))
        (is (= :adapter-stopped (:reason (take-within (adapter/terminal owner)))))))))

(deftest transactional-consumer-close-does-not-consume-the-stop
  (let [entered (CountDownLatch. 1)
        release (CountDownLatch. 1)
        closes (atom 0)]
    (with-redefs [control/subscribe! (fn [_ _] ::subscription)
                  control/next! (fn [_]
                                  (.countDown entered)
                                  (.await release)
                                  {:stream/status :terminal
                                   :stream/terminal {:reason :closed
                                                     :loss {:upstream/events 0 :upstream/bytes 0}}})
                  control/close! (fn [_]
                                   (io! (swap! closes inc) (.countDown release)))]
      (let [owner (adapter/observe! ::connection)]
        (try
          (is (.await entered 500 TimeUnit/MILLISECONDS))
          (is (thrown? IllegalStateException
                       (dosync (async/close! (adapter/events owner)))))
          (adapter/stop! owner)
          (is (pos? @closes) "a rejected transaction must leave ordinary stop effective")
          (finally
            (.countDown release)
            (is (= :adapter-stopped (:reason (take-within (adapter/terminal owner)))))))))))

(deftest consumer-close-stops-worker-blocked-on-event-put
  (let [read-count (atom 0)
        closed (atom false)
        cleaned (CountDownLatch. 1)]
    (with-redefs [control/subscribe! (fn [_ _] ::subscription)
                  control/next! (fn [_ & _]
                                  (if @closed
                                    {:stream/status :terminal :stream/terminal {:reason :closed}}
                                    (do (swap! read-count inc)
                                        {:stream/status :event :output/bytes (byte-array [1])})))
                  control/close! (fn [_] (reset! closed true) (.countDown cleaned))]
      (let [owner (adapter/observe! ::connection)]
        ;; No consumer receives the unbuffered event; close must win the alts!!.
        (async/close! (adapter/events owner))
        (is (= :adapter-stopped (:reason (take-within (adapter/terminal owner)))))
        (is (.await cleaned 500 TimeUnit/MILLISECONDS))
        (is (<= @read-count 1))))))

(deftest owner-stop-wins-a-blocked-event-put
  (let [offered (CountDownLatch. 1)
        closed (atom false)]
    (with-redefs [control/subscribe! (fn [_ _] ::subscription)
                  control/next! (fn [_ & _]
                                  (if @closed
                                    {:stream/status :terminal :stream/terminal {:reason :closed}}
                                    (do (.countDown offered)
                                        {:stream/status :event :output/bytes (byte-array [1])})))
                  control/close! (fn [_] (reset! closed true))]
      (let [owner (adapter/observe! ::connection)]
        (is (.await offered 500 TimeUnit/MILLISECONDS))
        (adapter/stop! owner)
        (is (= :adapter-stopped (:reason (take-within (adapter/terminal owner)))))))))

(deftest owner-stop-preserves-upstream-loss-and-trailing-text
  (doseq [gap? [false true]]
  (let [offered (CountDownLatch. 1)
        closed (atom false)
        closed-reads (atom 0)
        upstream {:reason :closed :loss {:upstream/events 3 :upstream/bytes 14}
                  :trailing-text (if gap? {} {"%1" "\\xc3"})}]
    (with-redefs [control/subscribe! (fn [_ _] ::subscription)
                  control/next! (fn [_ & _]
                                  (if @closed
                                    (if (and gap? (= 1 (swap! closed-reads inc)))
                                      {:stream/status :gap :gap/events 3}
                                      {:stream/status :terminal :stream/terminal upstream})
                                    (do (.countDown offered)
                                        {:stream/status :event :output/text "pending"
                                         :loss {:upstream/events 3 :upstream/bytes 14}})))
                  control/close! (fn [_] (reset! closed true))]
      (let [owner (adapter/observe! ::connection)]
        (is (.await offered 500 TimeUnit/MILLISECONDS))
        (adapter/stop! owner)
        (let [outcome (take-within (adapter/terminal owner))]
          (is (= :adapter-stopped (:reason outcome)))
          (is (= {:upstream/events 3 :upstream/bytes 14 :adapter/events 1} (:loss outcome)))
          (is (= upstream (:upstream/terminal outcome)))))))))

(deftest worker-failure-is-terminal-and-does-not-close-borrowed-connection
  (let [subscription-closes (atom 0)]
    (with-redefs [control/subscribe! (fn [_ _] ::subscription)
                  control/next! (fn [_] (throw (ex-info "boom" {:source :test})))
                  control/close! (fn [_] (swap! subscription-closes inc))]
      (let [owner (adapter/observe! ::borrowed)
            terminal (take-within (adapter/terminal owner))]
        (is (= :adapter-failure (:reason terminal)))
        (is (= :test (:source (ex-data (:cause terminal)))))
        (is (= 1 @subscription-closes))))))

(deftest validation-precedes-subscription
  (let [subscribed (atom 0)]
    (with-redefs [control/subscribe! (fn [_ _] (swap! subscribed inc) ::subscription)]
      (is (thrown? IllegalArgumentException (adapter/observe! ::connection {:event-capacity -1})))
      (is (thrown? IllegalArgumentException (adapter/observe! ::connection {:unknown true})))
      (is (thrown? IllegalArgumentException (adapter/observe! ::connection {:encoding :invalid})))
      (is (thrown? IllegalArgumentException
                   (adapter/observe! ::connection {:max-bytes (+ Long/MAX_VALUE 1N)})))
      (is (thrown? IllegalArgumentException
                   (adapter/observe! ::connection {:decoder-capacity (+ Integer/MAX_VALUE 1N)})))
      (doseq [bad [0 -1 "10" nil]]
        (is (thrown? IllegalArgumentException
                     (adapter/observe! ::connection {:max-bytes bad})))
        (is (thrown? IllegalArgumentException
                     (adapter/observe! ::connection {:decoder-capacity bad}))))
      (is (thrown? IllegalArgumentException (adapter/stop! nil)))
      (is (zero? @subscribed)))))

(deftest forwards-max-bytes-and-decoder-capacity-when-supplied
  (let [seen (atom [])]
    (with-redefs [control/subscribe! (fn [_ opts] (swap! seen conj opts) ::subscription)
                  control/next! (fn [_] {:stream/status :terminal
                                         :stream/terminal {:reason :closed
                                                           :loss {:upstream/events 0
                                                                  :upstream/bytes 0}}})
                  control/close! (fn [_] nil)]
      (let [default-owner (adapter/observe! ::connection)]
        (is (= :closed (:reason (take-within (adapter/terminal default-owner))))))
      (let [tuned-owner (adapter/observe! ::connection {:max-bytes 4096
                                                        :decoder-capacity 16})]
        (is (= :closed (:reason (take-within (adapter/terminal tuned-owner))))))
      (is (= [{:capacity 256 :encoding :bytes}
              {:capacity 256 :encoding :bytes
               :max-bytes 4096 :decoder-capacity 16}]
             @seen)))))

(deftest cleanup-failure-outcome-includes-adapter-loss
  (let [offered (CountDownLatch. 1)
        cleanup (ex-info "close failed" {:source :cleanup-test})]
    (with-redefs [control/subscribe! (fn [_ _] ::subscription)
                  control/next! (fn [_]
                                  (.countDown offered)
                                  {:stream/status :event
                                   :output/bytes (byte-array [1])})
                  control/close! (fn [_] (throw cleanup))]
      (let [owner (adapter/observe! ::connection)]
        (is (.await offered 500 TimeUnit/MILLISECONDS))
        (is (thrown? clojure.lang.ExceptionInfo (adapter/stop! owner)))
        (let [terminal (take-within (adapter/terminal owner))]
          (is (= :cleanup-failure (:reason terminal)))
          (is (identical? cleanup (:cause terminal)))
          (is (= {:adapter/events 1} (:loss terminal))))))))

(deftest cleanup-failure-preserves-recorded-terminal-outcome
  (let [cleanup (ex-info "close failed" {:source :cleanup-test})
        upstream {:reason :completed
                  :loss {:upstream/events 2 :upstream/bytes 9}
                  :trailing-text {"%1" "\\xc3"}}]
    (with-redefs [control/subscribe! (fn [_ _] ::subscription)
                  control/next! (fn [_]
                                  {:stream/status :terminal
                                   :stream/terminal upstream})
                  control/close! (fn [_] (throw cleanup))]
      (let [owner (adapter/observe! ::connection)
            terminal (take-within (adapter/terminal owner))]
        (is (= :completed (:reason terminal)))
        (is (= {:upstream/events 2 :upstream/bytes 9 :adapter/events 0}
               (:loss terminal)))
        (is (= {"%1" "\\xc3"} (:trailing-text terminal)))
        (is (identical? cleanup (:cleanup/cause terminal)))))))

(deftest adapter-loss-counts-discarded-event-on-stop
  (let [offered (CountDownLatch. 1)
        closed (atom false)]
    (with-redefs [control/subscribe! (fn [_ _] ::subscription)
                  control/next! (fn [_ & _]
                                  (if @closed
                                    {:stream/status :terminal
                                     :stream/terminal {:reason :closed
                                                       :loss {:upstream/events 0 :upstream/bytes 0}}}
                                    (do (.countDown offered)
                                        {:stream/status :event :output/bytes (byte-array [1])
                                         :loss {:upstream/events 0 :upstream/bytes 0}})))
                  control/close! (fn [_] (reset! closed true))]
      (let [owner (adapter/observe! ::connection)]
        (is (.await offered 500 TimeUnit/MILLISECONDS))
        ;; Stop without reading the unbuffered event: alts!! picks stop-channel and discards it.
        (adapter/stop! owner)
        (let [outcome (take-within (adapter/terminal owner))]
          (is (= :adapter-stopped (:reason outcome)))
          (is (= 1 (get-in outcome [:loss :adapter/events]))))))))

(deftest with-open-compiles-reflection-free-without-autoclosable-hints
  (let [warnings (StringWriter.)]
    (binding [*err* warnings
              *warn-on-reflection* true]
      (eval '(fn [s]
               (with-open [r (libtmux.async/runtime!)
                           c (libtmux.control/attach! s)
                           st (libtmux.control/subscribe! c)
                           a (libtmux.core-async/observe! c)]
                 [r c st a]))))
    (is (= "" (str warnings)) (str "Unexpected reflection warnings: " warnings)))
  (with-redefs [control/attach! (fn [_] (reify java.lang.AutoCloseable (close [_])))
                control/subscribe! (fn [_] (reify java.lang.AutoCloseable (close [_])))
                adapter/observe! (fn [_] (reify java.lang.AutoCloseable (close [_])))]
    (with-open [r (tasync/runtime!)
                c (control/attach! :s)
                st (control/subscribe! c)
                a (adapter/observe! c)]
      (is (instance? java.lang.AutoCloseable r))
      (is (instance? java.lang.AutoCloseable c))
      (is (instance? java.lang.AutoCloseable st))
      (is (instance? java.lang.AutoCloseable a)))))
