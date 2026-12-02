package com.theglitchh.NothingLand.core;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Settings rules from the Rust core ("settings.*"): defaults, layout slider
 * values, gesture actions, quick cards, the notification app filter and the
 * permission screens. Each method falls back to a simple Java answer when the
 * core is missing.
 */
public final class SettingsCore {
    private SettingsCore() {
    }

    private static JSONObject defaults;

    private static synchronized JSONObject defaults() {
        if (defaults == null) defaults = Native.run("settings.defaults", null);
        return defaults;
    }

    /** A stored on/off setting with the core's default (fallback when unknown). */
    public static boolean getBool(SharedPreferences p, String key, boolean fallback) {
        JSONObject d = defaults();
        boolean def = d != null ? d.optBoolean(key, fallback) : fallback;
        return p.getBoolean(key, def);
    }

    static JSONArray array(Collection<String> items) {
        JSONArray a = new JSONArray();
        if (items != null) for (String s : items) a.put(s);
        return a;
    }

    static ArrayList<String> list(JSONArray a) {
        ArrayList<String> out = new ArrayList<>();
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) {
            String s = a.optString(i, null);
            if (s != null) out.add(s);
        }
        return out;
    }

    /** Comma list: trimmed, no empty items, no duplicates. */
    public static ArrayList<String> splitList(String csv) {
        JSONObject r = Native.run("settings.split_list", Native.obj("csv", csv == null ? "" : csv));
        if (r != null) return list(r.optJSONArray("items"));
        ArrayList<String> out = new ArrayList<>();
        if (csv == null) return out;
        for (String p : csv.split(",")) {
            String t = p.trim();
            if (!t.isEmpty() && !out.contains(t)) out.add(t);
        }
        return out;
    }

    // ------------------------------------------------------------ layout

    /** Layout slider values, always inside the sliders' ranges, with labels. */
    public static final class Layout {
        public float w = 83, h = 40, gap = 50, x, y;
        public String wText = "", hText = "", gapText = "", xText = "", yText = "";
    }

    /**
     * Stored layout values (or the defaults with {@code reset}); x and y default to
     * the camera cutout position given by the caller.
     */
    public static Layout layout(SharedPreferences p, float defaultX, float defaultY, boolean reset) {
        Layout l = new Layout();
        l.x = defaultX;
        l.y = defaultY;
        JSONObject args = Native.obj("default_x", (double) defaultX, "default_y", (double) defaultY, "reset", reset);
        String[] keys = {"overlay_w", "overlay_h", "overlay_gap", "overlay_x", "overlay_y"};
        try {
            for (String k : keys) if (p.contains(k)) args.put(k, (double) p.getFloat(k, 0));
        } catch (Exception ignored) {
            // A setting stored with another type: use the default.
        }
        JSONObject r = Native.run("settings.layout", args);
        if (r == null) {
            if (!reset) {
                l.w = clamp(safeFloat(p, "overlay_w", 83), 0, 200);
                l.h = clamp(safeFloat(p, "overlay_h", 40), 0, 100);
                l.gap = clamp(safeFloat(p, "overlay_gap", 50), 0, 200);
                l.x = clamp(safeFloat(p, "overlay_x", defaultX), -50, 50);
                l.y = clamp(safeFloat(p, "overlay_y", defaultY), 0, 100);
            }
            return l;
        }
        l.w = (float) r.optDouble("overlay_w", 83);
        l.h = (float) r.optDouble("overlay_h", 40);
        l.gap = (float) r.optDouble("overlay_gap", 50);
        l.x = (float) r.optDouble("overlay_x", defaultX);
        l.y = (float) r.optDouble("overlay_y", defaultY);
        l.wText = r.optString("overlay_w_text", "");
        l.hText = r.optString("overlay_h_text", "");
        l.gapText = r.optString("overlay_gap_text", "");
        l.xText = r.optString("overlay_x_text", "");
        l.yText = r.optString("overlay_y_text", "");
        return l;
    }

    private static float safeFloat(SharedPreferences p, String key, float def) {
        try {
            return p.getFloat(key, def);
        } catch (Exception e) {
            return def;
        }
    }

    private static float clamp(float v, float min, float max) {
        if (Float.isNaN(v)) return min;
        return Math.max(min, Math.min(max, v));
    }

    /** One +/- button step for a layout slider; null when the core is missing. */
    public static Float layoutStep(String key, float value, int direction) {
        JSONObject r = Native.run("settings.layout_step",
                Native.obj("key", key, "value", (double) value, "direction", direction));
        return r == null ? null : (float) r.optDouble("value", value);
    }

    // ------------------------------------------------------------ gesture actions
    // (Gesture keys and defaults are GestureCore / gesture.action.)

    /** Label for a stored action ("app:<pkg>" with the app's label when known). */
    public static String actionLabel(String action, String appLabel) {
        JSONObject r = Native.run("settings.action_label", Native.obj("action", action, "app_label", appLabel));
        return r == null ? null : r.optString("label", null);
    }

    /** Checked row in the action picker, or -1 when the core is missing. */
    public static int actionIndex(String action) {
        JSONObject r = Native.run("settings.action_index", Native.obj("action", action));
        return r == null ? -1 : r.optInt("index", 0);
    }

    /** What running an action means: {kind, pkg?, message?}, or null. */
    public static JSONObject action(String action, int sdk) {
        return Native.run("settings.action", Native.obj("action", action, "sdk", sdk));
    }

    // ------------------------------------------------------------ quick cards

    /** Favourite apps for the card and the settings row. */
    public static final class Favorites {
        public ArrayList<String> apps = new ArrayList<>();
        public String csv = "";
        public String summary = "None";
        /** Expanded card height without the status bar, in dp. */
        public int heightDp = 98;
    }

    /**
     * Favourite apps from the stored list (max 8, no duplicates). With
     * {@code installed} (the listed packages that can still be opened) the
     * uninstalled ones are dropped.
     */
    public static Favorites favorites(String csv, List<String> installed) {
        JSONObject args = Native.obj("csv", csv == null ? "" : csv);
        if (installed != null) {
            try {
                args.put("installed", array(installed));
            } catch (Exception ignored) {
            }
        }
        Favorites f = new Favorites();
        JSONObject r = Native.run("settings.favorites", args);
        if (r == null) {
            for (String p : splitList(csv)) {
                if (installed != null && !installed.contains(p)) continue;
                if (f.apps.size() < 8) f.apps.add(p);
            }
            f.csv = String.join(",", f.apps);
            int n = f.apps.size();
            f.summary = n == 0 ? "None" : n + (n == 1 ? " app" : " apps");
            f.heightDp = 30 + Math.max(1, (n + 3) / 4) * 68;
            return f;
        }
        f.apps = list(r.optJSONArray("apps"));
        f.csv = r.optString("csv", "");
        f.summary = r.optString("summary", "None");
        f.heightDp = r.optInt("height_dp", 98);
        return f;
    }

    /** Height of the sliders card without the status bar, in dp. */
    public static int slidersHeightDp() {
        JSONObject r = Native.run("settings.card_height", Native.obj("card", "sliders"));
        return r == null ? 215 : r.optInt("height_dp", 215);
    }

    /**
     * Everything the sliders card shows when it opens, or null.
     * {@code torchStrength} is the current strength, or -1 when unknown.
     */
    public static JSONObject slidersCard(int brightness, int brightnessMax, boolean autoOn, int volume,
                                         int volumeMax, boolean torchOn, int torchStrength, int torchMax, int sdk) {
        return Native.run("settings.sliders_card", Native.obj(
                "brightness", brightness, "brightness_max", brightnessMax, "auto_on", autoOn, "volume", volume,
                "volume_max", volumeMax, "torch_on", torchOn,
                "torch_strength", torchStrength >= 0 ? torchStrength : null, "torch_max", torchMax, "sdk", sdk));
    }

    /**
     * Top of the phone's brightness setting: 255 on most phones, more on some
     * (e.g. 2047). Same check as the core's: bad values give 255, at most 65535.
     */
    public static int brightnessMax(int phoneMax) {
        return phoneMax < 1 ? 255 : Math.min(phoneMax, 65535);
    }

    /** The brightness slider moved: {level, switch_to_manual}. {@code max}: the phone's top level. */
    public static int[] brightnessChange(int value, boolean autoOn, int max) {
        JSONObject r = Native.run("settings.brightness_change", Native.obj("value", value, "auto_on", autoOn,
                "brightness_max", max));
        int fallback = Math.max(1, Math.min(brightnessMax(max), value));
        if (r == null) return new int[]{fallback, autoOn ? 1 : 0};
        return new int[]{r.optInt("level", fallback), r.optBoolean("switch_to_manual", autoOn) ? 1 : 0};
    }

    /** "AUTO ON" / "AUTO OFF". */
    public static String autoLabel(boolean on) {
        JSONObject r = Native.run("settings.auto_brightness", Native.obj("on", on));
        return r == null ? (on ? "AUTO ON" : "AUTO OFF") : r.optString("label", on ? "AUTO ON" : "AUTO OFF");
    }

    /** Media volume level for a slider value. */
    public static int volumeLevel(int value, int max) {
        JSONObject r = Native.run("settings.volume_change", Native.obj("value", value, "max", max));
        return r == null ? Math.max(0, Math.min(max, value)) : r.optInt("level", value);
    }

    /** Camera used as the flashlight. {@code cameras}: [{id, flash, back, levels}]. */
    public static String torchCamera(JSONArray cameras) {
        JSONObject r = Native.run("settings.torch_camera", Native.obj("cameras", cameras));
        if (r == null || r.isNull("id")) return null;
        return r.optString("id", null);
    }

    /**
     * How to set the flashlight: {mode: "none" | "off" | "strength" | "on", level}.
     * {@code released} is false while the slider is being dragged.
     */
    public static JSONObject torchChange(int value, int max, int sdk, boolean released) {
        return Native.run("settings.torch_change",
                Native.obj("value", value, "max", max, "sdk", sdk, "released", released));
    }

    /** How to reach flashlight level {@code level}: {mode: "off" | "strength" | "on", level}. */
    public static JSONObject torchLevel(int level, int max, int sdk) {
        return Native.run("settings.torch_level", Native.obj("level", level, "max", max, "sdk", sdk));
    }

    // ------------------------------------------------------------ notification apps

    /** Setting key of the notification app filter. */
    public static final String NOTIFY_APPS = "notifications_apps";

    /** The filter when it was never set: every app (the core's default, "all" without it). */
    public static String notifyAppsDefault() {
        JSONObject d = defaults();
        String v = d != null ? d.optString(NOTIFY_APPS, null) : null;
        return v != null ? v : "all";
    }

    /**
     * The stored filter, or the default when it was never set. A stored empty one
     * (the user switched every app off) stays empty.
     */
    public static String notifyAppsStored(SharedPreferences p) {
        String v = p.getString(NOTIFY_APPS, null);
        return v != null ? v : notifyAppsDefault();
    }

    /**
     * Stores the default once, on a fresh install, so a new install shows every app's
     * notifications and both processes see the same value. Never changes a stored one.
     */
    public static void seedNotifyApps(SharedPreferences p) {
        if (p != null && !p.contains(NOTIFY_APPS)) p.edit().putString(NOTIFY_APPS, notifyAppsDefault()).apply();
    }

    /** The stored filter as a list ("all" stays in it). */
    public static ArrayList<String> notifyApps(String csv) {
        JSONObject r = Native.run("settings.notify_apps", Native.obj("csv", csv == null ? "" : csv));
        return r != null ? list(r.optJSONArray("apps")) : splitList(csv);
    }

    /** True when notifications of {@code pkg} show in the island. */
    public static boolean notifyAppEnabled(String csv, String pkg) {
        JSONObject r = Native.run("settings.notify_apps", Native.obj("csv", csv == null ? "" : csv, "pkg", pkg));
        if (r != null) return r.optBoolean("enabled", false);
        ArrayList<String> l = splitList(csv);
        return l.contains("all") || l.contains(pkg);
    }

    /** New stored filter after one app's switch; {@code allApps} is every listed app. */
    public static String notifyToggle(String csv, String pkg, boolean enabled, List<String> allApps) {
        JSONObject args = Native.obj("csv", csv == null ? "" : csv, "pkg", pkg, "enabled", enabled);
        try {
            args.put("all_apps", array(allApps));
        } catch (Exception ignored) {
        }
        JSONObject r = Native.run("settings.notify_apps_toggle", args);
        if (r != null) return r.optString("csv", csv);
        ArrayList<String> l = splitList(csv);
        if (l.contains("all")) {
            // Every app was on: keep the others on when one is switched off.
            if (enabled) return csv;
            l = new ArrayList<>(allApps != null ? allApps : new ArrayList<>());
        }
        l.remove(pkg);
        if (enabled) l.add(pkg);
        return String.join(",", l);
    }

    /** The "select all" menu: {enabled, csv}; null when the core is missing. */
    public static JSONObject notifyToggleAll(String csv, List<String> allApps) {
        JSONObject args = Native.obj("csv", csv == null ? "" : csv);
        try {
            args.put("all_apps", array(allApps));
        } catch (Exception ignored) {
        }
        return Native.run("settings.notify_apps_toggle_all", args);
    }

    // ------------------------------------------------------------ permissions

    /** What the main screen asks for when it opens: {open_permissions, request[]}. */
    public static JSONObject onboarding(boolean freshStart, boolean notificationAccess, int sdk,
                                        boolean postNotifications, boolean bluetoothConnect) {
        return Native.run("settings.onboarding", Native.obj(
                "fresh_start", freshStart, "notification_access", notificationAccess, "sdk", sdk,
                "post_notifications", postNotifications, "bluetooth_connect", bluetoothConnect));
    }

    /**
     * A permission row or the enable card was tapped. Returns the action:
     * "already", "guide_restricted", "open" or "request"; null when the core is missing.
     */
    public static JSONObject permissionTap(String item, boolean granted, int sdk) {
        return Native.run("settings.permission_tap", Native.obj("item", item, "granted", granted, "sdk", sdk));
    }

    /** The permission screen's checks and whether it is done, or null. */
    public static JSONObject permissionScreen(boolean notificationAccess, boolean recordAudio,
                                              boolean audioAnswered, boolean storage, int sdk) {
        return Native.run("settings.permission_screen", Native.obj(
                "notification_access", notificationAccess, "record_audio", recordAudio,
                "audio_answered", audioAnswered, "storage", storage, "sdk", sdk));
    }

    /** The microphone answer: {audio_answered, open_app_info}, or null. */
    public static JSONObject audioResult(boolean granted, boolean canAskAgain) {
        return Native.run("settings.audio_result", Native.obj("granted", granted, "can_ask_again", canAskAgain));
    }

    /** True when the accessibility service is in the system's enabled list. */
    public static boolean serviceEnabled(String enabledServices, String pkg, String cls) {
        if (enabledServices == null) return false;
        JSONObject r = Native.run("settings.service_enabled",
                Native.obj("enabled_services", enabledServices, "package", pkg, "class", cls));
        if (r != null) return r.optBoolean("enabled", false);
        String service = pkg + "/" + cls;
        for (String s : enabledServices.split(":")) {
            if (s.equalsIgnoreCase(service)) return true;
        }
        return false;
    }
}
