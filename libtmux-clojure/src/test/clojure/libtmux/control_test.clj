(ns libtmux.control-test
  (:require [clojure.test :refer [deftest is]]
            [libtmux.control :as control]
            [libtmux.core :as core]
            [libtmux.core-test :as core-test]
            [libtmux.data :as data])
  (:import [io.github.libtmux PaneId]
           [io.github.libtmux.batch OperationOutcome]
           [io.github.libtmux.control ControlEvent ControlReply ControlTestSupport EventSubscription PaneOutput PaneOutputDecoder]
           [java.io IOException]
           [java.lang AutoCloseable]
           [java.nio ByteBuffer]
           [java.time Duration]
           [java.util Optional]
           [java.util.concurrent CountDownLatch TimeUnit]
           [java.util.concurrent.locks ReentrantLock]))

(defn- test-stream
  ([encoding capacity] (test-stream encoding capacity 16777216))
  ([encoding capacity max-bytes]
   (libtmux.control.OutputStream.
    (ControlTestSupport/outputSubscription (int capacity) (long max-bytes))
    {:tmux/endpoint :test} {:encoding encoding :capacity capacity}
    (atom (cond-> {:sequence 0}
            (= encoding :utf-8) (assoc :decoder (PaneOutputDecoder. 1))))
    (ReentrantLock.))))

(defn- test-event-stream [capacity]
  (libtmux.control.EventStream.
   (ControlTestSupport/eventSubscription (int capacity))
   {:tmux/endpoint :test} {:capacity capacity}
   (atom {:sequence 0})
   (ReentrantLock.)))

(defn- offer-bytes! [^libtmux.control.OutputStream stream pane octets]
  (ControlTestSupport/offer
   (.-subscription stream)
   (PaneOutput. (PaneId. pane) "unrelated predecoded text"
                (ByteBuffer/wrap (byte-array (map unchecked-byte octets))))))

(defn- offer! [^libtmux.control.OutputStream stream pane text]
  (ControlTestSupport/offer
   (.-subscription stream)
   (PaneOutput. (PaneId. pane) text
                (ByteBuffer/wrap (.getBytes ^String text "UTF-8")))))

(defn- offer-event! [^libtmux.control.EventStream stream ^ControlEvent event]
  (ControlTestSupport/offer (.-subscription stream) event))

(defn- end! [stream cause]
  (ControlTestSupport/end
   (if (instance? libtmux.control.OutputStream stream)
     (.-subscription ^libtmux.control.OutputStream stream)
     (.-subscription ^libtmux.control.EventStream stream))
   cause))

(deftest local-close-remains-available-during-cancellation
  (with-open [^libtmux.control.OutputStream stream (test-stream :bytes 1)]
    (let [^EventSubscription subscription (.-subscription stream)]
      (is (thrown? IllegalStateException (dosync (control/close! stream))))
      (is (false? (.isClosed subscription)))
      (let [result (binding [core/*execution-check* (fn [_] (throw (ex-info "cancelled" {:tmux/error :cancelled})))]
                     (try (control/close! stream) :closed
                          (catch clojure.lang.ExceptionInfo failure failure)))]
        (is (= :closed result)))
      (is (.isClosed subscription)))))

(deftest timed-read-drains-output-that-arrives-at-termination
  (with-open [^libtmux.control.OutputStream stream (test-stream :bytes 8)]
    (let [cause (IOException. "transport ended")
          reader #'libtmux.control/read-delivery!
          read-fn @reader]
      (with-redefs-fn
        {reader (fn [subscription timeout]
                  (let [delivery (read-fn subscription timeout)]
                    (offer! stream "%1" "last")
                    (end! stream cause)
                    delivery))}
        #(let [step (control/next! stream Duration/ZERO)]
           (is (= :event (:stream/status step)))
           (is (= [108 97 115 116] (vec (:output/bytes step))))))
      (let [step (control/next! stream Duration/ZERO)]
        (is (= :terminal (:stream/status step)))
        (is (identical? cause (get-in step [:stream/terminal :cause]))))
      (is (.isEmpty (.poll ^EventSubscription (.-subscription stream)))))))

(deftest protocol-complete-does-not-claim-command-completion
  (doseq [[status expected] [[OperationOutcome/COMPLETE :complete]
                            [OperationOutcome/FAILED :failed]
                            [OperationOutcome/UNKNOWN :unknown]]]
    (is (= {:reply/status expected :reply/lines ["reply"]
            :operation/completion :unverified}
           (#'control/reply-data (ControlReply. status ["reply"]))))))

(deftest invalid-input-does-not-contact-tmux
  (doseq [action [#(control/attach! {}) #(control/send! nil ["list-panes"])
                  #(control/subscribe! nil) #(control/next! nil) #(control/close! nil)
                  #(control/subscribe! nil {:max-bytes 1})]]
    (let [failure (try (action) (catch clojure.lang.ExceptionInfo error error))]
      (is (= :tmux/validation (:tmux/error (ex-data failure))))
      (is (= :not-dispatched (:tmux/dispatch (ex-data failure))))))
  (let [failure (try (control/attach! {}) (catch clojure.lang.ExceptionInfo error error))]
    (is (= :missing-ref (:tmux/reason (ex-data failure))))))

(deftest attach-accepts-unedited-session-map-and-refuses-edited-or-detached
  (let [calls (atom [])]
    (with-open [server (core-test/mock-server-with-graph calls)]
      (let [session (first (core/sessions! server))
            before @calls
            detached-err (try (control/attach! (data/data session))
                              nil
                              (catch clojure.lang.ExceptionInfo e e))
            edited-err (try (control/attach! (assoc session :session/name "tampered"))
                            nil
                            (catch clojure.lang.ExceptionInfo e e))]
        (is (= :missing-ref (:tmux/reason (ex-data detached-err))))
        (is (= :edited-observation (:tmux/reason (ex-data edited-err))))
        (is (= before @calls) "detached and edited session maps must fail before dispatch")
        ;; Unedited session map passes validation and reaches refresh!/control attachment
        (let [seen (atom nil)]
          (with-redefs [core/refresh! (fn [s] (reset! seen s) nil)]
            (let [err (try (control/attach! session)
                           nil
                           (catch clojure.lang.ExceptionInfo e e))]
              (is (identical? (:tmux/ref session) @seen))
              (is (= :tmux/not-found (:tmux/error (ex-data err)))))))))))

(deftest events-carry-bytes-or-text-by-encoding
  (with-open [^AutoCloseable raw (test-stream :bytes 4)
              ^AutoCloseable text (test-stream :utf-8 4)]
    (offer! raw "%1" "é")
    (offer! text "%1" "é")
    (let [event (control/next! raw Duration/ZERO)]
      (is (= :event (:stream/status event)))
      (is (= [-61 -87] (vec (:output/bytes event))))
      (is (= "%1" (:pane/id event)))
      (is (= 1 (:event/sequence event))))
    (is (= "é" (:output/text (control/next! text Duration/ZERO))))))

(deftest overflow-is-a-gap-ahead-of-the-events-that-remain
  (with-open [^AutoCloseable stream (test-stream :utf-8 1)]
    (offer! stream "%1" "a")
    (offer! stream "%1" "b")
    (offer! stream "%1" "c")
    (let [gap (control/next! stream Duration/ZERO)
          event (control/next! stream Duration/ZERO)]
      (is (= :gap (:stream/status gap)))
      (is (= 2 (:gap/events gap)))
      (is (= {:upstream/events 2 :upstream/bytes 2} (:loss gap)))
      (is (= "c" (:output/text event)))
      (is (= {:upstream/events 2 :upstream/bytes 2} (:loss event)))
      (is (= {:stream/status :timeout} (control/next! stream Duration/ZERO))))))

(deftest byte-bound-reports-the-exact-loss-before-the-retained-suffix
  (with-open [^AutoCloseable stream (test-stream :bytes 8 4)]
    (doseq [text ["aa" "bbb" "cccc" "12345" "z"]] (offer! stream "%1" text))
    (let [gap (control/next! stream Duration/ZERO)
          event (control/next! stream Duration/ZERO)]
      (is (= :gap (:stream/status gap)))
      (is (= 4 (:gap/events gap)))
      (is (= {:upstream/events 4 :upstream/bytes 14} (:loss gap)))
      (is (= [122] (vec (:output/bytes event))))
      (is (= (:loss gap) (:loss event)))
      (is (= {:stream/status :timeout} (control/next! stream Duration/ZERO))))))

(deftest text-is-decoded-after-this-subscribers-gap
  (with-open [^AutoCloseable stream (test-stream :utf-8 1)]
    (offer-bytes! stream "%1" [195])
    (is (= "" (:output/text (control/next! stream Duration/ZERO))))
    (offer-bytes! stream "%2" [33])
    (offer-bytes! stream "%1" [169 255])
    (let [gap (control/next! stream Duration/ZERO)
          event (control/next! stream Duration/ZERO)]
      (is (= :gap (:stream/status gap)))
      (is (= :gap (:decoder/reset gap)))
      (is (= 1 (:decoder/resets gap)))
      (is (= "\\xa9\\xff" (:output/text event)))
      (is (= 1 (:decoder/resets event))))))

(deftest decoder-eviction-is-visible-and-terminal-flush-is-published-once
  (with-open [^AutoCloseable stream (test-stream :utf-8 4)]
    (offer-bytes! stream "%1" [195])
    (is (= "" (:output/text (control/next! stream Duration/ZERO))))
    (offer-bytes! stream "%2" [195])
    (let [event (control/next! stream Duration/ZERO)]
      (is (= :capacity (:decoder/reset event)))
      (is (= 1 (:decoder/resets event))))
    (control/close! stream)
    (let [outcome (:stream/terminal (control/next! stream Duration/ZERO))]
      (is (= {"%2" "\\xc3"} (:trailing-text outcome)))
      (is (= 1 (:decoder/resets outcome)))
      (is (identical? outcome (control/terminal stream)))
      (is (identical? outcome (:stream/terminal (control/next! stream Duration/ZERO)))))))

(deftest timed-read-includes-waiting-for-another-reader
  (with-open [^libtmux.control.OutputStream stream (test-stream :bytes 2)]
    (let [^ReentrantLock lock (.-read-lock stream)
          finished (CountDownLatch. 1)
          outcome (atom nil)]
      (.lock lock)
      (let [worker (.start (Thread/ofVirtual)
                           ^Runnable #(try (reset! outcome (control/next! stream Duration/ZERO))
                                           (finally (.countDown finished))))]
        (try
          (is (.await finished 900 TimeUnit/MILLISECONDS))
          (finally (.unlock lock) (.join worker 900)))
        (is (= {:stream/status :timeout} @outcome))))))

(deftest closeable-stream-rejects-retriable-transaction-effects
  (with-open [^AutoCloseable stream (test-stream :bytes 2)]
    (is (= :rejected (try (dosync (.close stream)) :closed
                         (catch IllegalStateException _ :rejected))))
    (is (= {:stream/status :timeout} (control/next! stream Duration/ZERO)))))

(deftest client-termination-drains-buffer-and-preserves-original-cause
  (with-open [^AutoCloseable stream (test-stream :bytes 2)]
    (let [cause (java.io.IOException. "control lost")]
      (offer! stream "%1" "A")
      (offer! stream "%1" "B")
      (end! stream cause)
      (is (nil? (control/terminal stream)))
      (is (= [65 66] (mapv (fn [_] (first (:output/bytes (control/next! stream Duration/ZERO))))
                           (range 2))))
      (let [outcome (:stream/terminal (control/next! stream Duration/ZERO))]
        (is (= :unknown (:reason outcome)))
        (is (identical? cause (:cause outcome)))
        (is (identical? outcome (:stream/terminal (control/next! stream Duration/ZERO))))))))

(deftest intentional-close-discards-the-buffer-and-reports-closed
  (with-open [^AutoCloseable stream (test-stream :bytes 2)]
    (offer! stream "%1" "A")
    (control/close! stream)
    (let [outcome (:stream/terminal (control/next! stream Duration/ZERO))]
      (is (= :closed (:reason outcome)))
      (is (not (contains? outcome :cause))))))

(deftest competing-readers-deliver-each-event-once
  (with-open [^AutoCloseable stream (test-stream :utf-8 16)]
    (offer-bytes! stream "%2" [195])
    (is (= "" (:output/text (control/next! stream Duration/ZERO))))
    (doseq [octet (range 16)] (offer! stream "%1" (str (char (+ 65 octet)))))
    (end! stream (java.io.IOException. "done"))
    (let [ready (CountDownLatch. 2)
          release (CountDownLatch. 1)
          finished (CountDownLatch. 2)
          results (atom [])
          read-events (fn []
                        (.countDown ready)
                        (.await release)
                        (try
                          (loop []
                            (let [result (control/next! stream)]
                              (swap! results conj result)
                              (when (= :event (:stream/status result)) (recur))))
                          (finally (.countDown finished))))
          workers (mapv (fn [_] (.start (Thread/ofVirtual) ^Runnable read-events)) (range 2))]
      (try
        (is (.await ready 900 TimeUnit/MILLISECONDS))
        (.countDown release)
        (is (.await finished 900 TimeUnit/MILLISECONDS))
        (let [events (sort-by :event/sequence (filter #(= :event (:stream/status %)) @results))
              outcomes (map :stream/terminal (filter #(= :terminal (:stream/status %)) @results))]
          (is (= (range 2 18) (map :event/sequence events)))
          (is (= (map #(str (char %)) (range 65 81)) (map :output/text events)))
          (is (= 2 (count outcomes)))
          (is (= {"%2" "\\xc3"} (:trailing-text (first outcomes))))
          (is (every? #(identical? (control/terminal stream) %) outcomes)))
        (finally
          (.countDown release)
          (control/close! stream)
          (doseq [^Thread worker workers] (.join worker 900)))))))

(deftest termination-reason-mapping-is-exhaustive
  (doseq [^io.github.libtmux.control.EventSubscription$EndReason reason
          (io.github.libtmux.control.EventSubscription$EndReason/values)]
    (is (keyword? (case (.name reason)
                    "CLOSED" :closed "COMPLETED" :completed
                    "CONTROL_EXIT" :control-exit
                    "TRANSPORT_FAILURE" :transport-failure
                    "PROTOCOL_FAILURE" :protocol-failure
                    "UNKNOWN" :unknown))
        (str "unmapped EndReason: " reason))))

(deftest perform-classifies-server-errors-and-includes-effects
  (let [perform! #'control/perform!]
    (doseq [[op cause expected-error expected-dispatch expected-effects]
            [[:control/await-newer
              (io.github.libtmux.exception.ServerUnavailableException. "down")
              :tmux/server-unavailable :unknown :none]
             [:control/await-newer
              (io.github.libtmux.exception.ServerClosedException.
               "closed" io.github.libtmux.transport.DispatchOutcome/NOT_DISPATCHED)
              :tmux/closed :not-dispatched :none]
             [:control/send
              (io.github.libtmux.exception.CommandRejectedException.
               "rejected" "send-keys" 1 ["can't find pane: %1"])
              :tmux/not-found :unknown :possible]]]
      (let [err (try (perform! op #(throw cause))
                     nil
                     (catch clojure.lang.ExceptionInfo e e))
            data (ex-data err)]
        (is (= expected-error (:tmux/error data)))
        (is (= op (:tmux/operation data)))
        (is (= expected-dispatch (:tmux/dispatch data)))
        (is (= expected-effects (:tmux/effects data)))))))

(deftest event-stream-delivers-maps-gaps-timeouts-and-terminal
  (with-open [^libtmux.control.EventStream stream (test-event-stream 2)]
    (is (= {:stream/status :timeout} (control/next! stream Duration/ZERO)))
    (offer-event! stream (ControlEvent. "window-renamed" ["@1" "first"] (Optional/empty)))
    (offer-event! stream (ControlEvent. "window-renamed" ["@2" "second"] (Optional/empty)))
    (offer-event! stream (ControlEvent. "sessions-changed" [] (Optional/empty)))
    (let [gap (control/next! stream Duration/ZERO)]
      (is (= :gap (:stream/status gap)))
      (is (= 1 (:gap/events gap)))
      (is (= 1 (get-in gap [:loss :upstream/events]))))
    (let [first-ev (control/next! stream Duration/ZERO)
          second-ev (control/next! stream Duration/ZERO)]
      (is (= :event (:stream/status first-ev)))
      (is (= 1 (:event/sequence first-ev)))
      (is (= :window-renamed (get-in first-ev [:event :event/type])))
      (is (= "@2" (get-in first-ev [:event :window/id])))
      (is (= "second" (get-in first-ev [:event :window/name])))
      (is (= :sessions-changed (get-in second-ev [:event :event/type]))))
    (let [cause (IOException. "control dropped")]
      (end! stream cause)
      (let [ended (control/next! stream Duration/ZERO)]
        (is (= :terminal (:stream/status ended)))
        (is (identical? cause (get-in ended [:stream/terminal :cause])))
        (is (identical? (:stream/terminal ended) (control/terminal stream)))))))

(deftest event-stream-close-remains-available-during-cancellation
  (with-open [^libtmux.control.EventStream stream (test-event-stream 4)]
    (let [result (binding [core/*execution-check* (fn [_] (throw (ex-info "cancelled" {:tmux/error :cancelled})))]
                   (control/close! stream)
                   :closed)]
      (is (= :closed result))
      (is (.isClosed ^EventSubscription (.-subscription stream))))))

(deftest subscribe-events-and-terminal-validate-arguments
  (doseq [action [#(control/subscribe-events! nil)
                  #(control/terminal :not-a-stream)]]
    (let [failure (try (action) nil (catch clojure.lang.ExceptionInfo e e))]
      (is (= :tmux/validation (:tmux/error (ex-data failure))))
      (is (= :not-dispatched (:tmux/dispatch (ex-data failure)))))))
