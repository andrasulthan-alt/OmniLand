package com.theglitchh.NothingLand.services;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Chronometer;
import android.widget.FrameLayout;
import android.widget.RemoteViews;
import android.widget.TextView;

import com.theglitchh.NothingLand.core.LiveCore;
import com.theglitchh.NothingLand.core.Native;
import com.theglitchh.NothingLand.core.NotifyCore;
import com.theglitchh.NothingLand.plugins.LiveActivity.LiveActivityPlugin;
import com.theglitchh.NothingLand.utils.Broadcasts;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;


/**
 * Reads notifications and forwards them to the island. Which notifications pop up,
 * which are calls/timers/downloads and what they show is decided by the Rust core
 * ("notify.*" and "live.*"); this class only reads the notification's fields, sends
 * the broadcasts and keeps what Android can't give back later (fingerprints, keys).
 */
public class NotiService extends NotificationListenerService {

    // Notification.CallStyle extras (Android 12+), read by key so older SDKs still compile.
    private static final String EXTRA_CALL_TYPE = "android.callType";
    private static final String EXTRA_ANSWER_INTENT = "android.answerIntent";
    private static final String EXTRA_DECLINE_INTENT = "android.declineIntent";
    private static final String EXTRA_HANG_UP_INTENT = "android.hangUpIntent";
    private static final String EXTRA_CALL_PERSON = "android.callPerson";
    private static final String EXTRA_IS_GROUP_CONVERSATION = "android.isGroupConversation";

    /** Longest view text passed to the core when looking for a timer's time. */
    private static final int MAX_VIEW_TEXT = 32;

    @Override
    public void onCreate() {
        super.onCreate();
        IntentFilter filter = new IntentFilter(getPackageName() + ".ACTION_OPEN_CLOSE");
        filter.addAction(getPackageName() + ".ACTION_CLOSE");
        filter.addAction(getPackageName() + Broadcasts.RESYNC);
        Broadcasts.register(this, receiver, filter);
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        // Remember what is already in the shade, so a re-post of an old notification
        // (common after Samsung restarts the listener) doesn't pop up again, and group
        // summaries know their children.
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active != null) {
                for (StatusBarNotification sbn : active) {
                    if (sbn == null) continue;
                    track(sbn);
                    try {
                        NotifyCore.Content c = NotifyCore.content(contentExtras(sbn.getNotification()));
                        if (c != null) seen.put(sbn.getKey(), c.fingerprint);
                    } catch (Exception ignored) {
                    }
                }
            }
        } catch (Exception ignored) {
        }
        // Media sessions can only be read once notification access is active, so let
        // the island (re)attach now instead of waiting for the next restart.
        Broadcasts.send(this, Broadcasts.internal(this, Broadcasts.LISTENER_CONNECTED));
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        // Samsung and others drop the listener (updates, memory pressure); without
        // asking to be bound again, the island would stop getting notifications and
        // calls until the next reboot.
        try {
            requestRebind(new ComponentName(this, NotiService.class));
        } catch (Exception ignored) {
        }
    }

    /** Every notification in the shade, by key (also those the island doesn't show). */
    private final ArrayList<StatusBarNotification> notifications = new ArrayList<>();
    /**
     * Fingerprint (title + text) last seen per key, so re-posts with the same text
     * don't pop up again. The core compares; the state lives here because the core
     * keeps none between calls.
     */
    private final HashMap<String, String> seen = new HashMap<>();
    /** Keys currently in the island's notification list, oldest first (resent after a rebuild). */
    private final LinkedHashSet<String> islandKeys = new LinkedHashSet<>();

    @Override
    public void onDestroy() {
        super.onDestroy();
        Broadcasts.unregister(this, receiver);
    }

    private void track(StatusBarNotification sbn) {
        notifications.removeIf(x -> x.getKey().equals(sbn.getKey()));
        notifications.add(sbn);
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        super.onNotificationPosted(sbn);
        if (sbn == null) return;
        try {
            track(sbn);
            JSONObject[] args = new JSONObject[1];
            LiveCore.Detect d = liveType(sbn, args);
            if (d != null) {
                // It was a normal notification before (same key): drop that copy from the island.
                seen.remove(sbn.getKey());
                if (islandKeys.remove(sbn.getKey())) hideFromIsland(sbn);
                sendLiveActivity(sbn, d, args[0]);
                return;
            }
            postToIsland(sbn, false);
        } catch (Exception e) {
            Log.w("NotiService", "Could not forward notification " + sbn.getKey(), e);
        }
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        super.onNotificationRemoved(sbn);
        if (sbn == null) return;
        Intent intent = new Intent(getPackageName() + ".NOTIFICATION_REMOVED");
        intent.putExtra("id", sbn.getId());
        intent.putExtra("key", sbn.getKey());
        intent.putExtra("package_name", sbn.getPackageName());
        notifications.removeIf(x -> x.getKey().equals(sbn.getKey()));
        seen.remove(sbn.getKey());
        islandKeys.remove(sbn.getKey());
        Broadcasts.send(this, intent);
    }

    // ---------------------------------------------------------------- normal notifications

    /**
     * Sends a normal notification to the island. Notifications the island shouldn't pop up
     * for (ongoing, media, silent, group summaries, ...) are still announced with
     * "island" = false, so an older copy in the island and a finished live activity with
     * the same key (e.g. "Download complete") are removed.
     */
    private void postToIsland(StatusBarNotification sbn, boolean resync) {
        Notification n = sbn.getNotification();
        String key = sbn.getKey();
        Intent intent = new Intent(getPackageName() + ".NOTIFICATION_POSTED");
        intent.putExtra("package_name", sbn.getPackageName());
        intent.putExtra("id", sbn.getId());
        intent.putExtra("key", key);

        Ranking ranking = ranking(sbn);
        NotifyCore.Posted p = NotifyCore.posted(Native.obj(
                "key", key,
                "package", sbn.getPackageName(),
                "group_key", sbn.getGroupKey(),
                "flags", n.flags,
                "category", n.category,
                "media_session", n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION),
                "extras", contentExtras(n),
                "ranking", rankingArgs(ranking),
                "previous", seen.get(key),
                "resync", resync,
                "others", others(),
                "privacy", privacyArgs(n, ranking)));
        if (p == null) {
            // Core unavailable: plain title and text, nothing permanent.
            String t = text(n.extras, Notification.EXTRA_TITLE);
            String b = text(n.extras, Notification.EXTRA_TEXT);
            boolean hide = (t.isEmpty() && b.isEmpty())
                    || (n.flags & (Notification.FLAG_ONGOING_EVENT | Notification.FLAG_FOREGROUND_SERVICE)) != 0;
            p = NotifyCore.Posted.fallback(hide, t, b, resync ? null : seen.get(key));
        }
        if (NotifyCore.Posted.HIDE.equals(p.action)) {
            seen.remove(key);
            islandKeys.remove(key);
            intent.putExtra("island", false);
            Broadcasts.send(this, intent);
            return;
        }
        seen.put(key, p.fingerprint);
        if (!NotifyCore.Posted.SHOW.equals(p.action)) return; // same text as before

        intent.putExtra("island", true);
        intent.putExtra("silent", p.silent);
        intent.putExtra("time", sbn.getPostTime());
        Icon large = n.getLargeIcon();
        if (large == null) large = senderIcon(n.extras);
        intent.putExtra("icon_large", large);
        intent.putExtra("icon_small", n.getSmallIcon());
        intent.putExtra("category", n.category);
        intent.putExtra("title", p.title);
        intent.putExtra("body", p.body);
        intent.putExtra("redact", p.redact);
        if (p.publicTitle != null) intent.putExtra("public_title", p.publicTitle);
        if (p.publicBody != null) intent.putExtra("public_body", p.publicBody);

        if (!p.silent) {
            islandKeys.remove(key);
            islandKeys.add(key);
        }
        // A conversation's child arrived: its group summary ("2 new messages") is a duplicate.
        for (String k : p.hideKeys) {
            StatusBarNotification x = tracked(k);
            if (x != null && islandKeys.remove(k)) hideFromIsland(x);
        }
        safeSend(intent);
    }

    private StatusBarNotification tracked(String key) {
        for (StatusBarNotification x : notifications) {
            if (x.getKey().equals(key)) return x;
        }
        return null;
    }

    /** The other notifications in the shade, for group summary checks. */
    private JSONArray others() {
        JSONArray a = new JSONArray();
        for (StatusBarNotification x : notifications) {
            a.put(Native.obj("key", x.getKey(), "group_key", x.getGroupKey(),
                    "flags", x.getNotification().flags, "in_island", islandKeys.contains(x.getKey())));
        }
        return a;
    }

    private Ranking ranking(StatusBarNotification sbn) {
        try {
            RankingMap map = getCurrentRanking();
            Ranking r = new Ranking();
            if (map != null && map.getRanking(sbn.getKey(), r)) return r;
        } catch (Exception ignored) {
        }
        return null;
    }

    /** Do Not Disturb, importance and paused-app state, or null when unknown. */
    private static JSONObject rankingArgs(Ranking r) {
        if (r == null) return null;
        try {
            boolean suspended = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && r.isSuspended();
            return Native.obj("matches_filter", r.matchesInterruptionFilter(),
                    "importance", r.getImportance(), "suspended", suspended);
        } catch (Exception e) {
            return null;
        }
    }

    /** Lock screen settings for the core's redaction choice. */
    private JSONObject privacyArgs(Notification n, Ranking r) {
        Integer channelVisibility = null;
        try {
            NotificationChannel channel = r == null ? null : r.getChannel();
            if (channel != null) channelVisibility = channel.getLockscreenVisibility();
        } catch (Exception ignored) {
        }
        JSONObject pub = null;
        if (n.publicVersion != null) {
            try {
                pub = contentExtras(n.publicVersion);
            } catch (Exception ignored) {
            }
        }
        return Native.obj("visibility", n.visibility,
                "channel_visibility", channelVisibility,
                "show_on_lock", secureInt("lock_screen_show_notifications", 1) != 0,
                "allow_private", secureInt("lock_screen_allow_private_notifications", 1) != 0,
                "public", pub);
    }

    /** Tells only the notification plugin to drop a notification it shows. */
    private void hideFromIsland(StatusBarNotification sbn) {
        Intent hide = Broadcasts.internal(this, ".NOTIFICATION_HIDE");
        hide.putExtra("id", sbn.getId());
        hide.putExtra("key", sbn.getKey());
        hide.putExtra("package_name", sbn.getPackageName());
        Broadcasts.send(this, hide);
    }

    /** Sends, and retries without the pictures when they make the broadcast too large. */
    private void safeSend(Intent intent) {
        try {
            Broadcasts.send(this, intent);
        } catch (RuntimeException e) {
            intent.removeExtra("icon_large");
            intent.removeExtra("icon_small");
            try {
                Broadcasts.send(this, intent);
            } catch (RuntimeException e2) {
                Log.w("NotiService", "Could not send " + intent.getAction(), e2);
            }
        }
    }

    /**
     * The text fields the core picks the shown title and text from (see
     * "notify.content"): plain and big text, MessagingStyle's last message, inbox
     * lines, summary and ticker.
     */
    private static JSONObject contentExtras(Notification n) {
        Bundle e = n.extras;
        JSONObject o = Native.obj(
                "title", text(e, Notification.EXTRA_TITLE),
                "title_big", text(e, Notification.EXTRA_TITLE_BIG),
                "conversation_title", text(e, Notification.EXTRA_CONVERSATION_TITLE),
                "is_group_conversation", e != null && e.getBoolean(EXTRA_IS_GROUP_CONVERSATION, false),
                "big_text", text(e, Notification.EXTRA_BIG_TEXT),
                "text", text(e, Notification.EXTRA_TEXT),
                "summary_text", text(e, Notification.EXTRA_SUMMARY_TEXT),
                "ticker", n.tickerText == null ? "" : n.tickerText.toString());
        try {
            CharSequence[] lines = e == null ? null : e.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
            if (lines != null) {
                JSONArray a = new JSONArray();
                for (CharSequence l : lines) a.put(l == null ? "" : l.toString());
                o.put("text_lines", a);
            }
        } catch (Exception ignored) {
        }
        Bundle last = lastMessage(e);
        if (last != null) {
            try {
                o.put("messages", new JSONArray().put(Native.obj(
                        "text", text(last, "text"),
                        "sender", text(last, "sender"),
                        "sender_person", personName(last))));
            } catch (JSONException ignored) {
            }
        }
        return o;
    }

    private static Bundle lastMessage(Bundle e) {
        if (e == null) return null;
        try {
            Parcelable[] messages = e.getParcelableArray(Notification.EXTRA_MESSAGES);
            if (messages == null || messages.length == 0) return null;
            Parcelable p = messages[messages.length - 1];
            return p instanceof Bundle ? (Bundle) p : null;
        } catch (Exception ex) {
            return null;
        }
    }

    private static String personName(Bundle message) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return "";
        try {
            Object p = message.getParcelable("sender_person");
            if (p instanceof android.app.Person && ((android.app.Person) p).getName() != null) {
                return ((android.app.Person) p).getName().toString().trim();
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    /** The chat partner's picture when the app sets no large icon (Android 11+ conversations). */
    private static Icon senderIcon(Bundle e) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null;
        Bundle last = lastMessage(e);
        if (last == null) return null;
        try {
            Object p = last.getParcelable("sender_person");
            if (p instanceof android.app.Person) return ((android.app.Person) p).getIcon();
        } catch (Exception ignored) {
        }
        return null;
    }

    private int secureInt(String name, int def) {
        try {
            return Settings.Secure.getInt(getContentResolver(), name, def);
        } catch (Exception e) {
            return def;
        }
    }

    // ---------------------------------------------------------------- live activities

    /** The fields "live.detect" and "live.build" decide from. */
    private JSONObject liveArgs(StatusBarNotification sbn) throws JSONException {
        SharedPreferences prefs = getSharedPreferences(getPackageName(), MODE_PRIVATE);
        Notification n = sbn.getNotification();
        Bundle e = n.extras;
        JSONObject a = Native.obj(
                "package", sbn.getPackageName(),
                "category", n.category,
                // Google Clock's running timer is not "ongoing"; its channel ("Timers") tells.
                "channel", n.getChannelId() != null ? n.getChannelId() : "",
                "flags", n.flags,
                "chrono", e.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false),
                "countdown", e.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, false),
                "full_screen", n.fullScreenIntent != null,
                "has_answer_intent", e.getParcelable(EXTRA_ANSWER_INTENT) instanceof PendingIntent,
                "has_decline_intent", e.getParcelable(EXTRA_DECLINE_INTENT) instanceof PendingIntent,
                "has_hang_up_intent", e.getParcelable(EXTRA_HANG_UP_INTENT) instanceof PendingIntent,
                "actions", actionLabels(n),
                "title", text(e, Notification.EXTRA_TITLE),
                "text", text(e, Notification.EXTRA_TEXT),
                "when", n.when,
                "progress_max", e.getInt(Notification.EXTRA_PROGRESS_MAX, 0),
                "indeterminate", e.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false),
                "prefs", Native.obj(
                        "enabled", prefs.getBoolean("LiveActivityPlugin_enabled", true),
                        "calls", prefs.getBoolean(LiveActivityPlugin.PREF_CALLS, true),
                        "timers", prefs.getBoolean(LiveActivityPlugin.PREF_TIMERS, true),
                        "progress", prefs.getBoolean(LiveActivityPlugin.PREF_PROGRESS, true),
                        "nav", prefs.getBoolean(LiveActivityPlugin.PREF_NAV, true),
                        "hotspot", prefs.getBoolean(LiveActivityPlugin.PREF_HOTSPOT, true)));
        if (e.containsKey(EXTRA_CALL_TYPE)) a.put("call_type", e.getInt(EXTRA_CALL_TYPE, 0));
        return a;
    }

    /** Button labels in order; null for a button the island can't use. */
    private static JSONArray actionLabels(Notification n) {
        JSONArray a = new JSONArray();
        if (n.actions == null) return a;
        for (Notification.Action x : n.actions) {
            boolean usable = x != null && x.actionIntent != null && x.title != null;
            a.put(usable ? x.title.toString() : JSONObject.NULL);
        }
        return a;
    }

    private static String text(Bundle e, String key) {
        if (e == null) return "";
        try {
            CharSequence cs = e.getCharSequence(key);
            return cs == null ? "" : cs.toString().trim();
        } catch (Exception ex) {
            return "";
        }
    }

    private void sendLiveActivity(StatusBarNotification sbn, LiveCore.Detect type, JSONObject args) throws JSONException {
        Notification n = sbn.getNotification();
        Bundle e = n.extras;
        android.app.Person person = null;
        if (LiveActivityPlugin.TYPE_CALL.equals(type.type) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // CallStyle keeps the caller in a Person.
            try {
                Object p = e.getParcelable(EXTRA_CALL_PERSON);
                if (p instanceof android.app.Person) person = (android.app.Person) p;
            } catch (Exception ignored) {
            }
        }
        Icon large = n.getLargeIcon();
        Icon personIcon = person != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ? person.getIcon() : null;
        args.put("type", type.type);
        args.put("person_name", person != null && person.getName() != null ? person.getName().toString() : "");
        args.put("has_large_icon", large != null);
        args.put("has_person_icon", personIcon != null);
        args.put("now", System.currentTimeMillis());
        args.put("elapsed", SystemClock.elapsedRealtime());
        // Samsung Clock and Google Clock draw their timer/stopwatch in their own view.
        if (type.readViews) args.put("views", viewClocks(n));

        LiveCore.Built b = LiveCore.build(args);
        if (b == null) return; // core unavailable: no live activity

        Intent intent = new Intent(getPackageName() + ".LIVE_POSTED");
        intent.putExtra("live_type", type.type);
        intent.putExtra("package_name", sbn.getPackageName());
        intent.putExtra("id", sbn.getId());
        intent.putExtra("key", sbn.getKey());
        intent.putExtra("title", b.title);
        intent.putExtra("body", text(e, Notification.EXTRA_TEXT));
        intent.putExtra("subtext", text(e, Notification.EXTRA_SUB_TEXT));
        if (b.timeText != null) intent.putExtra("time_text", b.timeText);
        intent.putExtra("when", b.when);
        intent.putExtra("chrono", b.chrono);
        intent.putExtra("countdown", b.countdown);
        intent.putExtra("progress", e.getInt(Notification.EXTRA_PROGRESS, 0));
        intent.putExtra("progress_max", e.getInt(Notification.EXTRA_PROGRESS_MAX, 0));
        intent.putExtra("indeterminate", e.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false));
        intent.putExtra("icon_small", n.getSmallIcon());
        intent.putExtra("icon_large", b.personIcon ? personIcon : large);
        if (n.contentIntent != null) intent.putExtra("content_intent", n.contentIntent);
        if (LiveActivityPlugin.TYPE_CALL.equals(type.type)) intent.putExtra("incoming", b.incoming);

        ArrayList<String> titles = new ArrayList<>();
        ArrayList<PendingIntent> intents = new ArrayList<>();
        for (LiveCore.Button btn : b.buttons) {
            PendingIntent pi = buttonIntent(n, btn);
            if (pi == null) continue;
            titles.add(btn.label);
            intents.add(pi);
        }
        intent.putStringArrayListExtra("action_titles", titles);
        intent.putParcelableArrayListExtra("action_intents", intents);
        safeSend(intent);
    }

    private static PendingIntent buttonIntent(Notification n, LiveCore.Button b) {
        String key;
        switch (b.source) {
            case "answer":
                key = EXTRA_ANSWER_INTENT;
                break;
            case "decline":
                key = EXTRA_DECLINE_INTENT;
                break;
            case "hang_up":
                key = EXTRA_HANG_UP_INTENT;
                break;
            case "action":
                if (n.actions == null || b.index < 0 || b.index >= n.actions.length) return null;
                Notification.Action a = n.actions[b.index];
                return a == null ? null : a.actionIntent;
            default:
                return null;
        }
        try {
            Parcelable p = n.extras.getParcelable(key);
            return p instanceof PendingIntent ? (PendingIntent) p : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * What the app's own notification views show (after Smart Island's
     * NotificationViewInspector, GPL-3.0): for each of big, normal and heads-up view,
     * the first visible Chronometer and the visible texts. The core picks the clock.
     */
    @SuppressWarnings("deprecation")
    private JSONArray viewClocks(Notification n) {
        List<RemoteViews> candidates = new ArrayList<>();
        if (n.bigContentView != null) candidates.add(n.bigContentView);
        if (n.contentView != null) candidates.add(n.contentView);
        if (n.headsUpContentView != null) candidates.add(n.headsUpContentView);
        JSONArray out = new JSONArray();
        for (RemoteViews rv : candidates) {
            try {
                View root = rv.apply(this, new FrameLayout(this));
                JSONObject[] chrono = new JSONObject[1];
                JSONArray texts = new JSONArray();
                scanViews(root, chrono, texts);
                out.put(Native.obj("chrono", chrono[0], "texts", texts));
                // A Chronometer or a clock-shaped text is the answer: inflating the
                // others is slow, so stop here like before the core.
                if (chrono[0] != null || hasClockText(texts)) break;
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    /** True when one of the texts looks like a clock ("12:34", "1:02:03"). */
    private static boolean hasClockText(JSONArray texts) {
        for (int i = 0; i < texts.length(); i++) {
            String t = texts.optString(i, "").trim();
            if (!t.isEmpty() && t.length() <= 9 && t.indexOf(':') >= 0) return true;
        }
        return false;
    }

    private static void scanViews(View v, JSONObject[] chrono, JSONArray texts) {
        // Only drawn views count: clock apps keep the other state's views hidden.
        if (v == null || v.getVisibility() != View.VISIBLE) return;
        if (v instanceof Chronometer) {
            if (chrono[0] == null) {
                Chronometer ch = (Chronometer) v;
                chrono[0] = Native.obj("base", ch.getBase(), "count_down", ch.isCountDown(),
                        "text", ch.getText() == null ? "" : ch.getText().toString());
            }
            return;
        }
        if (v instanceof TextView) {
            CharSequence t = ((TextView) v).getText();
            if (t != null && t.length() <= MAX_VIEW_TEXT && texts.length() < 64) texts.put(t.toString());
            return;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) scanViews(g.getChildAt(i), chrono, texts);
        }
    }

    /** Finds a notification by its unique key (ids alone clash between apps). */
    private StatusBarNotification find(Intent intent) {
        String key = intent.getStringExtra("key");
        if (key != null) {
            StatusBarNotification x = tracked(key);
            if (x != null) return x;
            try {
                StatusBarNotification[] active = getActiveNotifications(new String[]{key});
                if (active != null && active.length > 0) return active[0];
            } catch (Exception ignored) {
            }
            return null;
        }
        int id = intent.getIntExtra("id", 0);
        String pkg = intent.getStringExtra("package_name");
        for (StatusBarNotification x : notifications) {
            if (x.getId() == id && (pkg == null || pkg.equals(x.getPackageName()))) return x;
        }
        return null;
    }

    /** Live activity type, or null for a normal notification. */
    private LiveCore.Detect liveType(StatusBarNotification sbn, JSONObject[] argsOut) {
        try {
            JSONObject a = liveArgs(sbn);
            argsOut[0] = a;
            LiveCore.Detect d = LiveCore.detect(a);
            return d != null && d.type != null ? d : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * After the island was rebuilt (settings, wallpaper colour, restart): resends calls,
     * timers, navigation etc., and the notifications that were waiting in the island.
     */
    private void resync() {
        StatusBarNotification[] active;
        try {
            active = getActiveNotifications();
        } catch (Exception e) {
            return; // not connected yet
        }
        if (active == null) return;
        HashMap<String, StatusBarNotification> byKey = new HashMap<>();
        HashMap<String, Boolean> isLive = new HashMap<>();
        for (StatusBarNotification sbn : active) {
            if (sbn == null) continue;
            byKey.put(sbn.getKey(), sbn);
            JSONObject[] args = new JSONObject[1];
            LiveCore.Detect d = liveType(sbn, args);
            isLive.put(sbn.getKey(), d != null);
            if (d == null) continue;
            try {
                sendLiveActivity(sbn, d, args[0]);
            } catch (Exception ignored) {
            }
        }
        for (String key : new ArrayList<>(islandKeys)) {
            StatusBarNotification sbn = byKey.get(key);
            if (sbn == null) {
                islandKeys.remove(key);
                continue;
            }
            try {
                if (!Boolean.TRUE.equals(isLive.get(key))) postToIsland(sbn, true);
            } catch (Exception ignored) {
            }
        }
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (action == null) return;
            if (action.equals(context.getPackageName() + Broadcasts.RESYNC)) {
                resync();
                return;
            }
            boolean open = action.equals(context.getPackageName() + ".ACTION_OPEN_CLOSE");
            boolean close = action.equals(context.getPackageName() + ".ACTION_CLOSE");
            if (!open && !close) return;
            String key = intent.getStringExtra("key");
            if (key != null) islandKeys.remove(key);
            StatusBarNotification x = find(intent);
            if (x == null) return;
            islandKeys.remove(x.getKey());
            Notification n = x.getNotification();
            boolean[] plan = NotifyCore.openClose(open ? "open" : "close", n.flags, n.contentIntent != null);
            // Core unavailable: open on tap, dismiss on swipe.
            if (plan == null) plan = new boolean[]{open && n.contentIntent != null, close};
            try {
                if (plan[0]) n.contentIntent.send();
            } catch (Exception ignored) {
            }
            if (plan[1]) {
                try {
                    // The system sends the app's own deleteIntent for us.
                    cancelNotification(x.getKey());
                } catch (Exception ignored) {
                }
            }
        }
    };
}
