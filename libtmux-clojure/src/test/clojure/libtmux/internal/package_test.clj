(ns libtmux.internal.package-test
  (:require [clojure.java.io :as io]
            [clojure.set :as set]
            [clojure.string :as str]
            [clojure.test :as test :refer [deftest is]]
            [libtmux.core :as tmux]
            [libtmux.internal.api-reference :as reference]
            [libtmux.internal.test-runner :as runner])
  (:import [clojure.lang Compiler DynamicClassLoader]
           [java.io File StringWriter]
           [java.nio.file Files]))

(deftest core-does-not-pull-the-optional-adapter
  (is (nil? (io/resource "clojure/core/async.clj"))))

(deftest native-documentation-contains-functions-and-escaped-source
  (let [directory (.toFile (Files/createTempDirectory "clj-native-docs-"
                                                     (make-array java.nio.file.attribute.FileAttribute 0)))
        properties {"libtmux.clojure.reference.module" "libtmux-clojure"
                    "libtmux.clojure.main-namespaces" "libtmux.core,libtmux.data,libtmux.async,libtmux.control"}
        previous (into {} (map (fn [[key _]] [key (System/getProperty key)])) properties)
        before (meta #'tmux/open!)]
    (try
      (doseq [[key value] properties] (System/setProperty key value))
      (alter-meta! #'tmux/open! assoc :doc
                   "Escapes <script> and &. Use [[snapshot!]], [[libtmux.data/panes]], and [[libtmux.control]] with `:tmux/ref`.")
      (let [failure (try (reference/-main "html" (str directory)) nil
                         (catch clojure.lang.ExceptionInfo error error))
            index (io/file directory "index.html")]
        (is (nil? failure) (when failure (.getMessage ^Throwable failure)))
        (is (.isFile index))
        (when (.isFile index)
          (let [html (slurp index)]
            (doseq [function ["libtmux.core/open!" "libtmux.data/matching"
                              "libtmux.async/submit!" "libtmux.control/next!"]]
              (is (str/includes? html function)))
            (is (str/includes? html "&lt;script&gt;"))
            (is (not (str/includes? html "<script>")))
            (doseq [[target label] [["libtmux.core/snapshot!" "snapshot!"]
                                    ["libtmux.data/panes" "libtmux.data/panes"]
                                    ["libtmux.control" "libtmux.control"]]]
              (is (true? (str/includes? html (str "<a href=\"#" target "\"><code>" label "</code></a>")))
                  (str "Rendered docstring link: " label)))
            (is (true? (str/includes? html "<code>:tmux/ref</code>")))
            (is (true? (not (str/includes? html "[[snapshot!]]"))))
            (is (str/includes? html "source/libtmux/core.clj.html"))))
        (let [source (io/file directory "source/libtmux/core.clj.html")]
          (is (.isFile source))
          (when (.isFile source)
            (is (str/includes? (slurp source) "id=\"L1\""))
            (is (str/includes? (slurp source) "&lt;")))))
      (let [markdown (io/file directory "api.md")]
        (reference/-main "write" (str markdown))
        (is (true? (str/includes? (slurp markdown)
                                  "[`snapshot!`][api:libtmux.core/snapshot!]")))
        (is (true? (str/includes? (slurp markdown)
                                  "[api:libtmux.core/snapshot!],")))
        (is (true? (str/includes? (slurp markdown)
                                  "[api:libtmux.data/panes]:\n  #libtmuxdatapanes"))))
      (alter-meta! #'tmux/open! assoc :doc "See [[missing-public-var]].")
      (let [failure (try (reference/-main "html" (str directory)) nil
                         (catch clojure.lang.ExceptionInfo error error))]
        (is (= {:namespace 'libtmux.core :reference "missing-public-var"}
               (select-keys (ex-data failure) [:namespace :reference]))))
      (finally
        (reset-meta! #'tmux/open! before)
        (doseq [[key value] previous]
          (if value (System/setProperty key value) (System/clearProperty key)))
        (doseq [^File file (reverse (file-seq directory))]
          (Files/deleteIfExists (.toPath file)))))))

(defn- directory-rows
  "The capability directory of a docstring as [title references] rows. libtmux.org draws
  a row only from a bold-led paragraph followed by a list of `Label: [[reference]]` items."
  [doc]
  (let [text (str/replace (str/trim doc) #"\n  " "\n")
        [_ directory] (str/split text #"(?m)^#### What is on here$" 2)
        [_intro & blocks] (str/split (str/trim (or directory "")) #"\n\n")]
    (vec
     (for [[guidance items] (partition 2 blocks)
           :let [title (second (re-find #"^\*\*([^*]+)\*\*" guidance))
                 entries (mapv second (re-seq #"(?m)^- [^:\[`]{1,40}: (.+(?:\n  .+)*)$" items))]]
       (do (is (some? title) (str "Row without a bold lead: " guidance))
           (is (seq entries) (str "Row without labelled references: " title))
           (doseq [listed entries]
             (is (empty? (str/replace listed #"\[\[[^\]]+\]\]|\band\b|[\s,]" ""))
                 (str "Prose among references in " title ": " listed)))
           [title (into [] (mapcat #(map second (re-seq #"\[\[([^\]]+)\]\]" %))) entries)])))))

(deftest server-directory-names-every-core-function
  (let [open-meta (meta #'tmux/open!)
        rows (directory-rows (:libtmux/directory open-meta))
        listed (into #{} (comp (mapcat second)
                               (map #(if (str/includes? % "/") % (str "libtmux.core/" %))))
                     rows)
        public (into #{} (comp (map val) (map meta) (filter :file) (remove :no-doc)
                               (map #(str "libtmux.core/" (:name %))))
                     (ns-publics 'libtmux.core))]
    (is (<= (count (str/split-lines (:doc open-meta))) 12)
        "REPL (doc libtmux.core/open!) must stay concise (<= 12 lines)")
    (is (<= 3 (count rows)))
    (is (= #{} (set/difference public listed)) "Every libtmux.core function is in the directory")))

(defn- object-directory
  "Reads the `### What is on here: <object>` directory of a docstring as libtmux.org folds it.
  Returns `:rows` as [title references] and `:problems`, one per row the site would not draw:
  a row is a bold-led paragraph followed by a list of `Label: [[reference]]` items."
  [doc object]
  (let [text (str/replace (str/trim doc) #"\n  " "\n")
        [_ section] (re-find (re-pattern (str "(?sm)^### What is on here: " object "$(.*?)(?=^#{1,4} |\\z)")) text)
        [_intro & blocks] (str/split (str/trim (or section "")) #"\n\n")
        rows (for [[guidance items] (partition-all 2 blocks)
                   :let [title (second (re-find #"^\*\*([^*]+)\*\*" guidance))
                         entries (mapv second (re-seq #"(?m)^- [^:\[`]{1,40}: (.+(?:\n  .+)*)$" (str items)))]]
               {:title title :guidance guidance :entries entries})]
    {:rows (vec (for [{:keys [title entries]} rows]
                  [title (into [] (mapcat #(map second (re-seq #"\[\[([^\]]+)\]\]" %))) entries)]))
     :problems (vec (mapcat (fn [{:keys [title guidance entries]}]
                              (concat (when-not title [(str "Row without a bold lead: " guidance)])
                                      (when-not (seq entries) [(str "Row without labelled references: " (or title guidance))])
                                      (for [listed entries
                                            :when (seq (str/replace listed #"\[\[[^\]]+\]\]|\band\b|[\s,]" ""))]
                                        (str "Prose among references in " title ": " listed))))
                            rows))}))

(deftest session-window-and-pane-directories-fold-into-rows
  (let [doc (:doc (meta (the-ns 'libtmux.core)))]
    (doseq [object ["sessions" "windows" "panes"]
            :let [{:keys [rows problems]} (object-directory doc object)]]
      (is (<= 3 (count rows)) (str "Rows in the " object " directory"))
      (is (empty? problems) (str/join "; " problems)))))

(deftest object-directory-check-rejects-what-the-site-would-not-draw
  (let [row "**Finding.** Text.\n\n- Acquire: [[sessions!]]\n\n"
        read (fn [& blocks] (object-directory (apply str "### What is on here: sessions\n\nIntro.\n\n" blocks) "sessions"))]
    (is (= [3 []] ((juxt (comp count :rows) :problems) (read row row row))))
    (is (seq (:problems (read row "**Finding.** Text.\n\n- Acquire: [[sessions!]] and prose\n\n" row))))
    (is (seq (:problems (read row "Finding.\n\n- Acquire: [[sessions!]]\n\n" row))))
    (is (seq (:problems (read row "**Finding.** Text with no list.\n\n" row))))
    (is (empty? (:rows (object-directory "### What is on here: windows\n\nIntro.\n\n" "sessions"))))))

(defn- with-test-sources [body]
  (let [directory (.toFile (Files/createTempDirectory "clj-runner-"
                                                      (make-array java.nio.file.attribute.FileAttribute 0)))
        property "libtmux.clojure.test-namespaces"
        previous (System/getProperty property)]
    (with-open [loader (DynamicClassLoader. (clojure.lang.RT/baseLoader))]
      (.addURL loader (.toURL (.toURI directory)))
      (try
        (doseq [[namespace test-form]
                {"runner-probe.visible-test" "(deftest pass (is true))"
                 "runner-probe.omitted-test" "(deftest fail (is false))"}]
          (let [^File source (io/file directory
                                      (str (str/replace (str/replace namespace "." "/") "-" "_") ".clj"))]
            (.mkdirs (.getParentFile source))
            (spit source (str "(ns " namespace " (:require [clojure.test :refer [deftest is]]))\n"
                              test-form))))
        (System/setProperty property "runner-probe.visible-test")
        (with-bindings {Compiler/LOADER loader}
          (body directory))
        (finally
          (if previous (System/setProperty property previous) (System/clearProperty property))
          (doseq [^File file (reverse (file-seq directory))]
            (Files/deleteIfExists (.toPath file))))))))

(defn- runner-failure [& arguments]
  (binding [test/*test-out* (StringWriter.)]
    (try
      (apply runner/-main arguments)
      nil
      (catch clojure.lang.ExceptionInfo failure failure))))

(deftest source-discovery-does-not-skip-an-omitted-failing-namespace
  (with-test-sources
    (fn [directory]
      (is (= {:fail 1 :error 0}
             (select-keys (ex-data (runner-failure "test" (str directory))) [:fail :error]))))))

(deftest source-discovery-rejects-an-empty-root
  (with-test-sources
    (fn [directory]
      (let [^File empty-root (io/file directory "empty")]
        (.mkdir empty-root)
        (is (some? (runner-failure "test" (str empty-root))))))))
