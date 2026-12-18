(ns switchesdb.resizer
  "Drag-to-resize for the side panel. The width lives in the CSS custom
  property --side-panel-width (read by styles.css) and is persisted in
  localStorage. It's applied straight to the DOM rather than through app state
  so dragging doesn't re-render the whole app on every pointer move.")

(def ^:private css-var "--side-panel-width")
(def ^:private storage-key "switchesdb/side-panel-width")
(def ^:private min-width 180)
(def ^:private keyboard-step 16)

(defn- mobile? []
  ;; Keep in sync with the media query in styles.css.
  (.-matches (.matchMedia js/window "(max-width: 768px)")))

(defn- viewport-max-width []
  ;; Mirrors the caps in styles.css: on mobile leave a strip of the main panel
  ;; visible (tapping it closes the panel), otherwise up to 60% of the window.
  (if (mobile?)
    (- (.-innerWidth js/window) 48)
    (* 0.6 (.-innerWidth js/window))))

(defn- rect [el]
  (.getBoundingClientRect el))

(defn- list-items [panel]
  (array-seq (.querySelectorAll panel ".switches-list-item")))

(defn- visible? [list-rect item]
  (let [r (rect item)]
    (and (> (.-bottom r) (.-top list-rect))
         (< (.-top r) (.-bottom list-rect)))))

(defn- fit-width
  "Panel width needed to show the longest of `items` without clipping, or nil
  when there are none. Names never wrap, so this doesn't depend on the panel's
  current width."
  [panel items]
  (when (seq items)
    (let [list-el (.querySelector panel ".switches-list")
          longest (apply max (map (fn [item]
                                    (- (.-right (rect (.querySelector item ".switches-list-name")))
                                       (.-left (rect item))))
                                  items))
          ;; Panel padding left of the list, the list's vertical scrollbar, and
          ;; a little breathing room so names don't touch the resize bar.
          extra (+ (- (.-left (rect list-el)) (.-left (rect panel)))
                   (- (.-offsetWidth list-el) (.-clientWidth list-el))
                   8)]
      (js/Math.ceil (+ longest extra)))))

(defn- max-width
  "No wider than the longest switch name currently listed needs, nor the
  viewport cap."
  [panel]
  (max min-width
       (min (viewport-max-width)
            (or (fit-width panel (list-items panel)) js/Infinity))))

(defn- clamp-width [px max-px]
  (js/Math.round (max min-width (min px max-px))))

(defn- root-style []
  (.. js/document -documentElement -style))

(defn- set-width! [px]
  (.setProperty (root-style) css-var (str px "px")))

(defn- save-width! [px]
  (try (.setItem js/localStorage storage-key (str px))
       (catch :default _ nil)))

(defn- saved-width []
  (let [px (js/parseInt (try (.getItem js/localStorage storage-key)
                             (catch :default _ nil))
                        10)]
    (when-not (js/isNaN px) px)))

(defn restore!
  "Apply the width saved by a previous visit, if any."
  []
  (when-let [px (saved-width)]
    (set-width! px)))

(defn- panel-of [handle]
  (.-parentNode handle))

(defn on-pointer-down [e]
  (when (= 0 (.-button e))
    (.preventDefault e)
    (let [handle (.-currentTarget e)
          panel (panel-of handle)
          panel-left (.-left (rect panel))
          ;; Measured once per drag: the list doesn't change mid-drag.
          max-px (max-width panel)
          root-classes (.. js/document -documentElement -classList)
          on-move (fn [e]
                    (set-width! (clamp-width (- (.-clientX e) panel-left) max-px)))
          on-up (fn on-up [e]
                  (.releasePointerCapture handle (.-pointerId e))
                  (.remove root-classes "side-panel-resizing")
                  (.removeEventListener handle "pointermove" on-move)
                  (.removeEventListener handle "pointerup" on-up)
                  (.removeEventListener handle "pointercancel" on-up)
                  (save-width! (js/Math.round (.-width (rect panel)))))]
      ;; Pointer capture routes all move/up events to the handle, even when the
      ;; pointer leaves it or the window, so no document-level listeners needed.
      (.setPointerCapture handle (.-pointerId e))
      (.add root-classes "side-panel-resizing")
      (.addEventListener handle "pointermove" on-move)
      (.addEventListener handle "pointerup" on-up)
      (.addEventListener handle "pointercancel" on-up))))

(defn on-key-down [e]
  (when-let [delta (case (.-key e)
                     "ArrowLeft" (- keyboard-step)
                     "ArrowRight" keyboard-step
                     nil)]
    (.preventDefault e)
    (let [panel (panel-of (.-currentTarget e))
          px (clamp-width (+ (.-width (rect panel)) delta) (max-width panel))]
      (set-width! px)
      (save-width! px))))

(defn- reset-width! []
  (.removeProperty (root-style) css-var)
  (try (.removeItem js/localStorage storage-key)
       (catch :default _ nil)))

(defn- fit-visible
  "Clamped width fitting the longest name scrolled into view, or nil."
  [panel]
  (let [list-rect (rect (.querySelector panel ".switches-list"))]
    (some-> (fit-width panel (filter #(visible? list-rect %) (list-items panel)))
            (clamp-width (viewport-max-width)))))

(defn- fit-all
  "Clamped width fitting the longest name in the (filtered) list, or nil."
  [panel]
  (some-> (fit-width panel (list-items panel))
          (clamp-width (viewport-max-width))))

(defn fit-initial!
  "On a first visit (no saved width), size the panel to the visible names.
  Not saved, so it's recomputed on each load until the user resizes. Call right
  after the first render: dumdom patches synchronously, so this happens before
  the browser paints and the default width never flashes."
  []
  (when-not (saved-width)
    (when-let [px (some-> (.querySelector js/document ".side-panel") fit-visible)]
      (set-width! px))))

(defn on-double-click
  "Fit the panel to the longest name scrolled into view. If it already fits
  those, fit the longest name in the whole list instead, so repeated
  double-clicks toggle between the two. Resets to the default width from
  styles.css when nothing is listed."
  [e]
  (let [panel (panel-of (.-currentTarget e))
        current (js/Math.round (.-width (rect panel)))
        visible (fit-visible panel)
        px (if (and visible (<= (js/Math.abs (- current visible)) 1))
             (fit-all panel)
             visible)]
    (if px
      (do (set-width! px)
          (save-width! px))
      (reset-width!))))
