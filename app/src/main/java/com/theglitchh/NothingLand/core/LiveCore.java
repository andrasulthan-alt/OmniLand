package com.theglitchh.NothingLand.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Typed calls to the Rust core's "live.*" operations (rust/core/src/live.rs):
 * calls, timers, downloads, navigation and hotspot. Without the core, detect,
 * build and view fall back to a small Java version that keeps calls working;
 * the other methods return null (or -1).
 */
public final class LiveCore {
    private LiveCore() {
    }

    /** A string field, or null when missing or JSON null (optString would give "null"). */
    static String str(JSONObject o, String k) {
        return o == null || o.isNull(k) ? null : o.optString(k, null);
    }

    /** Live activity type of a notification. */
    public static final class Detect {
        /** "call", "nav", "hotspot", "timer", "progress", or null for a normal notification. */
        public final String type;
        /** Java should inflate the app's own views and pass their text to build(). */
        public final boolean readViews;

        Detect(JSONObject o) {
            type = str(o, "type");
            readViews = o.optBoolean("read_views", false);
        }

        Detect(String type) {
            this.type = type;
            readViews = false;
        }
    }

    private static final int FLAG_ONGOING_EVENT = 0x2;

    /** @param args see "live.detect" in rust/core/src/live.rs. */
    public static Detect detect(JSONObject args) {
        JSONObject o = Native.run("live.detect", args);
        if (o != null) return new Detect(o);
        // Core missing: only calls (ringing with a full screen intent, or ongoing).
        if (args == null) return null;
        JSONObject prefs = args.optJSONObject("prefs");
        if (prefs != null && (!prefs.optBoolean("enabled", true) || !prefs.optBoolean("calls", true))) {
            return new Detect((String) null);
        }
        boolean call = "call".equals(str(args, "category"))
                && ((args.optInt("flags", 0) & FLAG_ONGOING_EVENT) != 0 || args.optBoolean("full_screen", false));
        return new Detect(call ? "call" : null);
    }

    /** One island button: where its action comes from and its label. */
    public static final class Button {
        /** "answer", "decline", "hang_up" (CallStyle intents) or "action". */
        public final String source;
        /** Index into Notification.actions when source is "action". */
        public final int index;
        public final String label;

        Button(JSONObject o) {
            source = o.optString("source", "");
            index = o.optInt("index", -1);
            label = o.optString("label", "");
        }
    }

    /** What the island shows for a live activity (the ".LIVE_POSTED" payload). */
    public static final class Built {
        public final String title, timeText;
        public final boolean personIcon, chrono, countdown, incoming;
        public final long when;
        public final List<Button> buttons = new ArrayList<>();

        Built(JSONObject o) {
            title = o.optString("title", "");
            timeText = str(o, "time_text");
            personIcon = o.optBoolean("person_icon", false);
            chrono = o.optBoolean("chrono", false);
            countdown = o.optBoolean("countdown", false);
            incoming = o.optBoolean("incoming", false);
            when = o.optLong("when", System.currentTimeMillis());
            JSONArray b = o.optJSONArray("buttons");
            if (b != null) {
                for (int i = 0; i < b.length(); i++) {
                    JSONObject x = b.optJSONObject(i);
                    if (x != null) buttons.add(new Button(x));
                }
            }
        }
    }

    /** @param args see "live.build" in rust/core/src/live.rs. */
    public static Built build(JSONObject args) {
        JSONObject o = Native.run("live.build", args);
        if (o != null) return new Built(o);
        return args == null || !"call".equals(str(args, "type")) ? null : new Built(callFallback(args));
    }

    /** Core missing: a call with the standard call buttons, else its first two buttons. */
    static JSONObject callFallback(JSONObject a) {
        String title = a.optString("title", "").trim();
        if (title.isEmpty()) title = a.optString("person_name", "").trim();
        boolean chrono = a.optBoolean("chrono", false);
        int callType = a.optInt("call_type", 0);
        boolean incoming = callType == 1 || callType == 3
                || (callType != 2 && !chrono && (a.optBoolean("full_screen", false)
                || a.optBoolean("has_answer_intent", false)));
        JSONArray buttons = new JSONArray();
        if (incoming) {
            if (a.optBoolean("has_decline_intent", false)) buttons.put(Native.obj("source", "decline", "label", "Decline"));
            else if (a.optBoolean("has_hang_up_intent", false)) buttons.put(Native.obj("source", "hang_up", "label", "Decline"));
            if (a.optBoolean("has_answer_intent", false)) buttons.put(Native.obj("source", "answer", "label", "Answer"));
        } else if (a.optBoolean("has_hang_up_intent", false)) {
            buttons.put(Native.obj("source", "hang_up", "label", "Hang up"));
        }
        JSONArray actions = a.optJSONArray("actions");
        if (buttons.length() == 0 && actions != null) {
            for (int i = 0; i < actions.length() && buttons.length() < 2; i++) {
                String l = actions.isNull(i) ? null : actions.optString(i, null);
                if (l != null) buttons.put(Native.obj("source", "action", "index", i, "label", l));
            }
        }
        boolean personIcon = !a.optBoolean("has_large_icon", false) && a.optBoolean("has_person_icon", false);
        return Native.obj("title", title, "person_icon", personIcon, "when", a.optLong("when", 0),
                "chrono", chrono, "countdown", a.optBoolean("countdown", false), "incoming", incoming,
                "buttons", buttons);
    }

    /** One entry for find(): {key, package, id}. */
    public static JSONObject item(String key, String pkg, int id) {
        return Native.obj("key", key, "package", pkg, "id", id);
    }

    /** Index of the same notification in items, or -1. */
    public static int find(String key, String pkg, int id, JSONArray items) {
        JSONObject o = Native.run("live.find", Native.obj("key", key, "package", pkg, "id", id, "items", items));
        return o == null ? -1 : o.optInt("index", -1);
    }

    /** What the plugin does after its list changed. */
    public static final class Refresh {
        public final int current;
        public final boolean enqueue, promote, update, expand, collapse, resize, dequeue;
        public final long dequeueDelayMs;

        Refresh(JSONObject o) {
            current = o.optInt("current", -1);
            enqueue = o.optBoolean("enqueue", false);
            promote = o.optBoolean("promote", false);
            update = o.optBoolean("update", false);
            expand = o.optBoolean("expand", false);
            collapse = o.optBoolean("collapse", false);
            resize = o.optBoolean("resize", false);
            dequeue = o.optBoolean("dequeue", false);
            dequeueDelayMs = o.optLong("dequeue_delay_ms", 0);
        }
    }

    /**
     * @param items    [{type, incoming}], newest first
     * @param previous the activity shown before the change ({type, incoming}) or null
     */
    public static Refresh refresh(JSONArray items, JSONObject previous, boolean queued, boolean expanded, boolean bound) {
        JSONObject o = Native.run("live.refresh", Native.obj("items", items, "previous", previous,
                "queued", queued, "expanded", expanded, "bound", bound));
        return o == null ? null : new Refresh(o);
    }

    /** One drawn call button. */
    public static final class ViewButton {
        public final int index, bg, fg;
        public final String text;

        ViewButton(JSONObject o) {
            index = o.optInt("index", 0);
            text = o.optString("text", "");
            bg = o.optInt("bg", 0xFFD71921);
            fg = o.optInt("fg", 0xFFFFFFFF);
        }
    }

    /** Everything updateViews draws. */
    public static final class View {
        public final String title, body, shortText, icon, panelIcon;
        public final boolean showTime, countdown, iconTint, sticky;
        public final boolean progressVisible, progressIndeterminate;
        public final int progressMax, progressValue, panelDp;
        public final long base;
        public final List<ViewButton> buttons = new ArrayList<>();

        View(JSONObject o) {
            title = o.optString("title", "");
            body = o.optString("body", "");
            shortText = o.optString("short_text", "");
            icon = o.optString("icon", "app");
            panelIcon = o.optString("panel_icon", "app");
            showTime = o.optBoolean("show_time", false);
            countdown = o.optBoolean("countdown", false);
            iconTint = o.optBoolean("icon_tint", false);
            sticky = o.optBoolean("sticky", false);
            base = o.optLong("base", 0);
            panelDp = o.optInt("panel_dp", 84);
            JSONObject p = o.optJSONObject("progress");
            progressVisible = p != null && p.optBoolean("visible", false);
            progressIndeterminate = p == null || p.optBoolean("indeterminate", true);
            progressMax = p == null ? 0 : p.optInt("max", 0);
            progressValue = p == null ? 0 : p.optInt("value", 0);
            JSONArray b = o.optJSONArray("buttons");
            if (b != null) {
                for (int i = 0; i < b.length(); i++) {
                    JSONObject x = b.optJSONObject(i);
                    if (x != null) buttons.add(new ViewButton(x));
                }
            }
        }
    }

    /** @param args see "live.view" in rust/core/src/live.rs. */
    public static View view(JSONObject args) {
        JSONObject o = Native.run("live.view", args);
        if (o != null) return new View(o);
        return args == null ? null : new View(viewFallback(args));
    }

    /** Core missing: title, live time and (for calls) the buttons; no app quirks. */
    static JSONObject viewFallback(JSONObject a) {
        boolean call = "call".equals(str(a, "type"));
        boolean incoming = a.optBoolean("incoming", false);
        String title = a.optString("title", "").trim();
        if (title.isEmpty()) title = a.optString("app_label", "").trim();
        boolean showTime = a.optBoolean("chrono", false) && !(call && incoming);
        long now = a.optLong("now", 0);
        long base = a.optLong("elapsed", 0) + (a.optLong("when", now) - now);
        JSONArray buttons = new JSONArray();
        JSONArray labels = a.optJSONArray("actions");
        if (call && labels != null) {
            for (int i = 0; i < labels.length() && i < 2; i++) {
                String l = labels.optString(i, "");
                String lower = l.toLowerCase(Locale.ROOT);
                boolean positive = lower.contains("answer") || lower.contains("accept");
                buttons.put(Native.obj("index", i, "text", l.toUpperCase(Locale.ROOT),
                        "bg", positive ? 0xFFFFFFFF : 0xFFD71921, "fg", positive ? 0xFF000000 : 0xFFFFFFFF));
            }
        }
        boolean small = a.optBoolean("has_small", false);
        return Native.obj("title", title, "body", a.optString("text", ""), "show_time", showTime, "base", base,
                "countdown", a.optBoolean("countdown", false), "short_text", showTime ? "" : title,
                "buttons", buttons, "icon", small ? "small" : "app", "icon_tint", small,
                "panel_icon", a.optBoolean("has_app", false) ? "app" : "small",
                "panel_dp", 84 + (buttons.length() > 0 ? 60 : 0), "sticky", call && incoming);
    }
}
