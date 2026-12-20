(ns libtmux.spec
  "Optional zero-dependency `clojure.spec.alpha` specs for `libtmux-clojure` data,
  option maps, error summaries, diffs, and stream deliveries.
  Require explicitly in dev or test to validate shapes or instrument calls with
  `clojure.spec.test.alpha/instrument`."
  (:require [clojure.spec.alpha :as s]
            [clojure.spec.test.alpha :as st]
            [libtmux.core :as core]
            [libtmux.data :as data])
  (:import [java.nio.file Path]
           [java.time Duration]))

(set! *warn-on-reflection* true)

(s/def :tmux/no-nul (s/and string? #(neg? (.indexOf ^String % (int 0)))))
(s/def :tmux/path (s/or :string :tmux/no-nul :path #(instance? Path %)))
(s/def :tmux/positive-int (s/and integer? #(<= 1 % Integer/MAX_VALUE)))
(s/def :tmux/nonnegative-int (s/and integer? #(<= 0 % Integer/MAX_VALUE)))
(s/def :tmux/positive-duration (s/and #(instance? Duration %)
                                      #(not (.isNegative ^Duration %))
                                      #(not (.isZero ^Duration %))))
(s/def :tmux/nonnegative-duration (s/and #(instance? Duration %)
                                         #(not (.isNegative ^Duration %))))
(s/def :tmux/argv (s/and vector? seq (s/coll-of :tmux/no-nul :kind vector?)))
(s/def :tmux/environment
  (s/and map?
         (s/every (fn [[k v]]
                    (and (s/valid? :tmux/no-nul k)
                         (seq k)
                         (neg? (.indexOf ^String k (int \=)))
                         (s/valid? :tmux/no-nul v))))))

(s/def :tmux/realm string?)
(s/def :tmux/server string?)
(s/def :tmux/pid (s/nilable integer?))
(s/def :tmux/server-start-time (s/nilable integer?))
(s/def :tmux/kind #{:server :session :window :pane :client})
(s/def :tmux/id string?)
(s/def :tmux/identity
  (s/keys :req [:tmux/realm :tmux/server :tmux/pid :tmux/kind :tmux/id]))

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
(s/def :tmux/session
  (s/keys :req [:session/id :session/name :session/attached?]))
(s/def :tmux/window
  (s/keys :req [:tmux/link :window/id :window/name :window/active?
                :window/width :window/height :window/layout]))
(s/def :tmux/pane
  (s/keys :req [:tmux/link :pane/id :pane/index :pane/active?
                :pane/current-command :pane/floating?
                :pane/width :pane/height :pane/left :pane/top
                :pane/title :pane/current-path :pane/pid :pane/edges]))
(s/def :tmux/client
  (s/keys :req [:client/name] :opt [:client/session]))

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

(s/def :open/socket-path :tmux/path)
(s/def :open/socket-name string?)
(s/def :open/binary string?)
(s/def :open/config-file :tmux/path)
(s/def :open/timeout :tmux/positive-duration)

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
  (s/keys :opt-un [:spec/name :spec/window-name :spec/command
                   :spec/directory :spec/environment]))
(s/def :tmux/new-window-options
  (s/keys :opt-un [:spec/name :spec/command :spec/directory
                   :spec/environment :spec/index :spec/detached?]))
(s/def :tmux/split-pane-options
  (s/keys :opt-un [:spec/command :spec/directory :spec/environment
                   :spec/direction :spec/cells :spec/percent
                   :spec/detached? :spec/empty? :spec/full-window? :spec/zoomed?]))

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
  (s/keys :opt-un [:capture/from :capture/to :capture/join-wrapped?
                   :capture/escape-sequences? :capture/escape-non-printable?
                   :capture/preserve-trailing-space? :capture/trim-trailing-space?
                   :capture/alternate-screen? :capture/mode-screen?
                   :capture/pending-only? :capture/hyperlinks?
                   :capture/line-numbers?]))

(s/def :run/timeout :tmux/positive-duration)
(s/def :tmux/run-in-pane-options (s/keys :opt-un [:run/timeout]))

(s/def :watch/attach-timeout :tmux/positive-duration)
(s/def :watch/refresh-timeout :tmux/positive-duration)
(s/def :tmux/watch-options
  (s/keys :opt-un [:watch/attach-timeout :watch/refresh-timeout]))

(s/def :stream/status #{:event :gap :timeout :terminal})
(s/def :run/outcome #{:finished :timed-out :server-gone})
(s/def :run/exit-status (s/nilable integer?))
(s/def :run/output (s/coll-of string? :kind vector?))
(s/def :run/exact? boolean?)
(s/def :run/succeeded? boolean?)
(s/def :tmux/run-result
  (s/keys :req [:run/outcome :run/exit-status :run/output :run/exact? :run/succeeded?]))

(s/fdef core/capture!
  :args (s/cat :pane any? :options (s/? :tmux/capture-options))
  :ret (s/coll-of string? :kind vector?))

(s/fdef core/run-in-pane!
  :args (s/cat :pane any? :command :tmux/no-nul :options (s/? :tmux/run-in-pane-options))
  :ret :tmux/run-result)

(s/fdef data/diff
  :args (s/cat :before map? :after map?)
  :ret :tmux/diff)

(s/fdef data/one-or-none
  :args (s/cat :values (s/nilable sequential?))
  :ret any?)

(s/fdef data/exactly-one
  :args (s/cat :values (s/nilable sequential?))
  :ret any?)

(s/fdef data/matching
  :args (s/cat :expression any? :items (s/nilable sequential?))
  :ret vector?)

(s/fdef core/error-summary
  :args (s/cat :failure #(instance? Throwable %))
  :ret :tmux/error-summary)

(def ^:private fns-with-specs
  [`core/capture!
   `core/run-in-pane!
   `core/error-summary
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
