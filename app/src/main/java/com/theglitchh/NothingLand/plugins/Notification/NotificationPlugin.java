package com.theglitchh.NothingLand.plugins.Notification;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.util.DisplayMetrics;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.view.animation.OvershootInterpolator;
import android.widget.ImageView;
import android.widget.RelativeLayout;
import android.widget.TextView;

import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.constraintlayout.widget.ConstraintSet;
import androidx.core.app.NotificationCompat;
import androidx.viewpager.widget.ViewPager;

import com.theglitchh.NothingLand.activities.NotificationManageActivity;
import com.theglitchh.NothingLand.core.NotifyCore;
import com.theglitchh.NothingLand.core.SettingsCore;
import com.theglitchh.NothingLand.utils.Broadcasts;
import com.theglitchh.NothingLand.utils.CallBack;
import com.theglitchh.NothingLand.R;
import com.theglitchh.NothingLand.plugins.BasePlugin;
import com.theglitchh.NothingLand.services.OverlayService;
import com.theglitchh.NothingLand.utils.adapters.NotificationViewPagerAdapter;
import com.theglitchh.NothingLand.utils.SettingStruct;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.tabs.TabLayout;

import org.json.JSONArray;
import org.ocpsoft.prettytime.PrettyTime;

import java.util.ArrayList;
import java.util.Date;


public class NotificationPlugin extends BasePlugin {
    private View mView;
    private OverlayService context;

    @Override
    public String getID() {
        return "NotificationPlugin";
    }

    private final BroadcastReceiver broadcastReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent.getAction() == null || intent.getExtras() == null) return;
            if (intent.getAction().equals(context.getPackageName() + ".NOTIFICATION_POSTED")) {
                Bundle extras = intent.getExtras();
                boolean island = extras.getBoolean("island", true);
                String pkg = extras.getString("package_name");
                String title = extras.getString("title", "");
                String body = extras.getString("body", "");
                // Per-app list, system notifications, silent updates: decided by the core
                // (with a plain Java rule when the core is missing).
                String what = NotifyCore.accept(island, pkg, enabledApps, extras.getString("category"),
                        title, body, extras.getBoolean("silent", false));
                switch (what) {
                    case NotifyCore.ACCEPT_REMOVE:
                        // Became ongoing, silent, a media player, ...: drop an older copy if we show one.
                        handleNotificationUpdate(extras.getString("key"), extras.getInt("id"));
                        break;
                    case NotifyCore.ACCEPT_REFRESH:
                        refreshNotification(title, body, extras.getInt("id"), extras);
                        break;
                    case NotifyCore.ACCEPT_SHOW:
                        handleNotificationUpdate(title, body, pkg, extras.getInt("id"), extras);
                        break;
                    default:
                        break;
                }
            }
            if (intent.getAction().equals(context.getPackageName() + ".NOTIFICATION_REMOVED")
                    || intent.getAction().equals(context.getPackageName() + ".NOTIFICATION_HIDE")) {
                Bundle extras = intent.getExtras();
                handleNotificationUpdate(extras.getString("key"), extras.getInt("id"));
            }
            if (intent.getAction().equals(context.getPackageName() + ".NOTIFICATION_APPS_UPDATE")) {
                String apps = intent.getExtras().getString("apps", SettingsCore.notifyAppsDefault());
                NotificationPlugin.this.context.sharedPreferences.putString("notifications_apps", apps);
                enabledApps = apps;
            }
        }
    };
    private ArrayList<NotificationMeta> notificationArrayList = new ArrayList<>();

    @Override
    public void onCreate(OverlayService context) {
        this.context = context;
        mHandler = new Handler(context.getMainLooper());
        IntentFilter filter = new IntentFilter();
        filter.addAction(context.getPackageName() + ".NOTIFICATION_POSTED");
        filter.addAction(context.getPackageName() + ".NOTIFICATION_REMOVED");
        filter.addAction(context.getPackageName() + ".NOTIFICATION_HIDE");
        filter.addAction(context.getPackageName() + ".NOTIFICATION_APPS_UPDATE");
        Broadcasts.register(context, broadcastReceiver, filter);
        // Never set (fresh install): every app.
        enabledApps = context.sharedPreferences.getString(SettingsCore.NOTIFY_APPS, SettingsCore.notifyAppsDefault());
    }

    NotificationMeta meta;

    @Override
    public String getName() {
        return "Notification";
    }

    @Override
    public void onEvent(AccessibilityEvent event) {
        super.onEvent(event);
    }

    @Override
    public ArrayList<SettingStruct> getSettings() {
        ArrayList<SettingStruct> settingStructs = new ArrayList<>();
        settingStructs.add(new SettingStruct("Manage notifications", "Notification Plugin", SettingStruct.TYPE_CUSTOM) {
            @Override
            public void onClick(Context c) {
                c.startActivity(new Intent(c, NotificationManageActivity.class));
            }
        });
        return settingStructs;
    }

    private static String keyOf(NotificationMeta m) {
        return m.getAll() != null ? m.getAll().getString("key") : null;
    }

    /** The list as the core sees it: [{key, id}]. */
    private JSONArray listArgs() {
        JSONArray a = new JSONArray();
        for (NotificationMeta m : notificationArrayList) a.put(NotifyCore.item(keyOf(m), m.getId()));
        return a;
    }

    /** Index of the same notification: by its unique key (ids alone clash between apps). */
    private int indexOf(String key, int id) {
        if (notificationArrayList.isEmpty()) return -1;
        int i = NotifyCore.find(key, id, listArgs());
        if (i >= 0 || key == null) return i;
        // Core unavailable: by key only.
        for (int j = 0; j < notificationArrayList.size(); j++) {
            if (key.equals(keyOf(notificationArrayList.get(j)))) return j;
        }
        return -1;
    }

    private void handleNotificationUpdate(String key, int id) {
        // Every removed notification in the phone passes here: skip the core when there is nothing.
        if (notificationArrayList.isEmpty()) return;
        int current = meta == null ? -1 : notificationArrayList.indexOf(meta);
        int[] plan = NotifyCore.remove(key, id, listArgs(), current, meta == null);
        if (plan == null) {
            // Core unavailable: remove it, show the first one left.
            int i = indexOf(key, id);
            if (i < 0) return;
            plan = new int[]{i, notificationArrayList.size() > 1 ? 0 : -1, 1};
        }
        // Not one of ours (another app's notification went away): nothing changes, so
        // the island must not re-animate.
        if (plan[0] < 0 || plan[0] >= notificationArrayList.size()) return;
        notificationArrayList.remove(plan[0]);
        NotificationMeta next = plan[1] >= 0 && plan[1] < notificationArrayList.size()
                ? notificationArrayList.get(plan[1]) : null;
        meta = next;
        if (adapter != null) adapter.notifyDataSetChanged();
        syncPager();
        // Only the shown notification changing needs the island to update.
        if (plan[2] != 0) update();
    }

    /** Keeps the visible page on the current notification, so a tap opens what is shown. */
    private boolean syncingPager = false;

    private void syncPager() {
        if (mView == null || meta == null) return;
        int i = notificationArrayList.indexOf(meta);
        if (i < 0) return;
        ViewPager pager = mView.findViewById(R.id.text_info);
        if (pager == null || pager.getAdapter() == null || pager.getCurrentItem() == i) return;
        syncingPager = true;
        try {
            pager.setCurrentItem(i, false);
        } catch (Exception ignored) {
        } finally {
            syncingPager = false;
        }
    }

    /** New text for a notification the island already shows, without popping it up again. */
    private void refreshNotification(String title, String description, int id, Bundle all) {
        if (title == null) title = "";
        if (description == null) description = "";
        if (title.isEmpty() && description.isEmpty()) return;
        int i = indexOf(all.getString("key"), id);
        if (i < 0) return;
        NotificationMeta old = notificationArrayList.get(i);
        if (old.getAll() != null) all.putString("name", old.getAll().getString("name"));
        NotificationMeta fresh = new NotificationMeta(title, description, id, old.getIcon_drawable(), all);
        notificationArrayList.set(i, fresh);
        if (meta == old) meta = fresh;
        if (adapter != null) adapter.notifyDataSetChanged();
        syncPager();
        if (meta == fresh) updateLayout();
    }

    /** The "notifications_apps" setting as stored: packages separated by commas, or "all". */
    private String enabledApps = "";

    private void handleNotificationUpdate(String title, String description, String packagename, int id, Bundle all) {
        if (title == null) title = "";
        if (description == null) description = "";
        if (title.isEmpty() && description.isEmpty()) return;
        Drawable icon_d = null;

        try {
            icon_d = context.getPackageManager().getApplicationIcon(packagename);
            ApplicationInfo ai = context.getPackageManager().getApplicationInfo(packagename, 0);
            all.putString("name", (String) context.getPackageManager().getApplicationLabel(ai));
        } catch (Exception e) {
            // do nothing lol
        }
        if (icon_d == null) {
            // Apps in a work profile or Samsung Secure Folder can't be looked up: use the
            // notification's own icon instead of dropping the notification.
            try {
                Icon small = all.getParcelable("icon_small");
                if (small != null) icon_d = small.loadDrawable(context);
            } catch (Exception ignored) {
            }
            if (icon_d == null) icon_d = context.getDrawable(R.drawable.ic_baseline_message_24);
            if (icon_d == null) return;
        }
        int old = indexOf(all.getString("key"), id);
        if (old >= 0) notificationArrayList.remove(old);
        meta = new NotificationMeta(title, description, id, icon_d, all);
        notificationArrayList.add(0, meta);
        if (adapter != null) adapter.notifyDataSetChanged();
        // Show the new notification's page, so tapping opens the one that is shown.
        syncPager();
        context.enqueue(this);
        update();
    }

    private void openOverlay() {
        overlayOpen = true;
        mHandler.removeCallbacks(dequeueLater);
        animateChild(false, context.coverSize());
    }

    /** Leaves the island after the closing animation, unless a new notification came in. */
    private final Runnable dequeueLater = this::dequeueIfDone;

    private void dequeueIfDone() {
        if (meta == null && !overlayOpen) context.dequeue(this);
    }

    private void closeOverlay() {
        if (expanded) onCollapse();
        if (!overlayOpen) return;
        overlayOpen = false;
        animateChild(false, 0);
        mHandler.removeCallbacks(dequeueLater);
        mHandler.postDelayed(dequeueLater, 301);
    }

    @Override
    public void onTextColorChange() {
        if (mView == null) return;
        ((ImageView) mView.findViewById(R.id.cover2)).setImageTintList(ColorStateList.valueOf(context.textColor));
    }

    private void closeOverlay(CallBack callBack) {
        overlayOpen = false;
        if (expanded) onCollapse();
        if (!overlayOpen) {
            callBack.onFinish();
            return;
        }
        animateChild(false, 0, callBack);
    }

    private boolean overlayOpen = false;
    private ObjectAnimator swipeFade;

    private void update() {
        if (mView == null) return;
        // Undo a swipe-away animation from the previous notification.
        if (swipeFade != null) {
            swipeFade.cancel();
            swipeFade = null;
        }
        mView.setTranslationX(0);
        mView.setAlpha(1f);
        if (meta == null) {
            closeOverlay();
            return;
        }

        if (overlayOpen) {

            if (!expanded) {
                closeOverlay(new CallBack() {
                    @Override
                    public void onFinish() {
                        super.onFinish();
                        updateLayout();
                        openOverlay();
                    }
                });
            } else {
                updateLayout();
                int[] size = expandedSize(getRequiredHeight());
                int h = size[0];
                mView.findViewById(R.id.text_info).getLayoutParams().height = h;
                mView.findViewById(R.id.text_info).setLayoutParams(mView.findViewById(R.id.text_info).getLayoutParams());
                context.animateOverlay(h, context.expandedWidth(), true, new CallBack(), new CallBack(), true);
                animateChild(true, size[1]);
            }
        } else {
            updateLayout();
            openOverlay();

        }
    }

    @SuppressLint("UseCompatLoadingForDrawables")
    private void updateLayout() {
        if (mView != null && meta != null) {
            ShapeableImageView imageView = mView.findViewById(R.id.cover);
            ShapeableImageView imageView1 = mView.findViewById(R.id.cover2);
            imageView1.setImageDrawable(context.getDrawable(R.drawable.ic_baseline_message_24));
            Drawable small_i = null, large_i = null;
            try {
                Icon small_icon = meta.getAll().getParcelable("icon_small");
                small_i = small_icon.loadDrawable(context);
                Icon large_icon = meta.getAll().getParcelable("icon_large");
                large_i = large_icon.loadDrawable(context);
            } catch (Exception ignored) {
            }
            if (small_i != null) {
                imageView1.setImageDrawable(small_i);
            }
            // A contact photo would give away who wrote while the content is hidden.
            if (large_i != null && !meta.shown(context).hidden) imageView.setImageDrawable(large_i);
            else imageView.setImageDrawable(meta.getIcon_drawable());
            ((ImageView) mView.findViewById(R.id.cover2)).setImageTintList(ColorStateList.valueOf(context.textColor));
        }
    }

    NotificationViewPagerAdapter adapter;
    private final ViewPager.SimpleOnPageChangeListener listener = new ViewPager.SimpleOnPageChangeListener() {
        public void onPageSelected(int position) {
            if (syncingPager || position < 0 || position >= notificationArrayList.size()) return;
            meta = notificationArrayList.get(position);
            ViewPager pager = mView.findViewById(R.id.text_info);
            View v = (View) pager.findViewWithTag("mv_" + pager.getCurrentItem());
            if (v != null) {
                ((TextView) v.findViewById(R.id.title)).setTextColor(context.textColor);
                ((TextView) v.findViewById(R.id.text_description)).setTextColor(context.textColor);
                StringBuilder stringBuilder = new StringBuilder();
                String name = meta.getAll().getString("name");
                if (name != null) stringBuilder.append(name).append(" • ");
                long since = meta.getAll().getLong("time");
                PrettyTime p = new PrettyTime();
                stringBuilder.append(p.format(new Date(since)));
                ((TextView) mView.findViewById(R.id.author)).setText(stringBuilder.toString());
            }
            update();
        }
    };

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public View onBind() {
        mView = LayoutInflater.from(context).inflate(R.layout.notification_layout, null);

        if (meta == null) {
            // Nothing to show any more: leave the island right after this bind finishes.
            View empty = mView;
            mHandler.post(() -> {
                if (meta == null) context.dequeue(this);
            });
            return empty;
        }
        if (adapter == null)
            adapter = new NotificationViewPagerAdapter(notificationArrayList, context);
        ViewPager pager = mView.findViewById(R.id.text_info);
        pager.setAdapter(adapter);
        pager.addOnPageChangeListener(listener);
        pager.setClickable(false);
        TabLayout tabLayout = (TabLayout) mView.findViewById(R.id.tab_layout);
        tabLayout.setupWithViewPager(pager, true);
        syncPager();
        update();
        return mView;
    }

    @Override
    public void onBindComplete() {
        super.onBindComplete();
        if (meta == null) return; // leaving right away (see onBind)
        openOverlay();
    }

    @Override
    public void onUnbind() {
        // Another plugin (music, a call, a card) takes the island. Don't animate or
        // dequeue here: the notifications are still waiting and come back afterwards.
        expanded = false;
        overlayOpen = false;
        releaseViews();
        mView = null;
    }

    /** Detaches the pager and tabs from the shared adapter so old views aren't kept alive. */
    private void releaseViews() {
        if (mView == null) return;
        try {
            ViewPager pager = mView.findViewById(R.id.text_info);
            pager.removeOnPageChangeListener(listener);
            ((TabLayout) mView.findViewById(R.id.tab_layout)).setupWithViewPager(null);
            pager.setAdapter(null);
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onDestroy() {
        Broadcasts.unregister(context, broadcastReceiver);
        if (mHandler != null) mHandler.removeCallbacksAndMessages(null);
        releaseViews();
        mView = null;
        adapter = null;
        notificationArrayList.clear();
        meta = null;
        expanded = false;
        overlayOpen = false;
    }

    private Handler mHandler;
    private final CallBack OverLayCallBackStart = new CallBack() {
        @Override
        public void onFinish() {
            super.onFinish();
            if (mView == null) return;
            if (expanded) {
                View v = mView.findViewById(R.id.text_info);
                v.setVisibility(View.VISIBLE);
                int width = View.MeasureSpec.makeMeasureSpec(context.expandedWidth() - context.dpToInt(50) - context.dpToInt(10), View.MeasureSpec.EXACTLY);
                int height = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
                v.measure(width, height);
                v.getLayoutParams().width = v.getMeasuredWidth();
                v.setLayoutParams(v.getLayoutParams());
                v.setAlpha(0);
                ObjectAnimator.ofFloat(v, "alpha", 0, 1f).setDuration(400).start();
            } else {
                View v = mView.findViewById(R.id.text_info);
                ObjectAnimator.ofFloat(v, "alpha", 1f, 0).setDuration(200).start();
                mView.findViewById(R.id.text_info).setVisibility(View.GONE);
                mView.findViewById(R.id.tab_layout).setVisibility(View.GONE);
            }
        }
    };
    private boolean shouldRedraw;

    @Override
    public void onRightSwipe() {
        if (meta != null) {
            // If the notification is expanded, perform a closing animation
            if (expanded) {
                // Trigger closing animation for expanded state
                animateSlideOut(context.metrics.widthPixels); // Full swipe out
                // You can also add a fade-out effect if needed
                ObjectAnimator fadeOut = ObjectAnimator.ofFloat(mView, "alpha", 1f, 0f);
                fadeOut.setDuration(300);
                swipeFade = fadeOut;
                fadeOut.start();

                // After the animation, close the notification
                mHandler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (meta == null) return;
                        sendAction(".ACTION_CLOSE", meta);
                    }
                }, 300); // Delay for animation duration
            } else {
                // If the notification is collapsed, just close it immediately
                sendAction(".ACTION_CLOSE", meta);
            }
        }
    }
    @Override
    public void onSwipeUp() {


        if (expanded) {
            onCollapse();
        }
    }

    @Override
    public void onLeftSwipe() {
        onCollapse();
    }


    private void animateSlideOut(float deltaX) {
        // Ensure we're not moving past the screen width
        float newX = Math.min(deltaX, context.metrics.widthPixels);
        mView.setTranslationX(newX);

        // Fade the view as it slides out
        float alpha = 1 - (deltaX / context.metrics.widthPixels);
        mView.setAlpha(alpha);
    }


    private final CallBack overLayCallBackEnd = new CallBack() {
        @Override
        public void onFinish() {
            super.onFinish();
            if (mView == null) return;
            if (expanded) {
                mView.findViewById(R.id.tab_layout).setVisibility(View.VISIBLE);
                if (shouldRedraw) {
                    int h = expandedSize(getRequiredHeight())[0];
                    shouldRedraw = false;
                    context.animateOverlay(h, context.expandedWidth(), true, new CallBack(), new CallBack(), true);
                }
            } else {
                ViewGroup.LayoutParams layoutParams = mView.getLayoutParams();
                layoutParams.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                layoutParams.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                mView.setLayoutParams(layoutParams);
            }
        }
    };
    private boolean expanded = false;

    @Override
    public void onExpand() {
        if (expanded) return;
        expanded = true;
        // Unlocked since the pages were drawn (or locked again): show or hide the content.
        if (adapter != null && notificationArrayList.stream().anyMatch(x -> x.getAll() != null && x.getAll().getBoolean("redact", false))) {
            adapter.notifyDataSetChanged();
            syncPager();
            updateLayout();
        }
        DisplayMetrics metrics = context.metrics;
        int h = expandedSize(getRequiredHeight())[0];
        context.animateOverlay(h, context.expandedWidth(), expanded, OverLayCallBackStart, overLayCallBackEnd, onChange, false);
        int imgH = context.dpToInt(50);
        animateChild(true, imgH);
    }

    /** {island height, icon size} for the expanded island, from the page's measured height. */
    private int[] expandedSize(int contentHeight) {
        int pad = context.dpToInt(20), maxImage = context.dpToInt(50);
        int[] size = NotifyCore.expandedHeight(contentHeight, context.statusBarHeight, pad, maxImage);
        // Core unavailable: a fixed size.
        return size != null ? size : new int[]{300 + pad, maxImage};
    }

    private int getRequiredHeight() {
        int h = 0;
        if (mView != null && meta != null) {
            ViewPager pager = mView.findViewById(R.id.text_info);
            View v = (View) pager.findViewWithTag("mv_" + pager.getCurrentItem());
            if (v == null) {
                shouldRedraw = true;
                return 0;
            }
            ;
            int width = View.MeasureSpec.makeMeasureSpec(context.expandedWidth() - context.dpToInt(50) - context.dpToInt(10), View.MeasureSpec.AT_MOST);
            int height = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
            v.measure(width, height);
            h = v.getMeasuredHeight();
        }
        return h;
    }

    @Override
    public void onCollapse() {
        if (!expanded) return;
        expanded = false;
        context.animateOverlay(context.minHeight, ViewGroup.LayoutParams.WRAP_CONTENT, expanded, OverLayCallBackStart, overLayCallBackEnd, onChange, false);
        animateChild(expanded, context.coverSize());
    }

    @Override
    public void onClick() {
        if (meta != null) sendAction(".ACTION_OPEN_CLOSE", meta);
    }

    /** Asks NotiService to open and/or dismiss a notification, then drops it from the island. */
    private void sendAction(String actionSuffix, NotificationMeta m) {
        Intent intent = Broadcasts.internal(context, actionSuffix);
        intent.putExtra("id", m.getId());
        intent.putExtra("key", keyOf(m));
        intent.putExtra("package_name", m.getAll() != null ? m.getAll().getString("package_name") : null);
        Broadcasts.send(context, intent);
        handleNotificationUpdate(keyOf(m), m.getId());
    }

    @Override
    public String[] permissionsRequired() {
        return null;
    }

    private final CallBack onChange = new CallBack() {
        @Override
        public void onChange(float p) {
            if (mView == null) return;
            RelativeLayout relativeLayout = mView.findViewById(R.id.relativeLayout);
            ConstraintLayout.LayoutParams layoutParams = (ConstraintLayout.LayoutParams) relativeLayout.getLayoutParams();
            ConstraintSet constraintSet = new ConstraintSet();
            constraintSet.clone((ConstraintLayout) relativeLayout.getParent());
            if (!expanded && p >= 0.2) {
                layoutParams.endToStart = R.id.blank_space;
                constraintSet.connect(R.id.relativeLayout, ConstraintSet.BOTTOM, ((ConstraintLayout) relativeLayout.getParent()).getId(), ConstraintSet.BOTTOM, 0);
                relativeLayout.setPadding(0, 0, 0, 0);
                mView.setPadding(0, 0, 0, 0);
                constraintSet.applyTo((ConstraintLayout) relativeLayout.getParent());
            } else if (expanded && p >= 0.2) {
                layoutParams.endToStart = ConstraintSet.UNSET;
                int pad = context.dpToInt(20);
                relativeLayout.setPadding(context.dpToInt(10), pad, pad, pad);
                layoutParams.bottomToBottom = ConstraintSet.UNSET;
                mView.setPadding(0, context.statusBarHeight, 0, 0);
            }
            relativeLayout.setLayoutParams(layoutParams);
        }
    };

    private void animateChild(boolean expanding, int h) {
        if (mView == null) return;
        View view1 = mView.findViewById(R.id.cover);
        View view2 = mView.findViewById(R.id.cover2);
        ValueAnimator height_anim = ValueAnimator.ofInt(view1.getHeight(), h);
        height_anim.setDuration(expanding ? 500 : 300);
        height_anim.addUpdateListener(valueAnimator -> {
            ViewGroup.LayoutParams params1 = view1.getLayoutParams();
            ViewGroup.LayoutParams params2 = view2.getLayoutParams();
            params1.height = (int) valueAnimator.getAnimatedValue();
            params1.width = (int) valueAnimator.getAnimatedValue();
            params2.height = (int) valueAnimator.getAnimatedValue();
            params2.width = (int) valueAnimator.getAnimatedValue();
            view2.setLayoutParams(params2);

            view1.setLayoutParams(params1);
        });
        height_anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationStart(Animator animation) {
                super.onAnimationStart(animation);
                if (expanding) view2.setVisibility(View.INVISIBLE);

            }

            @Override
            public void onAnimationEnd(Animator animation) {
                super.onAnimationEnd(animation);
                if (!expanding) view2.setVisibility(View.VISIBLE);

            }
        });
        if (expanding) height_anim.setInterpolator(new OvershootInterpolator(0.5f));
        height_anim.start();
    }

    private void animateChild(boolean expanding, int h, CallBack callback) {
        if (mView == null) {
            callback.onFinish();
            return;
        }
        View view1 = mView.findViewById(R.id.cover);
        View view2 = mView.findViewById(R.id.cover2);
        ValueAnimator height_anim = ValueAnimator.ofInt(view1.getHeight(), h);
        height_anim.setDuration(expanding ? 500 : 300);

        height_anim.addUpdateListener(valueAnimator -> {
            ViewGroup.LayoutParams params1 = view1.getLayoutParams();
            ViewGroup.LayoutParams params2 = view2.getLayoutParams();
            params1.height = (int) valueAnimator.getAnimatedValue();
            params2.height = (int) valueAnimator.getAnimatedValue();
            params1.width = (int) valueAnimator.getAnimatedValue();
            params2.width = (int) valueAnimator.getAnimatedValue();
            view1.setLayoutParams(params1);
            view2.setLayoutParams(params2);
        });
        height_anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                super.onAnimationEnd(animation);
                if (!expanding) view2.setVisibility(View.VISIBLE);
                callback.onFinish();
            }

            @Override
            public void onAnimationStart(Animator animation) {
                super.onAnimationStart(animation);
                if (expanding) view2.setVisibility(View.INVISIBLE);
            }
        });
        if (expanding) height_anim.setInterpolator(new OvershootInterpolator(0.5f));
        height_anim.start();
    }
}
