(ns libtmux.examples.api.run-a-command
  "Run a shell command at a pane's captured link and read its exit status."
  (:require [libtmux.core :as tm]
            [libtmux.data :as data])
  (:import [java.time Duration]))

(defn -main [& _]
  (with-open [server (tm/start!)]
    (let [session (tm/new-session! server {:name "command-example" :command ["/bin/sh"]})
          pane (data/exactly-one (data/panes session))
          result (tm/run-in-pane! pane "printf 'built\\n'; exit 3"
                                  {:timeout (Duration/ofMillis 900)})]
      (assert (= :finished (:run/outcome result)))
      (assert (= 3 (:run/exit-status result)))
      (assert (= ["built"] (:run/output result)))
      (println (str "exit=" (:run/exit-status result)
                    " output=" (first (:run/output result)))))))
