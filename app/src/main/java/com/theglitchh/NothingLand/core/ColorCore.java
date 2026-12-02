package com.theglitchh.NothingLand.core;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Colour rules from the Rust core (rust/core/src/color.rs): hex parsing, dark or
 * light, text colour, lighten/darken, and the island colour from the user's
 * choice, the wallpaper or the album art. Colours are ARGB ints as everywhere
 * in Android. Each method has a small fallback for when the core is missing.
 */
public final class ColorCore {
    public static final int WHITE = 0xFFFFFFFF;
    public static final int BLACK = 0xFF000000;

    private ColorCore() {
    }

    /** "#RRGGBB" or "#AARRGGBB" (any case) as a colour, or null when it isn't one. */
    public static Integer parse(String hex) {
        if (hex == null) return null;
        JSONObject r = Native.run("color.parse", Native.obj("hex", hex));
        if (r != null) return r.optBoolean("valid") ? r.optInt("color") : null;
        return parseFallback(hex);
    }

    public static boolean isValidHex(String hex) {
        return parse(hex) != null;
    }

    /** "#AARRGGBB", upper case. */
    public static String toHex(int color) {
        JSONObject r = Native.run("color.format", Native.obj("color", color));
        String hex = r != null ? r.optString("hex", null) : null;
        return hex != null ? hex : String.format("#%08X", color);
    }

    /** "#RRGGBB" (alpha dropped), upper case. */
    public static String toRgbHex(int color) {
        JSONObject r = Native.run("color.format", Native.obj("color", color));
        String hex = r != null ? r.optString("rgb", null) : null;
        return hex != null ? hex : String.format("#%06X", color & 0xFFFFFF);
    }

    public static boolean isDark(int color) {
        JSONObject r = Native.run("color.is_dark", Native.obj("color", color));
        if (r != null) return r.optBoolean("dark", true);
        double light = (0.299 * ((color >> 16) & 0xFF) + 0.587 * ((color >> 8) & 0xFF) + 0.114 * (color & 0xFF)) / 255;
        return light <= 0.5;
    }

    /** White on dark colours, black on light ones. */
    public static int textColor(int color) {
        JSONObject r = Native.run("color.text", Native.obj("color", color));
        if (r != null && r.has("color")) return r.optInt("color", WHITE);
        return isDark(color) ? WHITE : BLACK;
    }

    /** Mixes in {@code amount} (0..1) of white. */
    public static int lighten(int color, float amount) {
        JSONObject r = Native.run("color.lighten", Native.obj("color", color, "amount", (double) amount));
        return r != null && r.has("color") ? r.optInt("color", color) : color;
    }

    /** Mixes in {@code amount} (0..1) of black. */
    public static int darken(int color, float amount) {
        JSONObject r = Native.run("color.darken", Native.obj("color", color, "amount", (double) amount));
        return r != null && r.has("color") ? r.optInt("color", color) : color;
    }

    /** The island tone (rich and dark) of any colour. */
    public static int tone(int color) {
        JSONObject r = Native.run("color.tone", Native.obj("color", color));
        return r != null && r.has("color") ? r.optInt("color", color) : color;
    }

    /** Island colour from the wallpaper's main colours (primary first), or null. */
    public static Integer fromWallpaper(int[] colors) {
        return found(Native.run("color.wallpaper", Native.obj("colors", array(colors))));
    }

    /** Island colour from album art pixels (a small downscaled copy, e.g. 24 x 24), or null. */
    public static Integer fromAlbum(int[] pixels) {
        return found(Native.run("color.album", Native.obj("pixels", array(pixels))));
    }

    /**
     * The island's own colour: the wallpaper colour while it follows the
     * wallpaper and that colour is known, else the user's colour.
     */
    public static int baseColor(int userColor, boolean followWallpaper, Integer wallpaper) {
        JSONObject r = Native.run("color.island", Native.obj("color", userColor,
                "wallpaper_color", followWallpaper, "wallpaper", wallpaper));
        if (r != null && r.has("base")) return r.optInt("base", userColor);
        return followWallpaper && wallpaper != null ? wallpaper : userColor;
    }

    /** True when a colour picked in the appearance screen should show right away. */
    public static boolean userColorApplies(boolean followWallpaper) {
        JSONObject r = Native.run("color.mode", Native.obj("wallpaper_color", followWallpaper));
        return r != null ? r.optBoolean("user_color_applies", !followWallpaper) : !followWallpaper;
    }

    /** True when a new wallpaper should rebuild the island (it follows the wallpaper). */
    public static boolean wallpaperChangeRebuilds(boolean followWallpaper) {
        JSONObject r = Native.run("color.mode", Native.obj("wallpaper_color", followWallpaper));
        return r != null ? r.optBoolean("wallpaper_change_rebuilds", followWallpaper) : followWallpaper;
    }

    private static Integer found(JSONObject r) {
        if (r == null || !r.optBoolean("found") || !r.has("color")) return null;
        return r.optInt("color");
    }

    private static JSONArray array(int[] values) {
        JSONArray a = new JSONArray();
        if (values != null) for (int v : values) a.put(v);
        return a;
    }

    private static Integer parseFallback(String hex) {
        String h = hex.trim();
        if (!h.startsWith("#") || (h.length() != 7 && h.length() != 9)) return null;
        for (int i = 1; i < h.length(); i++) {
            char c = h.charAt(i);
            boolean hexDigit = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!hexDigit) return null;
        }
        try {
            long v = Long.parseLong(h.substring(1), 16);
            if (v < 0) return null;
            return h.length() == 7 ? (int) (0xFF000000L | v) : (int) v;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
