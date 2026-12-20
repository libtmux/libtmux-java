(ns libtmux.async
  "Bounded owned workers from [[runtime!]] and cancellable [[submit!]] tasks.
  [[completion-stage]] and [[then!]] expose Java interop with explicit scheduling."
  (:require [libtmux.core :as core])
  (:import [java.lang AutoCloseable]
           [java.time Duration]
           [java.util.concurrent ArrayBlockingQueue Callable CompletableFuture CountDownLatch Executor ExecutorService
            Executors Future FutureTask RejectedExecutionException ScheduledExecutorService ScheduledFuture Semaphore ThreadFactory
            ScheduledThreadPoolExecutor ThreadPoolExecutor ThreadPoolExecutor$AbortPolicy TimeUnit]))

(declare cancel! close-runtime!)

(set! *warn-on-reflection* true)

(deftype ^:private Task [state started worker deadline stage kind runtime cancellation permits publication-permit]
  clojure.lang.IDeref
  (deref [_]
    (try (.get ^CompletableFuture stage)
         (catch java.util.concurrent.ExecutionException failure (throw (.getCause failure)))))
  clojure.lang.IBlockingDeref
  (deref [_ timeout-ms timeout-value]
    (try (.get ^CompletableFuture stage timeout-ms TimeUnit/MILLISECONDS)
         (catch java.util.concurrent.TimeoutException _ timeout-value)
         (catch java.util.concurrent.ExecutionException failure (throw (.getCause failure)))))
  clojure.lang.IPending
  (isRealized [_] (.isDone ^CompletableFuture stage)))

(alter-meta! #'->Task assoc :private true)

(deftype ^:private AsyncRuntime [^ExecutorService ordinary ^ExecutorService waits
                       ^ExecutorService callbacks ^ExecutorService completions
                       ^ScheduledExecutorService deadlines
                       ^Semaphore admission ^Semaphore wait-admission ^Semaphore callback-admission
                       ^Semaphore publication-admission
                       tasks callback-stages lifecycle-lock
                       closed ^Duration close-timeout]
  AutoCloseable
  (close [this] (close-runtime! this)))

(alter-meta! #'->AsyncRuntime assoc :private true)

(defn- virtual-factory [prefix]
  (.factory (.name (Thread/ofVirtual) (str prefix "-") 0)))

(defn- executor [workers queue-limit prefix]
  (ThreadPoolExecutor. workers workers 0 TimeUnit/MILLISECONDS
                       (ArrayBlockingQueue. queue-limit)
                       ^ThreadFactory (virtual-factory prefix)
                       (ThreadPoolExecutor$AbortPolicy.)))

(defn- completion-executor []
  (Executors/newThreadPerTaskExecutor (virtual-factory "libtmux-complete")))

(defn- deadline-executor []
  (doto (ScheduledThreadPoolExecutor. 1 ^ThreadFactory (virtual-factory "libtmux-deadline"))
    (.setRemoveOnCancelPolicy true)))

(defn- execute! [^ExecutorService executor ^Runnable task]
  (.execute executor task))

(defn- duration->nanos ^long [^Duration duration]
  (try (.toNanos duration)
       (catch ArithmeticException _ Long/MAX_VALUE)))

(defn- busy! [kind]
  (throw (ex-info "async admission capacity is full"
                  {:tmux/error :tmux/busy
                   :tmux/operation :async/submit
                   :tmux/phase :admission
                   :tmux/dispatch :not-dispatched
                   :tmux/effects :none
                   :kind kind})))

(defn runtime!
  "Creates a closeable runtime owning bounded work, wait and callback lanes.
  Options are `:max-running` (default 4, minimum 2), `:queue-limit` (default 64,
  positive), and `:close-timeout` (positive `java.time.Duration`, default 900ms).
  One running slot is reserved for waits so ordinary work can release them.
  Closing cancels owned work and waits within the close budget; it never closes
  borrowed servers. Submit with [[submit!]]; [[close-runtime!]] documents
  incomplete cleanup."
  (^java.lang.AutoCloseable [] (runtime! {}))
  (^java.lang.AutoCloseable [options]
   (when-not (map? options)
     (throw (IllegalArgumentException. "runtime options must be a map")))
   (let [allowed #{:max-running :queue-limit :close-timeout}
         unknown (seq (remove allowed (keys options)))
         {:keys [max-running queue-limit close-timeout]
          :or {max-running 4 queue-limit 64 close-timeout (Duration/ofMillis 900)}} options]
     (io!
      (when unknown (throw (IllegalArgumentException. "unknown runtime options")))
      (when-not (and (integer? max-running) (<= 2 max-running Integer/MAX_VALUE))
        (throw (IllegalArgumentException. "max-running must be at least 2")))
      (when-not (and (integer? queue-limit) (<= 1 queue-limit Integer/MAX_VALUE))
        (throw (IllegalArgumentException. "queue-limit must be positive")))
      (when (> (+ (long max-running) (long queue-limit)) Integer/MAX_VALUE)
        (throw (IllegalArgumentException. "max-running plus queue-limit must fit in int")))
      (when-not (core/positive-duration? close-timeout)
        (throw (IllegalArgumentException. "close-timeout must be a positive Duration")))
      (AsyncRuntime. (executor (dec max-running) queue-limit "libtmux-work")
                     (executor 1 queue-limit "libtmux-wait")
                     (executor 1 queue-limit "libtmux-callback")
                     (completion-executor)
                     (deadline-executor)
                     (Semaphore. (+ max-running queue-limit))
                     (Semaphore. (dec (+ max-running queue-limit)))
                     (Semaphore. (inc queue-limit))
                     (Semaphore. (+ max-running queue-limit))
                     (atom #{}) (atom #{}) (Object.) (atom false) close-timeout)))))

(defn task-kind
  "Returns the declared `:ordinary` or `:wait` lane without waiting for the task.
  Declared by [[submit!]]; [[task-state]] reports execution and cleanup progress."
  [^Task task] (.-kind task))
(defn task-state
  "Reads task progress: `:queued`, `:running`, `:cancelling`, `:cleanup-pending`,
  or `:terminal`. A cancellation request is not proof cleanup has finished.
  [[cancel!]] requests interruption; [[completion-stage]] settles after cleanup."
  [^Task task] @(.-state task))
(defn completion-stage
  "Returns a read-only CompletionStage completed after worker cleanup.
  Completing or cancelling a derived CompletableFuture does not control the
  task; use [[cancel!]]. Caller-attached callbacks follow Java stage scheduling.
  [[then!]] schedules bounded continuations; [[task-state]] exposes pending cleanup."
  [^Task task] (.minimalCompletionStage ^CompletableFuture (.-stage task)))

(defn- failure [reason certainty]
  (ex-info (if (= reason :tmux/timeout) "task deadline expired" "task cancelled")
           {:tmux/error reason :tmux/operation :async-task :tmux/phase :execution
            :tmux/dispatch certainty
            :tmux/effects (if (= certainty :not-dispatched) :none :possible)}))

(defn- reconcile-failure [cancellation thrown]
  (cond
    (nil? cancellation) thrown
    (or (nil? thrown) (identical? cancellation thrown)) cancellation
    :else
    ;; Cancellation remains the terminal classification and certainty, while
    ;; structured partial-effect evidence and the original cause stay reachable.
    (ex-info (.getMessage ^Throwable cancellation)
             (merge (ex-data thrown) (ex-data cancellation))
             thrown)))

(defn- finish! [^Task task throwable value]
  (locking task
    (let [state (.-state task)
          ^AsyncRuntime runtime (.-runtime task)
          throwable (reconcile-failure @(.-cancellation task) throwable)]
      (when-not (= :terminal @state)
        (reset! state :cleanup-pending)
        (when-let [^ScheduledFuture timer @(.-deadline task)] (.cancel timer false))
        (let [ready (CountDownLatch. 1)
              lock (.-lifecycle-lock runtime)]
         (locking lock
          ;; The publisher cannot be shut down while this task remains in the
          ;; registry. Acceptance therefore precedes the final registry drop.
          (.execute ^ExecutorService (.-completions runtime)
                    ^Runnable #(do (.await ready)
                                   (try
                                     (if throwable
                                       (.completeExceptionally ^CompletableFuture (.-stage task) throwable)
                                       (.complete ^CompletableFuture (.-stage task) value))
                                     (finally
                                       (.release ^Semaphore (.-publication-permit task))))))
          (swap! (.-tasks runtime) disj task)
          (doseq [^Semaphore permit (.-permits task)] (.release permit))
          (reset! state :terminal)
          (.countDown ready)))))))

(defn- interrupt! [^Task task]
  (when-let [^Future future @(.-worker task)]
    (let [^ThreadPoolExecutor pool (if (= :wait (.-kind task))
                                      (.-waits ^AsyncRuntime (.-runtime task))
                                      (.-ordinary ^AsyncRuntime (.-runtime task)))]
      (.cancel future true)
      (.remove pool ^Runnable future))))

(defn- request-cancel! [^Task task reason]
  (let [accepted (locking task
                   (let [state (.-state task)]
                     (when (#{:queued :running} @state)
                       (let [problem (failure reason (if (= :queued @state)
                                                       :not-dispatched :unknown))]
                         (reset! (.-cancellation task) problem)
                         (reset! state :cancelling)
                         problem))))]
    (if accepted
      (do (interrupt! task) true)
      false)))

(defn- reject! [^Task task]
  (let [problem (failure :tmux/busy :not-dispatched)
        cancellable? (locking task
                       (when (= :queued @(.-state task))
                         (reset! (.-cancellation task) problem)
                         (reset! (.-state task) :cancelling))
                       (= :cancelling @(.-state task)))]
    (when cancellable?
      ;; This FutureTask was never accepted by an executor. Cancellation calls
      ;; done synchronously, which is the task's single finalization owner.
      (.cancel ^Future @(.-worker task) false))))

(defn cancel!
  "Requests cancellation. The first accepted cancellation reason wins.
  [[task-state]] distinguishes cancelling from terminal; dereference only settles after cleanup."
  [task]
  (when-not (instance? Task task)
    (throw (IllegalArgumentException. "cancel! requires a task")))
  (io! (request-cancel! task :tmux/cancelled)))

(defn submit!
  "Submits a zero-argument function with the caller's dynamic bindings.
  Options are `:kind` (`:ordinary` by default, or `:wait`) and a positive
  `:timeout` `java.time.Duration` deadline including queue time. Always returns
  a dereferenceable Task on success, or throws `ex-info` with `:tmux/error`
  `:tmux/busy` when admission is full. Timed deref does not cancel a task;
  [[cancel!]] or its deadline interrupts owned work. Effects that wait require
  `:wait`. Exceptions retain dispatch certainty and partial results.
  Task admission returns when the worker finishes cleanup; publication admission
  remains held until synchronous `CompletionStage` callbacks finish."
  ([runtime thunk] (submit! runtime {} thunk))
  ([^AsyncRuntime runtime options thunk]
   (when-not (and (instance? AsyncRuntime runtime) (map? options) (ifn? thunk))
     (throw (IllegalArgumentException. "submit! requires a runtime, option map, and function")))
   (let [allowed #{:kind :timeout}
         unknown (seq (remove allowed (keys options)))
         {:keys [kind timeout] :or {kind :ordinary}} options]
     (io!
      (when unknown (throw (IllegalArgumentException. "unknown submit options")))
      (when @(.-closed runtime) (throw (IllegalStateException. "runtime is closed")))
      (when-not (#{:ordinary :wait} kind)
        (throw (IllegalArgumentException. "task kind must be :ordinary or :wait")))
      (when-not (or (nil? timeout) (core/positive-duration? timeout))
        (throw (IllegalArgumentException. "timeout must be a positive Duration")))
      (let [global (.-admission runtime)
            wait-permit (when (= :wait kind) (.-wait-admission runtime))
            publication-permit (.-publication-admission runtime)
            acquired-global? (.tryAcquire ^Semaphore global)
            acquired-wait? (or (nil? wait-permit) (.tryAcquire ^Semaphore wait-permit))
            acquired-publication? (and acquired-global? acquired-wait?
                                       (.tryAcquire ^Semaphore publication-permit))]
      (if-not (and acquired-global? acquired-wait? acquired-publication?)
        (do (when acquired-global? (.release ^Semaphore global))
            (when (and wait-permit acquired-wait?) (.release ^Semaphore wait-permit))
            (when acquired-publication? (.release ^Semaphore publication-permit))
            (busy! kind))
        (let [state (atom :queued) started (atom false) worker (atom nil) deadline (atom nil) stage (CompletableFuture.)
              cancellation (atom nil)
              task (Task. state started worker deadline stage kind runtime cancellation
                          (cond-> [global] wait-permit (conj wait-permit)) publication-permit)
              bindings (get-thread-bindings)
              pool (if (= :wait kind) (.-waits runtime) (.-ordinary runtime))
              check (fn [{operation-kind :kind}]
                      (when-let [problem @cancellation] (throw problem))
                      (when (and (= operation-kind :wait) (not= kind :wait))
                        (throw (ex-info "wait operation requires a :wait task"
                                        {:tmux/error :tmux/invalid-task-kind
                                         :tmux/operation :async-task
                                         :tmux/phase :validation
                                         :tmux/dispatch :not-dispatched
                                         :tmux/effects :none}))))
              ^Callable call (fn []
                               (let [run? (locking task
                                            (when (= :queued @state)
                                              (reset! started true)
                                              (reset! state :running)
                                              true))]
                                 (if run?
                                   (try
                                     (let [value (with-bindings (assoc bindings
                                                                       #'core/*execution-check* check)
                                                   (thunk))]
                                       (finish! task @cancellation value))
                                     (catch Throwable thrown
                                       (finish! task thrown nil)))
                                   (finish! task @cancellation nil)))
                               nil)
              future (proxy [FutureTask] [call]
                       (done []
                         ;; FutureTask invokes done even when cancellation wins
                         ;; after dequeue but before Callable.call.
                         (when (and (not @started) @cancellation)
                           (finish! task @cancellation nil))))
              rejected? (atom false)
              lock (.-lifecycle-lock runtime)]
          (locking lock
            (if @(.-closed runtime)
              (do
                (doseq [^Semaphore permit (.-permits task)] (.release permit))
                (.release ^Semaphore (.-publication-permit task))
                (throw (IllegalStateException. "runtime is closed")))
              (do
                ;; Publish the Future before registering the task or arming the deadline so
                ;; a concurrent cancel!/close-runtime! or immediate deadline can always interrupt it.
                (reset! worker future)
                (swap! (.-tasks runtime) conj task)
                (when timeout
                  (reset! deadline
                          (.schedule ^ScheduledExecutorService (.-deadlines runtime)
                                     ^Runnable #(request-cancel! task :tmux/timeout)
                                     (duration->nanos timeout) TimeUnit/NANOSECONDS)))
                (try
                  (execute! pool future)
                  (catch RejectedExecutionException _
                    (reset! rejected? true))))))
          (if @rejected?
            (do (reject! task) (busy! kind))
            task))))))))

(defn then!
  "Returns a read-only CompletionStage applying `f` after successful task cleanup.
  Runs on the runtime's bounded callback lane with the caller's dynamic
  bindings. Full callback admission throws `ex-info` with `:tmux/error` `:tmux/busy`.
  Closing the runtime cancels queued callbacks and interrupts active ones.
  After [[close-runtime!]], callbacks cannot issue later tmux calls.
  [[completion-stage]] exposes ordinary Java stage scheduling instead."
  [^AsyncRuntime runtime ^Task task f]
  (when-not (and (instance? AsyncRuntime runtime) (instance? Task task) (ifn? f))
    (throw (IllegalArgumentException. "then! requires a runtime, task, and function")))
  (io!
   (let [lock (.-lifecycle-lock runtime)]
     (locking lock
       (when @(.-closed runtime) (throw (IllegalStateException. "runtime is closed")))
       (when-not (.tryAcquire ^Semaphore (.-callback-admission runtime))
         (throw (ex-info "callback capacity is full"
                         {:tmux/error :tmux/busy :tmux/operation :async/then
                          :tmux/phase :admission :tmux/dispatch :not-dispatched
                          :tmux/effects :none})))
       (try
         (let [bindings (get-thread-bindings)
               parent-check (get bindings #'core/*execution-check*)
               check (fn [request]
                       (when @(.-closed runtime) (throw (failure :tmux/cancelled :unknown)))
                       (when (and request parent-check) (parent-check request)))
               stage (.thenApplyAsync ^CompletableFuture (.-stage task)
                                      (fn [value]
                                        (with-bindings (assoc bindings #'core/*execution-check* check)
                                          (check nil)
                                          (f value)))
                                      ^Executor (.-callbacks runtime))]
           (swap! (.-callback-stages runtime) conj stage)
           (.whenComplete ^CompletableFuture stage
                          (fn [_ _]
                            (swap! (.-callback-stages runtime) disj stage)
                            (.release ^Semaphore (.-callback-admission runtime))))
           (.minimalCompletionStage ^CompletableFuture stage))
         (catch Throwable failure
           (.release ^Semaphore (.-callback-admission runtime))
           (throw failure)))))))

(defn- shutdown-completion-if-idle! [^AsyncRuntime runtime]
  (let [lock (.-lifecycle-lock runtime)]
    (locking lock
      (when (and (empty? @(.-tasks runtime))
                 (empty? @(.-callback-stages runtime)))
        (.shutdown ^ExecutorService (.-completions runtime))))))

(defn close-runtime!
  "Cancels owned tasks and callbacks and shuts down the runtime's executors.
  Waits within `:close-timeout`. Interruption-resistant work can outlive that
  budget; it cannot be forcibly stopped. Pending cleanup throws `ex-info` with
  `:tmux/error` `:tmux/cleanup-pending`. Safe to call again; returns `nil` after cleanup.
  [[task-state]] keeps incomplete cleanup observable; [[cancel!]] targets one task."
  [^AsyncRuntime runtime]
  (when-not (instance? AsyncRuntime runtime)
    (throw (IllegalArgumentException. "close-runtime! requires a runtime")))
  (io!
   (let [budget (duration->nanos (.-close-timeout runtime))
         started (System/nanoTime)
         remaining-ms #(max 0 (.toMillis TimeUnit/NANOSECONDS
                                         (max 0 (- budget (max 0 (- (System/nanoTime) started))))))
         workers [(.-ordinary runtime) (.-waits runtime)
                  (.-callbacks runtime) (.-deadlines runtime)]
         ^ExecutorService completion (.-completions runtime)
         lock (.-lifecycle-lock runtime)
         first-close? (locking lock
                        (compare-and-set! (.-closed runtime) false true))]
     ;; Never hold the runtime lock while cancellation can finalize a task back
     ;; into the registry.
     (doseq [task @(.-tasks runtime)] (cancel! task))
     (when first-close?
       (let [stages (locking lock
                      @(.-callback-stages runtime))
             cancelled (CountDownLatch. (count stages))]
         (doseq [^CompletableFuture stage stages]
           (.execute completion
                     ^Runnable #(try
                                  (.completeExceptionally stage (failure :tmux/cancelled :unknown))
                                  (finally (.countDown cancelled)))))
         (doseq [^ExecutorService executor workers] (.shutdownNow executor))
         (.await cancelled (remaining-ms) TimeUnit/MILLISECONDS)))
     (doseq [^ExecutorService executor workers]
       (.awaitTermination executor (remaining-ms) TimeUnit/MILLISECONDS))
     (shutdown-completion-if-idle! runtime)
     (when (.isShutdown completion)
       (.awaitTermination completion (remaining-ms) TimeUnit/MILLISECONDS))
     (when (or (seq @(.-tasks runtime))
               (seq @(.-callback-stages runtime))
               (some #(not (.isTerminated ^ExecutorService %)) workers)
               (not (.isTerminated completion)))
       (throw (ex-info "runtime cleanup is still pending"
                       {:tmux/error :tmux/cleanup-pending
                        :tmux/operation :close-runtime
                        :tmux/phase :cleanup
                        :tmux/dispatch :unknown
                        :tmux/effects :possible
                        :tasks (count @(.-tasks runtime))
                        :callbacks (count @(.-callback-stages runtime))}))))
   nil))
