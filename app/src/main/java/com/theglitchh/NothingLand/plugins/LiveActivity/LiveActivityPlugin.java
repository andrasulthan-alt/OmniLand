package com.theglitchh.NothingLand.plugins.LiveActivity;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.Chronometer;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.theglitchh.NothingLand.R;
import com.theglitchh.NothingLand.core.LiveCore;
import com.theglitchh.NothingLand.core.Native;
import com.theglitchh.NothingLand.plugins.BasePlugin;
import com.theglitchh.NothingLand.services.OverlayService;
import com.theglitchh.NothingLand.utils.CallBack;
import com.theglitchh.NothingLand.utils.SettingStruct;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;

/**
 * "Live Activities": shows calls, timers/stopwatches and download/upload progress
 * in the island. NotiService decides which notifications are live activities and
 * sends them here (".LIVE_POSTED") instead of to the normal notification plugin.
 * Which one is shown (call > navigation > timer > progress > hotspot) and what it
 * looks like is decided by the Rust core ("live.refresh", "live.view").
 */
public class LiveActivityPlugin extends BasePlugin {

    public static final String TYPE_CALL = "call";
    public static final String TYPE_TIMER = "timer";
    public static final String TYPE_PROGRESS = "progress";
    public static final String TYPE_NAV = "nav";
    public static final String TYPE_HOTSPOT = "hotspot";

    // Setting keys, also read by NotiService.
    public static final String PREF_CALLS = "live_calls";
    public static final String PREF_TIMERS = "live_timers";
    public static final String PREF_PROGRESS = "live_progress";
    public static final String PREF_NAV = "live_nav";
    public static final String PREF_HOTSPOT = "live_hotspot";

    private static class Item {
        String type, pkg, key, title, appLabel, text, subText, timeText;
        int id;
        long when;
        boolean chrono, countdown, incoming, indeterminate;
        int progress, max;
        PendingIntent contentIntent;
        ArrayList<String> actionTitles = new ArrayList<>();
        ArrayList<PendingIntent> actionIntents = new ArrayList<>();
        Icon smallIcon, largeIcon;

        /** What "live.refresh" needs to pick the shown activity. */
        JSONObject state() {
            return Native.obj("type", type, "incoming", incoming);
        }
    }

    private OverlayService ctx;
    private Handler handler;
    private final ArrayList<Item> items = new ArrayList<>();
    private Item current;
    /** How the current activity was last drawn (null until drawn, or without the core). */
    private LiveCore.View shown;
    /** App names by package, so updates many times a second don't ask the system each time. */
    private final HashMap<String, String> labels = new HashMap<>();
    private View mView;
    private boolean expanded = false;
    private boolean queued = false;

    @Override
    public String getID() {
        return "LiveActivityPlugin";
    }

    @Override
    public String getName() {
        return "Live Activities";
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            Bundle extras = intent.getExtras();
            if (action == null || extras == null) return;
            try {
                if (action.equals(ctx.getPackageName() + ".LIVE_POSTED")) {
                    onLivePosted(extras);
                } else if (action.equals(ctx.getPackageName() + ".NOTIFICATION_REMOVED")
                        || action.equals(ctx.getPackageName() + ".NOTIFICATION_POSTED")) {
                    // Removed, or turned into a normal notification (e.g. "Download complete").
                    removeItem(extras.getString("key"), extras.getString("package_name"), extras.getInt("id"));
                }
            } catch (Exception e) {
                Log.w("LiveActivityPlugin", "Could not handle " + action, e);
            }
        }
    };

    @Override
    public void onCreate(OverlayService context) {
        ctx = context;
        handler = new Handler(context.getMainLooper());
        IntentFilter filter = new IntentFilter();
        filter.addAction(context.getPackageName() + ".LIVE_POSTED");
        filter.addAction(context.getPackageName() + ".NOTIFICATION_REMOVED");
        filter.addAction(context.getPackageName() + ".NOTIFICATION_POSTED");
        com.theglitchh.NothingLand.utils.Broadcasts.register(context, receiver, filter);
    }

    @Override
    public void onDestroy() {
        // Also called for plugins that were never created (when disabled), so guard everything.
        try {
            if (ctx != null) ctx.unregisterReceiver(receiver);
        } catch (Exception ignored) {
        }
        if (handler != null) handler.removeCallbacksAndMessages(null);
        items.clear();
        current = null;
        shown = null;
        queued = false;
        expanded = false;
        mView = null;
    }

    // ---------------------------------------------------------------- data

    @SuppressWarnings("unchecked")
    private void onLivePosted(Bundle e) {
        Item item = new Item();
        item.type = e.getString("live_type", TYPE_PROGRESS);
        item.pkg = e.getString("package_name", "");
        item.id = e.getInt("id");
        item.key = e.getString("key");
        item.title = e.getString("title", "");
        item.timeText = e.getString("time_text", "");
        item.appLabel = appLabel(item.pkg);
        item.text = e.getString("body", "");
        item.subText = e.getString("subtext", "");
        item.when = e.getLong("when", System.currentTimeMillis());
        item.chrono = e.getBoolean("chrono", false);
        item.countdown = e.getBoolean("countdown", false);
        item.incoming = e.getBoolean("incoming", false);
        item.progress = e.getInt("progress", 0);
        item.max = e.getInt("progress_max", 0);
        item.indeterminate = e.getBoolean("indeterminate", false);
        item.contentIntent = e.getParcelable("content_intent");
        item.smallIcon = e.getParcelable("icon_small");
        item.largeIcon = e.getParcelable("icon_large");
        ArrayList<String> titles = e.getStringArrayList("action_titles");
        ArrayList<PendingIntent> intents = e.getParcelableArrayList("action_intents");
        if (titles != null && intents != null && titles.size() == intents.size()) {
            item.actionTitles = titles;
            item.actionIntents = intents;
        }

        int i = indexOf(item.key, item.pkg, item.id);
        if (i >= 0) items.remove(i);
        items.add(0, item);
        refresh();
    }

    private String appLabel(String pkg) {
        String label = labels.get(pkg);
        if (label != null) return label;
        try {
            label = ctx.getPackageManager().getApplicationLabel(
                    ctx.getPackageManager().getApplicationInfo(pkg, 0)).toString();
        } catch (Exception ignored) {
            label = "";
        }
        labels.put(pkg, label);
        return label;
    }

    /** Same notification: by its unique key (ids clash, e.g. a WhatsApp call and a message). */
    private int indexOf(String key, String pkg, int id) {
        // Every notification in the phone passes here: skip the core when there is nothing.
        if (items.isEmpty()) return -1;
        JSONArray list = new JSONArray();
        for (Item it : items) list.put(LiveCore.item(it.key, it.pkg, it.id));
        int i = LiveCore.find(key, pkg, id, list);
        if (i >= 0 || Native.available()) return i;
        // Core unavailable: by key only.
        for (int j = 0; j < items.size(); j++) {
            if (key != null && key.equals(items.get(j).key)) return j;
        }
        return -1;
    }

    private void removeItem(String key, String pkg, int id) {
        int i = indexOf(key, pkg, id);
        if (i < 0) return;
        items.remove(i);
        refresh();
    }

    private void refresh() {
        JSONArray list = new JSONArray();
        for (Item it : items) list.put(it.state());
        LiveCore.Refresh r = LiveCore.refresh(list, current == null ? null : current.state(),
                queued, expanded, mView != null);
        if (r == null) {
            // Core unavailable: show the newest, without the call extras.
            current = items.isEmpty() ? null : items.get(0);
            if (current == null) {
                dequeueIfEmpty();
                return;
            }
            if (!queued) {
                queued = true;
                ctx.enqueue(this);
            }
            updateViews();
            return;
        }
        current = r.current >= 0 && r.current < items.size() ? items.get(r.current) : null;
        if (current == null) {
            shown = null;
            if (!r.dequeue) return;
            if (r.collapse) {
                collapse();
                handler.postDelayed(this::dequeueIfEmpty, r.dequeueDelayMs);
            } else {
                dequeueIfEmpty();
            }
            return;
        }
        if (r.enqueue) {
            queued = true;
            ctx.enqueue(this);
        } else if (r.promote) {
            // An incoming call always takes over the island, even if music was put in front.
            ctx.promote(this);
        }
        updateViews();
        ctx.refreshBubble();
        if (r.expand) {
            onExpand();
        } else if (r.collapse) {
            // Call was answered: go back to the small island with the call timer.
            collapse();
        } else if (r.resize) {
            resizeExpanded();
        }
    }

    private void dequeueIfEmpty() {
        if (!items.isEmpty() || !queued) return;
        queued = false;
        ctx.dequeue(this);
    }

    // ---------------------------------------------------------------- views

    @Override
    public View onBind() {
        mView = LayoutInflater.from(ctx).inflate(R.layout.live_activity_layout, null);
        View row = mView.findViewById(R.id.live_row);
        row.setMinimumHeight(ctx.minHeight);
        mView.findViewById(R.id.live_action_1).setOnClickListener(v -> runAction(0));
        mView.findViewById(R.id.live_action_2).setOnClickListener(v -> runAction(1));
        updateViews();
        return mView;
    }

    @Override
    public void onBindComplete() {
        updateViews();
        if (current != null && sticky()) onExpand();
    }

    /** A ringing call stays expanded until it's answered or declined. */
    private boolean sticky() {
        return shown != null && shown.sticky;
    }

    @Override
    public void onUnbind() {
        stopChronometers();
        expanded = false;
        mView = null;
    }

    private void stopChronometers() {
        if (mView == null) return;
        ((Chronometer) mView.findViewById(R.id.live_chrono)).stop();
        ((Chronometer) mView.findViewById(R.id.live_panel_chrono)).stop();
    }

    private Drawable appIcon(String pkg) {
        try {
            return ctx.getPackageManager().getApplicationIcon(pkg);
        } catch (Exception e) {
            return null;
        }
    }

    private void updateViews() {
        if (mView == null || current == null) return;
        Item it = current;
        int color = ctx.textColor;

        ImageView icon = mView.findViewById(R.id.live_icon);
        ImageView panelIcon = mView.findViewById(R.id.live_panel_icon);
        TextView shortText = mView.findViewById(R.id.live_short);
        Chronometer chrono = mView.findViewById(R.id.live_chrono);
        Chronometer panelChrono = mView.findViewById(R.id.live_panel_chrono);
        TextView title = mView.findViewById(R.id.live_title);
        TextView text = mView.findViewById(R.id.live_text);
        ProgressBar bar = mView.findViewById(R.id.live_progress);

        Drawable small = null;
        try {
            if (it.smallIcon != null) small = it.smallIcon.loadDrawable(ctx);
        } catch (Exception ignored) {
        }
        Drawable app = appIcon(it.pkg);
        Drawable large = null;
        try {
            if (it.largeIcon != null) large = it.largeIcon.loadDrawable(ctx);
        } catch (Exception ignored) {
        }

        JSONArray actions = new JSONArray();
        for (String t : it.actionTitles) actions.put(t);
        long now = System.currentTimeMillis();
        LiveCore.View v = LiveCore.view(Native.obj("type", it.type, "title", it.title, "app_label", it.appLabel,
                "text", it.text, "subtext", it.subText, "time_text", it.timeText, "chrono", it.chrono,
                "countdown", it.countdown, "incoming", it.incoming, "when", it.when, "now", now,
                "elapsed", SystemClock.elapsedRealtime(), "progress", it.progress, "progress_max", it.max,
                "indeterminate", it.indeterminate, "actions", actions,
                "has_small", small != null, "has_large", large != null, "has_app", app != null));
        shown = v;
        if (v == null) {
            // Core unavailable: just the title.
            title.setText(it.title);
            shortText.setText(it.title);
            return;
        }

        icon.setImageDrawable("large".equals(v.icon) ? large : "small".equals(v.icon) ? small : app);
        icon.setImageTintList(v.iconTint ? ColorStateList.valueOf(color) : null);
        panelIcon.setImageDrawable("large".equals(v.panelIcon) ? large : "app".equals(v.panelIcon) ? app : small);

        title.setText(v.title);
        title.setTextColor(color);
        text.setText(v.body);
        text.setTextColor(color);
        text.setVisibility(v.body.isEmpty() ? View.GONE : View.VISIBLE);
        shortText.setTextColor(color);
        chrono.setTextColor(color);
        panelChrono.setTextColor(color);

        // Live time for ongoing calls, timers and stopwatches.
        if (v.showTime) {
            for (Chronometer c : new Chronometer[]{chrono, panelChrono}) {
                c.setCountDown(v.countdown);
                c.setBase(v.base);
                c.setVisibility(View.VISIBLE);
                c.start();
            }
            shortText.setVisibility(View.GONE);
        } else {
            chrono.stop();
            panelChrono.stop();
            chrono.setVisibility(View.GONE);
            panelChrono.setVisibility(View.GONE);
            shortText.setVisibility(View.VISIBLE);
            shortText.setText(v.shortText);
        }

        // Progress bar for downloads/uploads.
        if (v.progressVisible) {
            bar.setVisibility(View.VISIBLE);
            bar.setIndeterminate(v.progressIndeterminate);
            if (v.progressMax > 0) {
                bar.setMax(v.progressMax);
                bar.setProgress(v.progressValue);
            }
            bar.setProgressTintList(ColorStateList.valueOf(color));
            bar.setIndeterminateTintList(ColorStateList.valueOf(color));
        } else {
            bar.setVisibility(View.GONE);
        }

        // Buttons: answer/decline for incoming calls, hang up for ongoing calls.
        View holder = mView.findViewById(R.id.live_actions);
        Button b1 = mView.findViewById(R.id.live_action_1);
        Button b2 = mView.findViewById(R.id.live_action_2);
        holder.setVisibility(v.buttons.isEmpty() ? View.GONE : View.VISIBLE);
        styleButton(b1, v.buttons.size() > 0 ? v.buttons.get(0) : null);
        styleButton(b2, v.buttons.size() > 1 ? v.buttons.get(1) : null);
    }

    private void styleButton(Button b, LiveCore.ViewButton spec) {
        if (spec == null) {
            b.setVisibility(View.GONE);
            return;
        }
        b.setVisibility(View.VISIBLE);
        b.setText(spec.text);
        b.setBackgroundTintList(ColorStateList.valueOf(spec.bg));
        b.setTextColor(spec.fg);
        b.setLetterSpacing(0.08f);
    }

    private void runAction(int index) {
        if (current == null || index >= current.actionIntents.size()) return;
        try {
            current.actionIntents.get(index).send();
        } catch (Exception e) {
            Log.w("LiveActivityPlugin", "Action failed", e);
        }
    }

    // ---------------------------------------------------------------- expand / collapse

    private int expandedHeight() {
        return ctx.statusBarHeight + ctx.dpToInt(shown != null ? shown.panelDp : 84);
    }

    private final CallBack startCallBack = new CallBack() {
        @Override
        public void onFinish() {
            if (mView == null) return;
            ViewGroup.LayoutParams lp = mView.getLayoutParams();
            if (expanded) {
                mView.findViewById(R.id.live_row).setVisibility(View.GONE);
                mView.findViewById(R.id.live_panel).setVisibility(View.VISIBLE);
                mView.setPadding(0, ctx.statusBarHeight, 0, 0);
                if (lp != null) {
                    lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                    lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
                    mView.setLayoutParams(lp);
                }
            } else {
                mView.findViewById(R.id.live_panel).setVisibility(View.GONE);
                mView.findViewById(R.id.live_row).setVisibility(View.VISIBLE);
                mView.setPadding(0, 0, 0, 0);
            }
        }
    };

    private final CallBack endCallBack = new CallBack() {
        @Override
        public void onFinish() {
            if (mView == null || expanded) return;
            ViewGroup.LayoutParams lp = mView.getLayoutParams();
            if (lp != null) {
                lp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                mView.setLayoutParams(lp);
            }
        }
    };

    @Override
    public void onExpand() {
        if (expanded || mView == null || current == null) return;
        expanded = true;
        lastExpandedHeight = expandedHeight();
        ctx.animateOverlay(lastExpandedHeight, ctx.expandedWidth(), true,
                startCallBack, endCallBack, false);
    }

    private int lastExpandedHeight = -1;

    private void resizeExpanded() {
        if (!expanded || mView == null) return;
        // Downloads and timers update many times a second: only re-animate when the
        // panel really needs another size, or the expanded island keeps jumping.
        int h = expandedHeight();
        if (h == lastExpandedHeight) return;
        lastExpandedHeight = h;
        ctx.animateOverlay(h, ctx.expandedWidth(), true,
                new CallBack(), new CallBack(), true);
    }

    private void collapse() {
        if (!expanded || mView == null) return;
        expanded = false;
        ctx.animateOverlay(ctx.minHeight, ViewGroup.LayoutParams.WRAP_CONTENT, false,
                startCallBack, endCallBack, false);
    }

    @Override
    public void onCollapse() {
        // Keep an incoming call open until it's answered or declined.
        if (current != null && sticky()) return;
        collapse();
    }

    @Override
    public void onClick() {
        if (current == null) return;
        if (!expanded && sticky()) {
            onExpand();
            return;
        }
        if (current.contentIntent != null) {
            try {
                current.contentIntent.send();
            } catch (Exception e) {
                Log.w("LiveActivityPlugin", "Could not open app", e);
            }
        }
    }

    @Override
    public void onSwipeUp() {
        onCollapse();
    }

    @Override
    public void onTextColorChange() {
        updateViews();
    }

    @Override
    public Drawable getMiniIcon() {
        if (current == null) return null;
        try {
            if (current.smallIcon != null) {
                Drawable d = current.smallIcon.loadDrawable(ctx);
                if (d != null) {
                    d = d.mutate();
                    d.setTint(ctx.textColor);
                    return d;
                }
            }
        } catch (Exception ignored) {
        }
        return appIcon(current.pkg);
    }

    @Override
    public String[] permissionsRequired() {
        return null;
    }

    // ---------------------------------------------------------------- settings

    private SettingStruct toggle(String label, String key) {
        return new SettingStruct(label, getName() + " Plugin Settings", SettingStruct.TYPE_TOGGLE) {
            @Override
            public boolean onAttach(Context c) {
                return prefs(c).getBoolean(key, true);
            }

            @Override
            public void onCheckChanged(boolean checked, Context c) {
                prefs(c).edit().putBoolean(key, checked).apply();
            }
        };
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(c.getPackageName(), Context.MODE_PRIVATE);
    }

    @Override
    public ArrayList<SettingStruct> getSettings() {
        ArrayList<SettingStruct> list = new ArrayList<>();
        list.add(toggle("Show calls", PREF_CALLS));
        list.add(toggle("Show timers and stopwatches", PREF_TIMERS));
        list.add(toggle("Show download and upload progress", PREF_PROGRESS));
        list.add(toggle("Show Maps navigation", PREF_NAV));
        list.add(toggle("Show hotspot status", PREF_HOTSPOT));
        return list;
    }
}
