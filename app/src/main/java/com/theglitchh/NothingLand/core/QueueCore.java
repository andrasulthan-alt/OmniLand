package com.theglitchh.NothingLand.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Which plugin owns the island, from the Rust core (rust/core/src/queue.rs).
 * Java keeps the plugin objects; these methods work on their IDs and update the
 * queue list in place. The first ID in the queue owns the island.
 */
public final class QueueCore {
    private QueueCore() {
    }

    /** Adds a plugin; it takes over when it outranks the bound one. False when already queued. */
    public static boolean enqueue(List<String> queue, String id, String boundId, List<String> order) {
        JSONObject r = Native.run("queue.enqueue", Native.obj("queue", array(queue), "id", id,
                "bound", boundId, "order", array(order)));
        if (r == null) {
            if (id == null || queue.contains(id)) return false;
            queue.add(id);
            return true;
        }
        if (!r.optBoolean("changed")) return false;
        replace(queue, r.optJSONArray("queue"));
        return true;
    }

    public static final class Dequeued {
        /** False when the plugin wasn't queued (nothing to do). */
        public final boolean changed;
        /** True when the bound plugin left: unbind it before binding the next. */
        public final boolean unbind;

        Dequeued(boolean changed, boolean unbind) {
            this.changed = changed;
            this.unbind = unbind;
        }
    }

    public static Dequeued dequeue(List<String> queue, String id, String boundId) {
        JSONObject r = Native.run("queue.dequeue", Native.obj("queue", array(queue), "id", id, "bound", boundId));
        if (r == null) {
            boolean removed = queue.remove(id);
            return new Dequeued(removed, removed && id != null && id.equals(boundId));
        }
        if (!r.optBoolean("changed")) return new Dequeued(false, false);
        replace(queue, r.optJSONArray("queue"));
        return new Dequeued(true, r.optBoolean("unbind"));
    }

    /** Moves a queued plugin to the front. False when it wasn't queued (stale bubble). */
    public static boolean promote(List<String> queue, String id) {
        JSONObject r = Native.run("queue.promote", Native.obj("queue", array(queue), "id", id));
        if (r == null) {
            if (!queue.remove(id)) return false;
            queue.add(0, id);
            return true;
        }
        if (r.optBoolean("stale")) return false;
        replace(queue, r.optJSONArray("queue"));
        return true;
    }

    public static final String CLOSE = "close";
    public static final String KEEP = "keep";
    public static final String SWITCH = "switch";

    public static final class Bind {
        /** {@link #CLOSE}, {@link #KEEP} or {@link #SWITCH}. */
        public final String action;
        /** Plugin to bind (switch) or the one already bound (keep). */
        public final String id;
        /** Unbind the bound plugin first. */
        public final boolean unbind;

        Bind(String action, String id, boolean unbind) {
            this.action = action;
            this.id = id;
            this.unbind = unbind;
        }
    }

    /**
     * What the island should show now. IDs not in {@code known} are dropped from the
     * queue so a missing plugin can't block the island.
     */
    public static Bind bind(List<String> queue, String boundId, List<String> known) {
        JSONObject r = Native.run("queue.bind", Native.obj("queue", array(queue), "bound", boundId,
                "known", array(known)));
        if (r != null && r.has("action")) {
            replace(queue, r.optJSONArray("queue"));
            String id = r.isNull("id") ? null : r.optString("id", null);
            return new Bind(r.optString("action", CLOSE), id, r.optBoolean("unbind"));
        }
        if (queue.isEmpty()) return new Bind(CLOSE, null, boundId != null);
        String front = queue.get(0);
        if (front.equals(boundId)) return new Bind(KEEP, front, false);
        return new Bind(SWITCH, front, boundId != null);
    }

    /** Waiting plugins to ask for a bubble icon, in order; empty when the bubble stays hidden. */
    public static List<String> bubbleCandidates(List<String> queue, boolean visible, boolean expanded,
                                                boolean splitBubble) {
        JSONObject r = Native.run("queue.bubble", Native.obj("queue", array(queue), "visible", visible,
                "expanded", expanded, "split_bubble", splitBubble));
        List<String> out = new ArrayList<>();
        if (r == null) {
            // No core: same rule, everything waiting behind the shown plugin.
            if (visible && !expanded && splitBubble && queue != null && queue.size() >= 2) {
                out.addAll(queue.subList(1, queue.size()));
            }
            return out;
        }
        JSONArray c = r.optJSONArray("candidates");
        if (c != null) for (int i = 0; i < c.length(); i++) out.add(c.optString(i));
        return out;
    }

    private static JSONArray array(List<String> list) {
        JSONArray a = new JSONArray();
        if (list != null) for (String s : list) a.put(s);
        return a;
    }

    private static void replace(List<String> queue, JSONArray from) {
        if (from == null) return;
        queue.clear();
        for (int i = 0; i < from.length(); i++) queue.add(from.optString(i));
    }
}
