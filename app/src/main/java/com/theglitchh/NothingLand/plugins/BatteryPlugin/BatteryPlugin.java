package com.theglitchh.NothingLand.plugins.BatteryPlugin;
import android.content.SharedPreferences;
import android.os.Handler;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.os.BatteryManager;
import android.os.Build;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.theglitchh.NothingLand.R;
import com.theglitchh.NothingLand.core.EventsCore;
import com.theglitchh.NothingLand.plugins.BasePlugin;
import com.theglitchh.NothingLand.services.OverlayService;
import com.theglitchh.NothingLand.utils.SettingStruct;
import com.theglitchh.NothingLand.views.BatteryImageView;

import java.util.ArrayList;

public class BatteryPlugin extends BasePlugin {

    private BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent != null && intent.getAction() != null) {
                if (intent.getAction().equals(ctx.getPackageName() + ".COLOR_CHANGED")) {
                    // Handle color change, update UI or settings accordingly
                    int newColor = intent.getIntExtra("Allaccent_color", Color.RED);
                    // Only when the battery view is on screen.
                    if (tv != null) tv.setTextColor(newColor);
                }
            }
        }
    };
    @Override
    public String getID() {
        return "BatteryPlugin";
    }

    @Override
    public String getName() {
        return "Battery Plugin";
    }

    private OverlayService ctx;

    @Override
    public void onCreate(OverlayService context) {
        ctx = context;
        ctx.registerReceiver(mBroadcastReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        com.theglitchh.NothingLand.utils.Broadcasts.register(ctx, receiver, new IntentFilter(ctx.getPackageName() + ".COLOR_CHANGED"));
    }

    /** The system's time-to-full estimate in ms (Android 9+), or -1 if unknown. */
    private long chargeTimeRemaining() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return -1;
        try {
            BatteryManager bm = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
            return bm.computeChargeTimeRemaining();
        } catch (Exception e) {
            return -1;
        }
    }

    private View mView;

    @Override
    public View onBind() {
        mView = LayoutInflater.from(ctx).inflate(R.layout.battery_layout, null);
        init();
        return mView;
    }

    private void init() {
        tv = mView.findViewById(R.id.text_percent);
        batteryImageView = mView.findViewById(R.id.cover);
        updateView();
    }

    float batteryPercent;
    /** Survives island rebuilds, so a rebuild while charging doesn't show the pill again. */
    private static Boolean lastPlugged = null;
    private final BroadcastReceiver mBroadcastReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (ctx == null) return;
            // This broadcast repeats on every level/temperature change. The core shows
            // the charging pill only when the charger is plugged in, not again and again.
            EventsCore.Battery b = EventsCore.battery(
                    intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1),
                    intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0),
                    intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
                    intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1),
                    lastPlugged, batteryPercent);
            batteryPercent = b.percent;
            lastPlugged = b.plugged;
            if ("update".equals(b.action)) {
                updateView();
                return;
            }
            if ("show".equals(b.action)) {
                ctx.enqueue(BatteryPlugin.this);
                updateView();
                // One timer at a time: plugging in again within 3 s used to have the
                // old timer cut the new pill short.
                handler.removeCallbacks(hidePill);
                handler.postDelayed(hidePill, b.hideAfterMs);
            } else {
                handler.removeCallbacks(hidePill);
                ctx.dequeue(BatteryPlugin.this);
                if (tv != null && batteryImageView != null) {
                    ValueAnimator valueAnimator = ValueAnimator.ofInt(0, ctx.dpToInt(0));
                    valueAnimator.setDuration(300);
                    valueAnimator.addUpdateListener(valueAnimator1 -> {
                        ViewGroup.LayoutParams p = batteryImageView.getLayoutParams();
                        p.width = (int) valueAnimator1.getAnimatedValue();
                        p.height = (int) valueAnimator1.getAnimatedValue();
                        batteryImageView.setLayoutParams(p);
                    });
                    valueAnimator.addListener(new AnimatorListenerAdapter() {
                        @Override
                        public void onAnimationStart(Animator animation) {
                            super.onAnimationEnd(animation);
                            tv.setVisibility(View.INVISIBLE);
                        }
                    });
                    valueAnimator.start();
                }
            }
        }
    };
    private TextView tv;
    private BatteryImageView batteryImageView;
    private final Handler handler = new Handler(android.os.Looper.getMainLooper());
    private final Runnable hidePill = () -> {
        if (ctx != null) ctx.dequeue(BatteryPlugin.this);
    };

    private void updateView() {
        if (mView != null) {
            tv.setText(EventsCore.batteryText(batteryPercent, chargeTimeRemaining()));
            batteryImageView.updateBatteryPercent(batteryPercent);
            // The island's settings bundle has the latest accent colour (stored
            // preferences in this process are only read once at start).
            // Same default as the rest of the app (Nothing red), not plain #FF0000.
            int accent = ctx.sharedPreferences.getInt("Allaccent_color", ctx.getColor(R.color.md_theme_dark_inversePrimary));
            batteryImageView.setStrokeColor(accent);
            tv.setTextColor(accent);
        }
    }

    @Override
    public void onUnbind() {

        mView = null;
    }

    @Override
    public void onBindComplete() {
        if (mView == null) return;
        ValueAnimator valueAnimator = ValueAnimator.ofInt(0, ctx.coverSize());
        valueAnimator.setDuration(300);
        valueAnimator.addUpdateListener(valueAnimator1 -> {
            ViewGroup.LayoutParams p = batteryImageView.getLayoutParams();
            p.width = (int) valueAnimator1.getAnimatedValue();
            p.height = (int) valueAnimator1.getAnimatedValue();
            batteryImageView.setLayoutParams(p);
        });
        valueAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                super.onAnimationEnd(animation);
                tv.setVisibility(View.VISIBLE);
                batteryImageView.requestLayout();
                batteryImageView.updateBatteryPercent(batteryPercent);
            }
        });
        valueAnimator.start();
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(hidePill);
        try {
            if (ctx != null) ctx.unregisterReceiver(mBroadcastReceiver);
        } catch (Exception ignored) {
        }
        com.theglitchh.NothingLand.utils.Broadcasts.unregister(ctx, receiver);
        // A switched-off plugin must not react to the next battery broadcast.
        ctx = null;
        mView = null;
    }

    @Override
    public void onExpand() {

    }

    @Override
    public void onCollapse() {

    }

    @Override
    public void onClick() {

    }

    @Override
    public String[] permissionsRequired() {
        return null;
    }

    @Override
    public ArrayList<SettingStruct> getSettings() {
        return null;
    }
}
