package com.theglitchh.NothingLand.core;

import android.os.Bundle;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Touch decisions from the Rust core (rust/core/src/gesture.rs): which gesture a
 * finger made, what runs because of it, double tap timing and whether the idle
 * island lets touches through. Java only tracks DOWN/UP and the long press timer.
 */
public final class GestureCore {
    private GestureCore() {
    }

    /** Gesture setting keys (same as GestureSettingsActivity.KEYS). */
    public static final String[] KEYS = {"gesture_tap", "gesture_double_tap", "gesture_long_press",
            "gesture_swipe_left", "gesture_swipe_right", "gesture_swipe_up", "gesture_swipe_down"};
    public static final String NONE = "none";

    /**
     * Default action per key, same order as {@link #KEYS}. Only used when the core
     * is missing; must match DEFAULTS in rust/core/src/gesture.rs (the harness checks).
     */
    private static final String[] DEFAULTS = {NONE, "flashlight", "sliders", NONE, NONE, NONE, "notifications"};

    /** The user's gesture choices from the island's settings bundle (unset keys left out). */
    public static JSONObject settings(Bundle prefs) {
        JSONObject o = new JSONObject();
        if (prefs == null) return o;
        for (String k : KEYS) {
            Object v = prefs.get(k);
            if (v instanceof String) {
                try {
                    o.put(k, v);
                } catch (JSONException ignored) {
                }
            }
        }
        return o;
    }

    public static final class Thresholds {
        public final float minDistance;
        public final float touchSlop;
        public final long longPressMs;
        public final long doubleTapMs;

        Thresholds(float minDistance, float touchSlop, long longPressMs, long doubleTapMs) {
            this.minDistance = minDistance;
            this.touchSlop = touchSlop;
            this.longPressMs = longPressMs;
            this.doubleTapMs = doubleTapMs;
        }
    }

    /** Swipe threshold in pixels when none (or a bad one) is given; same as the core's. */
    private static final float MIN_DISTANCE = 50;

    private static float minDistance(float v) {
        return v > 0 && !Float.isInfinite(v) ? v : MIN_DISTANCE;
    }

    /**
     * Numbers needed while the finger is down; read once per island build.
     * {@code minDistance}: shortest swipe in pixels (18 dp for the screen).
     */
    public static Thresholds thresholds(float touchSlop, long longPressMs, float minDistance) {
        float min = minDistance(minDistance);
        JSONObject r = Native.run("gesture.thresholds", Native.obj("touch_slop", (double) touchSlop,
                "long_press_ms", longPressMs, "min_distance", (double) min));
        if (r == null) return new Thresholds(min, touchSlop, longPressMs, 300);
        return new Thresholds((float) r.optDouble("min_distance", min), (float) r.optDouble("touch_slop", touchSlop),
                r.optLong("long_press_ms", longPressMs), r.optLong("double_tap_ms", 300));
    }

    public static final class Touch {
        /** swipe_left, swipe_right, swipe_up, swipe_down, tap or none. */
        public final String gesture;
        /** Bound plugin callbacks, in order: left_swipe, right_swipe, swipe_up, swipe_down, click, expand, collapse. */
        public final List<String> plugin;
        /** Idle island: gesture setting key to run, or null. */
        public final String run;
        /** Idle island: a tap (see {@link #tap}). */
        public final boolean idleTap;
        /** Click feedback before the plugin's tap. */
        public final boolean haptic;

        Touch(String gesture, List<String> plugin, String run, boolean idleTap, boolean haptic) {
            this.gesture = gesture;
            this.plugin = plugin;
            this.run = run;
            this.idleTap = idleTap;
            this.haptic = haptic;
        }
    }

    /**
     * Decides what a finger did, from its DOWN and UP screen coordinates.
     * {@code minDistance} is {@link Thresholds#minDistance}.
     */
    public static Touch classify(float downX, float downY, float upX, float upY, long durationMs, long longPressMs,
                                 boolean longPressFired, boolean bound, boolean invertClick, float minDistance) {
        float min = minDistance(minDistance);
        JSONObject r = Native.run("gesture.classify", Native.obj("down_x", (double) downX, "down_y", (double) downY,
                "up_x", (double) upX, "up_y", (double) upY, "duration_ms", durationMs, "long_press_ms", longPressMs,
                "long_press_fired", longPressFired, "bound", bound, "invert_click", invertClick,
                "min_distance", (double) min));
        if (r != null) {
            List<String> calls = new ArrayList<>();
            JSONArray p = r.optJSONArray("plugin");
            if (p != null) for (int i = 0; i < p.length(); i++) calls.add(p.optString(i));
            String run = r.isNull("run") ? null : r.optString("run", null);
            return new Touch(r.optString("gesture", "none"), calls, run, r.optBoolean("idle_tap"),
                    r.optBoolean("haptic"));
        }
        // Core missing: taps only.
        boolean tap = !longPressFired && Math.abs(upX - downX) <= min && Math.abs(upY - downY) <= min
                && durationMs < longPressMs;
        List<String> calls = new ArrayList<>();
        if (tap && bound) calls.add(invertClick ? "expand" : "click");
        return new Touch(tap ? "tap" : "none", calls, null, tap && !bound, tap && bound);
    }

    public static final class Tap {
        /** double_tap or tap (run now), or later (run gesture_tap after delayMs). */
        public final String run;
        public final boolean cancelPending;
        public final long lastTapMs;
        public final long delayMs;

        Tap(String run, boolean cancelPending, long lastTapMs, long delayMs) {
            this.run = run;
            this.cancelPending = cancelPending;
            this.lastTapMs = lastTapMs;
            this.delayMs = delayMs;
        }
    }

    /** A tap on the idle island: single, double, or wait for a possible second tap. */
    public static Tap tap(long nowMs, long lastTapMs, JSONObject settings) {
        JSONObject r = Native.run("gesture.tap", Native.obj("now_ms", nowMs, "last_tap_ms", lastTapMs,
                "settings", settings));
        if (r == null) return new Tap("tap", false, nowMs, 0);
        return new Tap(r.optString("run", "tap"), r.optBoolean("cancel_pending"),
                r.optLong("last_tap_ms", nowMs), r.optLong("delay_ms", 0));
    }

    public static final class LongPress {
        /** click / expand (plugin), gesture (run key, bounce if it can't run) or bounce. */
        public final String what;
        public final String key;

        LongPress(String what, String key) {
            this.what = what;
            this.key = key;
        }
    }

    public static LongPress longPress(boolean bound, boolean invertClick, JSONObject settings) {
        JSONObject r = Native.run("gesture.long_press", Native.obj("bound", bound, "invert_click", invertClick,
                "settings", settings));
        if (r == null) {
            if (bound) return new LongPress(invertClick ? "click" : "expand", null);
            boolean set = !NONE.equals(fallbackAction("gesture_long_press", settings));
            return set ? new LongPress("gesture", "gesture_long_press") : new LongPress("bounce", null);
        }
        return new LongPress(r.optString("do", "bounce"), r.isNull("key") ? null : r.optString("key", null));
    }

    /** The quick action set for a gesture key, or its default. */
    public static String action(String key, JSONObject settings) {
        JSONObject r = Native.run("gesture.action", Native.obj("key", key, "settings", settings));
        return r != null ? r.optString("action", NONE) : fallbackAction(key, settings);
    }

    /** Core missing: the stored choice, else the built-in default. Empty counts as unset. */
    static String fallbackAction(String key, JSONObject settings) {
        String v = settings == null ? "" : settings.optString(key, "");
        return v.isEmpty() ? defaultAction(key) : v;
    }

    /** Built-in default for a gesture key (Java copy, used without the core). */
    public static String defaultAction(String key) {
        for (int i = 0; i < KEYS.length; i++) {
            if (KEYS[i].equals(key)) return DEFAULTS[i];
        }
        return NONE;
    }

    /** True when the idle island should let touches through (nothing bound, no gesture set). */
    public static boolean passThrough(boolean bound, JSONObject settings) {
        JSONObject r = Native.run("gesture.idle_touch", Native.obj("bound", bound, "settings", settings));
        if (r != null) return r.optBoolean("pass_through");
        // Core missing: same rule, only when every idle gesture is off.
        if (bound) return false;
        for (String k : KEYS) {
            if (!NONE.equals(fallbackAction(k, settings))) return false;
        }
        return true;
    }
}
