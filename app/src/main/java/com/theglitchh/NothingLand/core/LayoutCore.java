package com.theglitchh.NothingLand.core;

import android.os.Bundle;

import org.json.JSONObject;

/**
 * Island geometry and visibility from the Rust core (rust/core/src/layout.rs):
 * sizes and position from the settings, the camera-centred default position,
 * resolution changes, the bubble position, animation targets and when the
 * island is hidden. All values are pixels unless named otherwise.
 */
public final class LayoutCore {
    private LayoutCore() {
    }

    public static final class Metrics {
        public final int minWidth, minHeight, gap, x, y, coverSize, expandedWidth, bounceWidth, bounceHeight,
                bubbleSpacing;

        Metrics(int minWidth, int minHeight, int gap, int x, int y, int coverSize, int expandedWidth,
                int bounceWidth, int bounceHeight, int bubbleSpacing) {
            this.minWidth = minWidth;
            this.minHeight = minHeight;
            this.gap = gap;
            this.x = x;
            this.y = y;
            this.coverSize = coverSize;
            this.expandedWidth = expandedWidth;
            this.bounceWidth = bounceWidth;
            this.bounceHeight = bounceHeight;
            this.bubbleSpacing = bubbleSpacing;
        }
    }

    private static final String[] LAYOUT_KEYS = {"overlay_w", "overlay_h", "overlay_gap", "overlay_x", "overlay_y"};

    /**
     * Island sizes and position for a portrait screen of {@code width} x {@code height}.
     * {@code defaultX/Y} (percent) are used while the user hasn't placed the island.
     */
    public static Metrics metrics(float density, int width, int height, Bundle prefs, float defaultX, float defaultY) {
        JSONObject s = new JSONObject();
        for (String k : LAYOUT_KEYS) {
            Object v = prefs != null ? prefs.get(k) : null;
            if (v instanceof Float) {
                try {
                    s.put(k, (double) (Float) v);
                } catch (Exception ignored) {
                }
            }
        }
        JSONObject r = Native.run("layout.metrics", Native.obj("density", (double) density, "width", width,
                "height", height, "settings", s, "default_x", (double) defaultX, "default_y", (double) defaultY));
        if (r != null && r.has("min_width")) {
            return new Metrics(r.optInt("min_width"), r.optInt("min_height"), r.optInt("gap"), r.optInt("x"),
                    r.optInt("y"), r.optInt("cover_size"), r.optInt("expanded_width"), r.optInt("bounce_width"),
                    r.optInt("bounce_height"), r.optInt("bubble_spacing"));
        }
        // Core missing: the defaults (83 x 40 dp, gap 50 dp) at the saved position.
        float w = s.optDouble("overlay_w", 83) > 0 ? (float) s.optDouble("overlay_w", 83) : 83;
        float h = s.optDouble("overlay_h", 40) > 0 ? (float) s.optDouble("overlay_h", 40) : 40;
        int minW = Math.max((int) (24 * density), (int) ((int) w * density));
        int minH = Math.max((int) (16 * density), (int) ((int) h * density));
        int x = (int) (s.optDouble("overlay_x", defaultX) * 0.01 * width);
        int y = (int) (s.optDouble("overlay_y", defaultY) * 0.01 * height);
        return new Metrics(minW, minH, (int) ((int) s.optDouble("overlay_gap", 50) * density), x, y,
                Math.round(minH * 0.65f), width - (int) (15 * density), minW + (int) (20 * density),
                minH + (int) (20 * density), (int) (6 * density));
    }

    /** True for a known display rotation (degrees). */
    static boolean known(int rotation) {
        return rotation == 0 || rotation == 90 || rotation == 180 || rotation == 270;
    }

    /** Turned sideways from the natural orientation. */
    static boolean sideways(int rotation) {
        return rotation == 90 || rotation == 270;
    }

    /**
     * {width, height} in the screen's natural orientation. {@code rotation} is the
     * display rotation in degrees, or -1 when unknown (then natural means portrait).
     */
    public static int[] portrait(int width, int height, int rotation) {
        JSONObject r = Native.run("layout.portrait", Native.obj("width", width, "height", height,
                "rotation", rotation));
        if (r != null && r.has("width")) return new int[]{r.optInt("width"), r.optInt("height")};
        boolean swap = known(rotation) ? sideways(rotation) : width > height;
        return swap ? new int[]{height, width} : new int[]{width, height};
    }

    /**
     * {xPercent, yPercent} centred on the camera, or null without a usable cutout.
     * Only measured in the natural orientation ({@code rotation} 0; -1 = unknown).
     */
    public static float[] cutout(float left, float top, float right, float bottom, int screenWidth, int screenHeight,
                                 float pillHeightDp, float density, int rotation) {
        JSONObject r = Native.run("layout.cutout", Native.obj("left", (double) left, "top", (double) top,
                "right", (double) right, "bottom", (double) bottom, "screen_width", screenWidth,
                "screen_height", screenHeight, "pill_height_dp", (double) pillHeightDp, "density", (double) density,
                "rotation", rotation));
        if (r == null || !r.optBoolean("found")) return null;
        return new float[]{(float) r.optDouble("x", 0), (float) r.optDouble("y", 0)};
    }

    public static final class Resolution {
        /** False while still turned from the natural orientation: keep the old metrics. */
        public final boolean portrait;
        /** The portrait resolution or density changed: re-measure and rebuild. */
        public final boolean changed;

        Resolution(boolean portrait, boolean changed) {
            this.portrait = portrait;
            this.changed = changed;
        }
    }

    public static Resolution resolution(int oldWidth, int oldHeight, float oldDensity, int width, int height,
                                        float density, int rotation) {
        JSONObject r = Native.run("layout.resolution", Native.obj("old_width", oldWidth, "old_height", oldHeight,
                "old_density", (double) oldDensity, "width", width, "height", height, "density", (double) density,
                "rotation", rotation));
        if (r == null) return new Resolution(known(rotation) ? !sideways(rotation) : width <= height, false);
        return new Resolution(r.optBoolean("portrait"), r.optBoolean("changed"));
    }

    /**
     * False while turned sideways from the natural orientation ({@code rotation} 90 or
     * 270; {@code landscape} decides when the rotation is unknown, -1), locked (unless
     * shown on the lock screen) or during a screenshot.
     */
    public static boolean visible(boolean landscape, int rotation, boolean screenLocked, boolean keyguardLocked,
                                  boolean enableOnLockscreen, boolean screenshot) {
        JSONObject r = Native.run("layout.visibility", Native.obj("landscape", landscape, "rotation", rotation,
                "screen_locked", screenLocked, "keyguard_locked", keyguardLocked,
                "enable_on_lockscreen", enableOnLockscreen, "screenshot", screenshot));
        if (r != null && r.has("visible")) return r.optBoolean("visible");
        boolean turned = known(rotation) ? sideways(rotation) : landscape;
        return !(turned || screenshot || (!enableOnLockscreen && (screenLocked || keyguardLocked)));
    }

    public static final class Lock {
        public final boolean screenLocked;
        /** Re-check whether the island shows. */
        public final boolean apply;

        Lock(boolean screenLocked, boolean apply) {
            this.screenLocked = screenLocked;
            this.apply = apply;
        }
    }

    public static final String SCREEN_ON = "screen_on";
    public static final String USER_PRESENT = "user_present";
    public static final String SCREEN_OFF = "screen_off";
    /** Another app's window changed (backup for late screen broadcasts). */
    public static final String WINDOW = "window";

    public static Lock lock(String event, boolean screenLocked, boolean keyguardLocked, boolean interactive,
                            boolean ownPackage, boolean enableOnLockscreen) {
        JSONObject r = Native.run("layout.lock", Native.obj("event", event, "screen_locked", screenLocked,
                "keyguard_locked", keyguardLocked, "interactive", interactive, "own_package", ownPackage,
                "enable_on_lockscreen", enableOnLockscreen));
        if (r != null && r.has("screen_locked")) return new Lock(r.optBoolean("screen_locked"), r.optBoolean("apply"));
        switch (event) {
            case SCREEN_ON:
                return new Lock(keyguardLocked, true);
            case USER_PRESENT:
                return new Lock(false, true);
            case SCREEN_OFF:
                return new Lock(true, true);
            default:
                return new Lock(screenLocked, false);
        }
    }

    /** True when the island is open (wide or tall), not the small pill. */
    public static boolean expanded(int width, int height, int screenWidth, int minHeight) {
        JSONObject r = Native.run("layout.expanded", Native.obj("width", width, "height", height,
                "screen_width", screenWidth, "min_height", minHeight));
        if (r != null && r.has("expanded")) return r.optBoolean("expanded");
        return width > screenWidth * 0.6f || height > minHeight * 1.5f;
    }

    /** {x, y, size} of the bubble next to the island. */
    public static int[] bubble(int islandX, int islandY, int islandWidth, int islandHeight, int size, int spacing,
                               int screenWidth) {
        JSONObject r = Native.run("layout.bubble", Native.obj("island_x", islandX, "island_y", islandY,
                "island_width", islandWidth, "island_height", islandHeight, "size", size, "spacing", spacing,
                "screen_width", screenWidth));
        if (r != null && r.has("x")) return new int[]{r.optInt("x"), r.optInt("y"), r.optInt("size", size)};
        // No core: same rule, on the left when the right side would run off the screen.
        int offset = islandWidth / 2 + spacing + size / 2;
        int right = islandX + offset;
        int x = right + size / 2 > screenWidth / 2 ? islandX - offset : right;
        return new int[]{x, islandY + (islandHeight - size) / 2, size};
    }

    public static final class Anim {
        public final int height, width, x, lastMinSize;
        /** Go back to WRAP_CONTENT width when done. */
        public final boolean wrapAfter;
        public final long durationMs, xDurationMs;
        /** Overshoot tension; 0 = no overshoot. */
        public final float overshoot;

        Anim(int height, int width, int x, int lastMinSize, boolean wrapAfter, long durationMs, long xDurationMs,
             float overshoot) {
            this.height = height;
            this.width = width;
            this.x = x;
            this.lastMinSize = lastMinSize;
            this.wrapAfter = wrapAfter;
            this.durationMs = durationMs;
            this.xDurationMs = xDurationMs;
            this.overshoot = overshoot;
        }
    }

    /** Target size, position and timing of one island animation (not per frame). */
    public static Anim animate(int height, int width, boolean expanded, boolean expandedPrev, int lastMinSize,
                               int minWidth, int measuredWidth, int x, boolean smooth) {
        JSONObject r = Native.run("layout.animate", Native.obj("height", height, "width", width,
                "expanded", expanded, "expanded_prev", expandedPrev, "last_min_size", lastMinSize,
                "min_width", minWidth, "measured_width", measuredWidth, "x", x, "smooth", smooth));
        if (r != null && r.has("width")) {
            return new Anim(r.optInt("height", height), r.optInt("width", width), r.optInt("x", x),
                    r.optInt("last_min_size", lastMinSize), r.optBoolean("wrap_after"),
                    r.optLong("duration_ms", 400), r.optLong("x_duration_ms", 400),
                    (float) r.optDouble("overshoot", 0));
        }
        int w = !expanded && width == -2 ? Math.max(lastMinSize, minWidth) : width;
        int last = expanded && !expandedPrev && measuredWidth > 0 ? measuredWidth : lastMinSize;
        long d = smooth ? (expanded ? 450 : 380) : 800;
        return new Anim(Math.max(1, height), w, expanded ? 0 : x, last, width == -2, d, smooth ? d : 500,
                w != 0 ? (smooth ? 0.8f : 1f) : 0f);
    }
}
