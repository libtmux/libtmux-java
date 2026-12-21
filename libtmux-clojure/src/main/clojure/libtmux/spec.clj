(ns libtmux.spec
  "Optional zero-dependency `clojure.spec.alpha` specs for `libtmux-clojure` data,
  option maps, error summaries, diffs, and stream deliveries.
  Require explicitly in dev or test to validate shapes or instrument calls with
  [[instrument]]."
  (:require [clojure.spec.alpha :as s]
            [clojure.spec.test.alpha :as st]
            [libtmux.async :as async]
            [libtmux.control :as control]
            [libtmux.core :as core]
            [libtmux.data :as data])
  (:import [java.nio.file Path]
           [java.time Duration]))

(set! *warn-on-reflection* true)

(s/def :tmux/no-nul (s/and string? #(neg? (.indexOf ^String % (int 0)))))
(s/def :tmux/path (s/or :string :tmux/no-nul :path #(instance? Path %)))
(s/def :tmux/positive-int (s/and integer? #(<= 1 % Integer/MAX_VALUE)))
(s/def :tmux/nonnegative-int (s/and integer? #(<= 0 % Integer/MAX_VALUE)))
(s/def :tmux/positive-long (s/and integer? #(<= 1 % Long/MAX_VALUE)))
(s/def :tmux/positive-duration (s/and #(instance? Duration %)
                                      #(not (.isNegative ^Duration %))
                                      #(not (.isZero ^Duration %))))
(s/def :tmux/nonnegative-duration (s/and #(instance? Duration %)
                                         #(not (.isNegative ^Duration %))))
(s/def :tmux/argv (s/and vector? seq (s/coll-of :tmux/no-nul :kind vector?)))
(s/def :tmux/env-key (s/and :tmux/no-nul seq #(neg? (.indexOf ^String % (int \=)))))
(s/def :tmux/environment (s/map-of :tmux/env-key :tmux/no-nul))

(s/def :tmux/realm string?)
(s/def :tmux/server string?)
(s/def :tmux/pid (s/nilable integer?))
(s/def :tmux/server-start-time (s/nilable integer?))
(s/def :tmux/kind #{:server :session :window :pane :client})
(s/def :tmux/id string?)
(s/def :tmux/identity
  (s/keys :req [:tmux/realm :tmux/server :tmux/pid]
          :opt [:tmux/kind :tmux/id]))

(s/def :session/id string?)
(s/def :session/name string?)
(s/def :session/attached? boolean?)
(s/def :window/id string?)
(s/def :window/index integer?)
(s/def :window/name string?)
(s/def :window/active? boolean?)
(s/def :window/width integer?)
(s/def :window/height integer?)
(s/def :window/layout string?)
(s/def :pane/id string?)
(s/def :pane/index integer?)
(s/def :pane/active? boolean?)
(s/def :pane/current-command string?)
(s/def :pane/floating? (s/nilable boolean?))
(s/def :pane/width integer?)
(s/def :pane/height integer?)
(s/def :pane/left integer?)
(s/def :pane/top integer?)
(s/def :pane/title string?)
(s/def :pane/current-path string?)
(s/def :pane/pid (s/nilable integer?))
(s/def :pane/edges map?)
(s/def :client/name string?)

(s/def :tmux/link (s/keys :req [:session/id :window/id :window/index]))
(s/def :tmux/pane
  (s/keys :req [:tmux/link :pane/id :pane/index :pane/active?
                :pane/current-command :pane/floating?
                :pane/width :pane/height :pane/left :pane/top
                :pane/title :pane/current-path :pane/pid :pane/edges]))
(s/def :window/linked? boolean?)
(s/def :window/panes (s/coll-of :tmux/pane :kind vector?))
(s/def :tmux/window
  (s/keys :req [:tmux/link :window/id :window/index :window/name :window/active?
                :window/linked? :window/width :window/height :window/layout
                :window/panes]))
(s/def :session/windows (s/coll-of :tmux/window :kind vector?))
(s/def :tmux/session
  (s/keys :req [:session/id :session/name :session/attached? :session/windows]))
(s/def :client/session (s/nilable :tmux/session))
(s/def :client/active-window (s/nilable :tmux/window))
(s/def :client/active-pane (s/nilable :tmux/pane))
(s/def :tmux/client
  (s/keys :req [:client/name :client/session
                :client/active-window :client/active-pane]))

(s/def :tmux/error keyword?)
(s/def :tmux/operation keyword?)
(s/def :tmux/phase keyword?)
(s/def :tmux/dispatch keyword?)
(s/def :tmux/effects keyword?)
(s/def :tmux/reason keyword?)
(s/def :tmux/option keyword?)
(s/def :tmux/error-summary
  (s/keys :opt [:tmux/error :tmux/operation :tmux/phase :tmux/dispatch
                :tmux/effects :tmux/reason :tmux/option]))

(s/def :change/kind #{:server-replaced :session :window :link :pane :client})
(s/def :change/key any?)
(s/def :change/before any?)
(s/def :change/after any?)
(s/def :tmux/diff-entry
  (s/keys :req [:change/kind :change/key :change/before :change/after]))
(s/def :tmux/diff (s/coll-of :tmux/diff-entry :kind vector?))

(defn- closed-keys? [allowed]
  (fn [m] (and (map? m) (every? allowed (keys m)))))

(s/def :open/socket-path :tmux/path)
(s/def :open/socket-name string?)
(s/def :open/binary string?)
(s/def :open/config-file :tmux/path)
(s/def :open/timeout :tmux/positive-duration)
(s/def :tmux/open-options
  (s/and (closed-keys? #{:socket-path :socket-name :binary :config-file :timeout})
         (s/keys :opt-un [:open/socket-path :open/socket-name :open/binary
                          :open/config-file :open/timeout])
         #(= 1 (count (filter (fn [k] (contains? % k)) [:socket-path :socket-name])))))

(s/def :spec/name string?)
(s/def :spec/window-name string?)
(s/def :spec/command :tmux/argv)
(s/def :spec/directory :tmux/path)
(s/def :spec/environment :tmux/environment)
(s/def :spec/index :tmux/nonnegative-int)
(s/def :spec/detached? boolean?)
(s/def :spec/direction #{:below :above :right :left})
(s/def :spec/cells :tmux/positive-int)
(s/def :spec/percent (s/and integer? #(<= 1 % 100)))
(s/def :spec/empty? boolean?)
(s/def :spec/full-window? boolean?)
(s/def :spec/zoomed? boolean?)

(s/def :tmux/new-session-options
  (s/and (closed-keys? #{:name :window-name :command :directory :environment})
         (s/keys :opt-un [:spec/name :spec/window-name :spec/command
                          :spec/directory :spec/environment])))
(s/def :tmux/new-window-options
  (s/and (closed-keys? #{:name :command :directory :environment :index :detached?})
         (s/keys :opt-un [:spec/name :spec/command :spec/directory
                          :spec/environment :spec/index :spec/detached?])))
(s/def :tmux/split-pane-options
  (s/and (closed-keys? #{:command :directory :environment :direction :cells
                         :percent :detached? :empty? :full-window? :zoomed?})
         (s/keys :opt-un [:spec/command :spec/directory :spec/environment
                          :spec/direction :spec/cells :spec/percent
                          :spec/detached? :spec/empty? :spec/full-window? :spec/zoomed?])
         #(not (and (:cells %) (:percent %)))
         #(not (and (:empty? %) (:command %)))))

(s/def :capture/line
  (s/or :history #{:history}
        :index (s/and integer? #(<= Integer/MIN_VALUE % Integer/MAX_VALUE))))
(s/def :capture/from :capture/line)
(s/def :capture/to :capture/line)
(s/def :capture/join-wrapped? boolean?)
(s/def :capture/escape-sequences? boolean?)
(s/def :capture/escape-non-printable? boolean?)
(s/def :capture/preserve-trailing-space? boolean?)
(s/def :capture/trim-trailing-space? boolean?)
(s/def :capture/alternate-screen? boolean?)
(s/def :capture/mode-screen? boolean?)
(s/def :capture/pending-only? boolean?)
(s/def :capture/hyperlinks? boolean?)
(s/def :capture/line-numbers? boolean?)
(s/def :tmux/capture-options
  (s/and (closed-keys? #{:from :to :join-wrapped? :escape-sequences?
                         :escape-non-printable? :preserve-trailing-space?
                         :trim-trailing-space? :alternate-screen?
                         :mode-screen? :pending-only? :hyperlinks?
                         :line-numbers?})
         (s/keys :opt-un [:capture/from :capture/to :capture/join-wrapped?
                          :capture/escape-sequences? :capture/escape-non-printable?
                          :capture/preserve-trailing-space? :capture/trim-trailing-space?
                          :capture/alternate-screen? :capture/mode-screen?
                          :capture/pending-only? :capture/hyperlinks?
                          :capture/line-numbers?])))

(s/def :run/timeout :tmux/positive-duration)
(s/def :tmux/run-in-pane-options
  (s/and (closed-keys? #{:timeout})
         (s/keys :opt-un [:run/timeout])))

(s/def :watch/attach-timeout :tmux/positive-duration)
(s/def :watch/refresh-every :tmux/nonnegative-duration)
(s/def :tmux/watch-options
  (s/and (closed-keys? #{:attach-timeout :refresh-every})
         (s/keys :opt-un [:watch/attach-timeout :watch/refresh-every])))

(s/def :subscribe/encoding #{:bytes :utf-8})
(s/def :subscribe/capacity :tmux/positive-int)
(s/def :subscribe/max-bytes :tmux/positive-long)
(s/def :subscribe/decoder-capacity :tmux/positive-int)
(s/def :tmux/subscribe-options
  (s/and (closed-keys? #{:encoding :capacity :max-bytes :decoder-capacity})
         (s/keys :opt-un [:subscribe/encoding :subscribe/capacity
                          :subscribe/max-bytes :subscribe/decoder-capacity])))

(s/def :stream/status #{:event :gap :timeout :terminal})
(s/def :stream/terminal map?)
(s/def :event/sequence integer?)
(s/def :gap/events integer?)
(s/def :output/text string?)
(s/def :output/bytes bytes?)
(s/def :decoder/reset #{:gap :capacity})
(s/def :decoder/resets integer?)
(s/def :event/type keyword?)
(s/def :event/kind string?)
(s/def :event/fields (s/coll-of string? :kind vector?))
(s/def :event/value (s/nilable string?))
(s/def :stream/event
  (s/keys :req [:event/type :event/kind :event/fields :event/value]))
(s/def :stream/loss map?)
(s/def :stream/epoch integer?)
(s/def :stream/snapshot map?)
(s/def :stream/skipped-epochs integer?)
(s/def :stream/delivery
  (s/or :event (s/and (s/keys :req [:stream/status]
                              :opt [:event/sequence :pane/id :tmux/identity
                                    :output/text :output/bytes :decoder/reset :decoder/resets]
                              :opt-un [:stream/event :stream/loss :stream/epoch
                                       :stream/snapshot :stream/skipped-epochs])
                      #(= :event (:stream/status %)))
        :gap (s/and (s/keys :req [:stream/status]
                            :opt [:gap/events :decoder/reset :decoder/resets]
                            :opt-un [:stream/loss])
                    #(= :gap (:stream/status %)))
        :timeout (s/and (s/keys :req [:stream/status])
                        #(= :timeout (:stream/status %)))
        :terminal (s/and (s/keys :req [:stream/status :stream/terminal])
                         #(= :terminal (:stream/status %)))))

(s/def :run/outcome #{:finished :timed-out :server-gone})
(s/def :run/exit-status (s/nilable integer?))
(s/def :run/output (s/coll-of string? :kind vector?))
(s/def :run/exact? boolean?)
(s/def :run/succeeded? boolean?)
(s/def :tmux/run-result
  (s/keys :req [:run/outcome :run/exit-status :run/output :run/exact? :run/succeeded?]))

(s/def :tmux/subscribe-events-options
  (s/and (closed-keys? #{:capacity})
         (s/keys :opt-un [:subscribe/capacity])))

(s/def :async/max-running (s/and integer? #(<= 2 % Integer/MAX_VALUE)))
(s/def :async/queue-limit :tmux/positive-int)
(s/def :async/close-timeout :tmux/positive-duration)
(s/def :tmux/runtime-options
  (s/and (closed-keys? #{:max-running :queue-limit :close-timeout})
         (s/keys :opt-un [:async/max-running :async/queue-limit :async/close-timeout])
         #(<= (+ (long (get % :max-running 4))
                 (long (get % :queue-limit 64)))
              Integer/MAX_VALUE)))

(s/def :submit/kind #{:ordinary :wait})
(s/def :submit/timeout :tmux/positive-duration)
(s/def :tmux/submit-options
  (s/and (closed-keys? #{:kind :timeout})
         (s/keys :opt-un [:submit/kind :submit/timeout])))

(s/fdef core/open!
  :args (s/cat :options :tmux/open-options))

(s/fdef core/new-session!
  :args (s/cat :server any? :options (s/? :tmux/new-session-options)))

(s/fdef core/new-window!
  :args (s/cat :session any? :options (s/? :tmux/new-window-options)))

(s/fdef core/split-pane!
  :args (s/cat :pane any? :options (s/? :tmux/split-pane-options)))

(s/fdef core/rename!
  :args (s/cat :target any? :name :tmux/no-nul))

(s/fdef core/resize!
  :args (s/alt :absolute (s/cat :target any? :width :tmux/positive-int :height :tmux/positive-int)
               :relative (s/cat :pane any? :direction #{:up :down :left :right}
                                :cells :tmux/positive-int)))

(s/fdef core/capture!
  :args (s/cat :pane any? :options (s/? :tmux/capture-options))
  :ret (s/coll-of string? :kind vector?))

(s/fdef core/run-in-pane!
  :args (s/cat :pane any? :command :tmux/no-nul :options (s/? :tmux/run-in-pane-options))
  :ret :tmux/run-result)

(s/fdef async/runtime!
  :args (s/cat :options (s/? :tmux/runtime-options)))

(s/fdef async/submit!
  :args (s/alt :default (s/cat :runtime any? :thunk ifn?)
               :with-opts (s/cat :runtime any? :options :tmux/submit-options :thunk ifn?)))

(s/fdef control/watch!
  :args (s/cat :session any? :options (s/? :tmux/watch-options)))

(s/fdef control/subscribe!
  :args (s/cat :connection any? :options (s/? :tmux/subscribe-options)))

(s/fdef control/subscribe-events!
  :args (s/cat :connection any? :options (s/? :tmux/subscribe-events-options)))

(s/fdef data/from-control-event
  :args (s/cat :event any?)
  :ret map?)

(s/fdef data/diff
  :args (s/cat :before map? :after map?)
  :ret :tmux/diff)

(s/fdef data/one-or-none
  :args (s/cat :values (s/nilable seqable?))
  :ret any?)

(s/fdef data/exactly-one
  :args (s/cat :values (s/nilable seqable?))
  :ret any?)

(s/fdef data/matching
  :args (s/alt :transducer (s/cat :expression any?)
               :sequence (s/cat :expression any? :entries (s/nilable seqable?)))
  :ret (s/or :transducer fn? :entries seq?))

(s/fdef core/error-summary
  :args (s/cat :failure #(instance? Throwable %))
  :ret :tmux/error-summary)

(def ^:private fns-with-specs
  [`core/open!
   `core/new-session!
   `core/new-window!
   `core/split-pane!
   `core/rename!
   `core/resize!
   `core/capture!
   `core/run-in-pane!
   `core/error-summary
   `async/runtime!
   `async/submit!
   `control/watch!
   `control/subscribe!
   `control/subscribe-events!
   `data/from-control-event
   `data/diff
   `data/one-or-none
   `data/exactly-one
   `data/matching])

(defn instrument
  "Instruments all vars with `s/fdef` definitions in this namespace."
  []
  (st/instrument fns-with-specs))

(defn unstrument
  "Removes instrumentation installed by [[instrument]]."
  []
  (st/unstrument fns-with-specs))

(defn conforms?
  "Returns true when `value` satisfies the registered spec `spec-key`."
  [spec-key value]
  (s/valid? spec-key value))
