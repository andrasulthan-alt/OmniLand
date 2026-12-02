package com.theglitchh.NothingLand.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Typed calls to the Rust core's "notify.*" operations (rust/core/src/notify.rs).
 * Every method returns null (or -1) when the core is unavailable, so callers keep
 * a simple fallback.
 */
public final class NotifyCore {
    private NotifyCore() {
    }

    /** Title and text as the shade shows them. */
    public static final class Content {
        public final String title, body, fingerprint;

        Content(JSONObject o) {
            title = o.optString("title", "");
            body = o.optString("body", "");
            fingerprint = o.optString("fingerprint", "");
        }
    }

    /** @param extras the notification's text fields (see NotiService.contentExtras). */
    public static Content content(JSONObject extras) {
        JSONObject o = Native.run("notify.content", Native.obj("extras", extras));
        return o == null ? null : new Content(o);
    }

    /** What to do with a posted normal notification. */
    public static final class Posted {
        public static final String HIDE = "hide", SKIP = "skip", SHOW = "show";
        public final String action, reason, fingerprint, title, body, publicTitle, publicBody;
        public final boolean silent, redact;
        public final List<String> hideKeys = new ArrayList<>();

        Posted(JSONObject o) {
            action = o.optString("action", HIDE);
            reason = o.optString("reason", "");
            fingerprint = o.optString("fingerprint", "");
            title = o.optString("title", "");
            body = o.optString("body", "");
            publicTitle = o.isNull("public_title") ? null : o.optString("public_title", null);
            publicBody = o.isNull("public_body") ? null : o.optString("public_body", null);
            silent = o.optBoolean("silent", false);
            redact = o.optBoolean("redact", false);
            JSONArray keys = o.optJSONArray("hide_keys");
            if (keys != null) {
                for (int i = 0; i < keys.length(); i++) {
                    String k = keys.optString(i, null);
                    if (k != null) hideKeys.add(k);
                }
            }
        }

        /** Used when the core is unavailable: plain text, no filters but the basic ones. */
        public static Posted fallback(boolean hide, String title, String body, String previous) {
            String fp = title + '\u0000' + body;
            String action = hide ? HIDE : fp.equals(previous) ? SKIP : SHOW;
            return new Posted(Native.obj("action", action, "fingerprint", fp, "title", title, "body", body));
        }
    }

    /** @param args see "notify.posted" in rust/core/src/notify.rs. */
    public static Posted posted(JSONObject args) {
        JSONObject o = Native.run("notify.posted", args);
        return o == null ? null : new Posted(o);
    }

    /** {send content intent, cancel notification} for a tap ("open") or swipe ("close"), or null. */
    public static boolean[] openClose(String action, int flags, boolean hasContentIntent) {
        JSONObject o = Native.run("notify.open_close",
                Native.obj("action", action, "flags", flags, "has_content_intent", hasContentIntent));
        if (o == null) return null;
        return new boolean[]{o.optBoolean("send", false), o.optBoolean("cancel", false)};
    }

    public static final String ACCEPT_REMOVE = "remove", ACCEPT_DROP = "drop",
            ACCEPT_REFRESH = "refresh", ACCEPT_SHOW = "show";

    /** What the plugin does with a ".NOTIFICATION_POSTED" broadcast (one of the ACCEPT_ values). */
    public static String accept(boolean island, String pkg, String apps, String category,
                                String title, String body, boolean silent) {
        JSONObject o = Native.run("notify.accept", Native.obj("island", island, "package", pkg,
                "apps", apps, "category", category, "title", title, "body", body, "silent", silent));
        if (o != null) return o.optString("action", ACCEPT_DROP);
        // Core missing: the pre-core rule, so notifications still show.
        if (!island) return ACCEPT_REMOVE;
        if (!SettingsCore.notifyAppEnabled(apps, pkg)) return ACCEPT_DROP;
        if ("sys".equals(category) || "service".equals(category)) return ACCEPT_DROP;
        return silent ? ACCEPT_REFRESH : ACCEPT_SHOW;
    }

    /** Text to draw, with lock screen redaction applied. */
    public static final class Shown {
        public final boolean hidden;
        public final String title, body;

        public Shown(boolean hidden, String title, String body) {
            this.hidden = hidden;
            this.title = title == null ? "" : title;
            this.body = body == null ? "" : body;
        }
    }

    public static Shown shown(String title, String body, boolean redact, boolean locked,
                              String publicTitle, String publicBody, String appName) {
        JSONObject o = Native.run("notify.shown", Native.obj("title", title, "body", body,
                "redact", redact, "locked", locked, "public_title", publicTitle,
                "public_body", publicBody, "app_name", appName));
        if (o == null) return null;
        return new Shown(o.optBoolean("hidden", false), o.optString("title", ""), o.optString("body", ""));
    }

    /** One list entry for find/remove: {key, id}. */
    public static JSONObject item(String key, int id) {
        return Native.obj("key", key, "id", id);
    }

    /** Index of the same notification in items, or -1. */
    public static int find(String key, int id, JSONArray items) {
        JSONObject o = Native.run("notify.find", Native.obj("key", key, "id", id, "items", items));
        return o == null ? -1 : o.optInt("index", -1);
    }

    /** Removal plan: {index to remove, current index afterwards, shown one changed (1/0)}, or null. */
    public static int[] remove(String key, int id, JSONArray items, int current, boolean currentNull) {
        JSONObject o = Native.run("notify.remove", Native.obj("key", key, "id", id, "items", items,
                "current", current, "current_null", currentNull));
        if (o == null) return null;
        return new int[]{o.optInt("index", -1), o.optInt("current", -1), o.optBoolean("changed", false) ? 1 : 0};
    }

    /** {height, image size} of the expanded island in pixels, or null. */
    public static int[] expandedHeight(int contentHeight, int statusBar, int pad, int maxImage) {
        JSONObject o = Native.run("notify.expanded_height", Native.obj("content_height", contentHeight,
                "status_bar", statusBar, "pad", pad, "max_image", maxImage));
        if (o == null) return null;
        return new int[]{o.optInt("height", 300), o.optInt("image", maxImage)};
    }
}
