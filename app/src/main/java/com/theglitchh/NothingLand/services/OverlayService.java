package com.theglitchh.NothingLand.services;

import android.accessibilityservice.AccessibilityService;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.HapticFeedbackConstants;
import android.view.animation.DecelerateInterpolator;

import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.Toast;

import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.constraintlayout.widget.ConstraintSet;
import androidx.core.content.ContextCompat;

import com.theglitchh.NothingLand.core.ColorCore;
import com.theglitchh.NothingLand.core.GestureCore;
import com.theglitchh.NothingLand.core.LayoutCore;
import com.theglitchh.NothingLand.core.QueueCore;
import com.theglitchh.NothingLand.plugins.BasePlugin;
import com.theglitchh.NothingLand.plugins.ExportedPlugins;
import com.theglitchh.NothingLand.utils.BoundedImage;
import com.theglitchh.NothingLand.utils.Broadcasts;
import com.theglitchh.NothingLand.utils.CallBack;
import com.theglitchh.NothingLand.utils.CutoutPosition;
import com.theglitchh.NothingLand.utils.QuickActions;
import com.theglitchh.NothingLand.plugins.Cards.CardsPlugin;
import com.theglitchh.NothingLand.R;
import com.google.android.material.color.DynamicColors;
import android.graphics.RenderEffect;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import android.graphics.BlurMaskFilter;
import android.os.Build;

public class OverlayService extends AccessibilityService {
    private boolean isOverlayHiddenByScreenshot = false;
    private final ArrayList<BasePlugin> plugins = ExportedPlugins.getPlugins();
    public int minHeight;

    private final BroadcastReceiver broadcastReceiver = new BroadcastReceiver() {
        // boolean setblurback;
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (action == null) return;
            if (action.equals(Intent.ACTION_SCREEN_ON)) {
                onLockEvent(LayoutCore.SCREEN_ON, true, false);
            } else if (action.equals(Intent.ACTION_USER_PRESENT)) {
                onLockEvent(LayoutCore.USER_PRESENT, true, false);
            } else if (action.equals(Intent.ACTION_SCREEN_OFF)) {
                onLockEvent(LayoutCore.SCREEN_OFF, false, false);
            } else if (action.equals(getPackageName() + ".OVERLAY_LAYOUT_CHANGE")) {
                Bundle settings = intent.getExtras() != null ? intent.getExtras().getBundle("settings") : null;
                if (settings == null) return;
                for (String s : settings.keySet()) {
                    if (settings.get(s) instanceof Float) {
                        sharedPreferences.putFloat(s, settings.getFloat(s));
                    }
                }
                if (mView != null && mWindowManager != null
                        && mView.getLayoutParams() instanceof WindowManager.LayoutParams) {
                    WindowManager.LayoutParams mParams = (WindowManager.LayoutParams) mView.getLayoutParams();

                    applyMetrics();
                    // Width applies right away: as the idle size, and as the minimum
                    // width while something (music, timer, ...) is showing.
                    mView.setMinimumWidth(minWidth);
                    last_min_size = minWidth;
                    if (binded_plugin == null) mParams.width = minWidth;
                    mParams.y = y;
                    mParams.x = x;
                    mParams.height = minHeight;
                    if (mView.findViewById(R.id.blank_space) != null) {
                        mView.findViewById(R.id.blank_space).setMinimumWidth(gap);
                    }
                    mWindowManager.updateViewLayout(mView, mParams);
                }
            } else if (action.equals(getPackageName() + ".COLOR_CHANGED")) {
                String uriString = intent.getStringExtra("background_image_uri");
                if (intent.hasExtra("Allaccent_color")) {
                    sharedPreferences.putInt("Allaccent_color", intent.getIntExtra("Allaccent_color", Color.RED));
                }
                if (intent.hasExtra("color")) {
                    // Keep the settings bundle in step, otherwise the colour reverts on the next rebuild.
                    sharedPreferences.putInt("color", intent.getIntExtra("color", color));
                    // With Material You on, the island keeps its wallpaper colour.
                    if (ColorCore.userColorApplies(sharedPreferences.getBoolean("wallpaper_color", false))) {
                        color = intent.getIntExtra("color", color);
                    }
                }
                if (uriString != null) {
                    sharedPreferences.putString("background_image_uri", uriString);
                    if (mView != null && applyBackgroundImage(uriString)) return;
                } else if (imageBackground) {
                    // The background image was removed: rebuild to get the plain island back.
                    sharedPreferences.remove("background_image_uri");
                    rebuildOverlay();
                    return;
                }
                sharedPreferences.remove("background_image_uri");
                imageBackground = false;
                // Island, bubble and the plugin's text all follow the new colour
                // (the bubble used to keep the old one).
                applyIslandColor();
            } else {
                if (intent.getExtras() != null && intent.getExtras().getBundle("settings") != null) {
                    Bundle settings = intent.getExtras().getBundle("settings");
                    for (String s : settings.keySet()) {
                        if (settings.get(s) instanceof Boolean) {
                            sharedPreferences.putBoolean(s, settings.getBoolean(s));
                        } else if (settings.get(s) instanceof String) {
                            sharedPreferences.putString(s, settings.getString(s));
                        }
                    }
                }
                // A new wallpaper only matters when the island takes its colour from it.
                if (Intent.ACTION_WALLPAPER_CHANGED.equals(action)
                        && !ColorCore.wallpaperChangeRebuilds(sharedPreferences.getBoolean("wallpaper_color", false))) {
                    return;
                }
                // SETTINGS_CHANGED, LISTENER_CONNECTED or WALLPAPER_CHANGED: rebuild the island
                // with the new settings/colours. init() asks NotiService to resend what's live.
                rebuildOverlay();
            }
        }
    };


    private void hideOverlayOnScreenshot() {
        if (mView != null && mView.getVisibility() == View.VISIBLE) {
            Log.d("OverlayService", "Hiding the overlay for screenshot");
            isOverlayHiddenByScreenshot = true;
            mView.setVisibility(View.INVISIBLE);
            hideBubble();

            mHandler.postDelayed(() -> {
                isOverlayHiddenByScreenshot = false;
                // Back only if it should be showing now (not locked, not landscape).
                applyIslandVisibility();
            }, 1500);
        }
    }

    public int x, y;
    private int color;

    @Override
    public void onAccessibilityEvent(AccessibilityEvent accessibilityEvent) {
        plugins.forEach(x -> x.onEvent(accessibilityEvent));
        syncLockState(accessibilityEvent);
    }

    /**
     * Backup for the screen/unlock broadcasts, which can arrive seconds late on a busy
     * phone: when another app's window changes, re-check the lock state so the island
     * shows right after unlocking and never lingers on the lock screen.
     */
    private void syncLockState(AccessibilityEvent event) {
        // Cheap filters first: this runs for every accessibility event. In these cases
        // the core's answer is always "no change", so skip it and the keyguard query.
        if (mView == null || event == null
                || event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || sharedPreferences.getBoolean("enable_on_lockscreen", false)) return;
        // Our own windows (settings) tell nothing new.
        CharSequence pkg = event.getPackageName();
        if (pkg != null && getPackageName().contentEquals(pkg)) return;
        // While the screen is off the lock may still be pending: leave that to SCREEN_ON.
        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null && !pm.isInteractive()) return;
        onLockEvent(LayoutCore.WINDOW, true, false);
    }

    /** Screen on/off, unlock or a window change: the core says whether the island is locked now. */
    private void onLockEvent(String event, boolean interactive, boolean ownPackage) {
        LayoutCore.Lock lock = LayoutCore.lock(event, screenLocked, isKeyguardLocked(), interactive, ownPackage,
                sharedPreferences.getBoolean("enable_on_lockscreen", false));
        screenLocked = lock.screenLocked;
        if (lock.apply) applyIslandVisibility();
        if (LayoutCore.SCREEN_OFF.equals(event)) {
            mHandler.removeCallbacks(unlockWatch);
        } else if (LayoutCore.SCREEN_ON.equals(event) || LayoutCore.USER_PRESENT.equals(event)) {
            watchUnlock();
        }
    }

    /** Hidden only because of the lock screen (not landscape or a screenshot). */
    private boolean hiddenByLock() {
        return mView != null && !sharedPreferences.getBoolean("enable_on_lockscreen", false)
                && (screenLocked || isKeyguardLocked());
    }

    /**
     * The unlock broadcast can arrive while the keyguard still reports itself locked
     * (seen on Android 15 and 16), and no window change may follow. While the screen is
     * on and the island is hidden by the lock, re-check twice a second until it can show.
     */
    private final Runnable unlockWatch = new Runnable() {
        @Override
        public void run() {
            if (mView == null) return;
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && !pm.isInteractive()) return; // SCREEN_ON starts it again
            onLockEvent(LayoutCore.WINDOW, true, false);
            boolean hidden = mView.getVisibility() != View.VISIBLE;
            if (hidden == shouldShow()) applyIslandVisibility();
            if (hiddenByLock()) mHandler.postDelayed(this, 500);
        }
    };

    private void watchUnlock() {
        mHandler.removeCallbacks(unlockWatch);
        if (hiddenByLock()) {
            mHandler.postDelayed(unlockWatch, 500);
        } else if (mView != null && mView.getVisibility() != View.VISIBLE && shouldShow()) {
            applyIslandVisibility();
        }
    }

    @Override
    public void onInterrupt() {

    }


    private void expandOverlay() {
        haptic(HapticFeedbackConstants.LONG_PRESS);
        BasePlugin bound = binded_plugin;
        GestureCore.LongPress lp = GestureCore.longPress(bound != null,
                sharedPreferences.getBoolean("invert_click", false), gestureSettings());
        switch (lp.what) {
            case "click":
                if (bound != null) bound.onClick();
                return;
            case "expand":
                if (bound != null) bound.onExpand();
                return;
            case "gesture":
                if (lp.key != null && runGesture(lp.key)) return;
                break;
            default:
                break;
        }
        if (bound != null || layout == null) return;
        // Nothing set (or it could not run): a little bounce so the press is felt.
        animateOverlay(layout.bounceHeight, layout.bounceWidth, false, new CallBack(), new CallBack() {
            @Override
            public void onFinish() {
                animateOverlay(minHeight, minWidth, false, new CallBack(), new CallBack(), false);
            }
        }, false);
    }


    private void shrinkOverlay() {
        if (binded_plugin != null) binded_plugin.onCollapse();
        //removeBlurFromParent(mView);

    }



    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;

    }

    public Bundle sharedPreferences = new Bundle();

    private WindowManager.LayoutParams getParams(int width, int height, int extFlags) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                width, height,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                extFlags,
                PixelFormat.TRANSLUCENT);
        // Island and bubble sit right in the camera cutout area. Without this some
        // phones push the window below the cutout, away from the camera.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        return p;
    }

    // Where and when the finger went down (screen coordinates).
    private float downX, downY;
    private long downTime;
    private boolean longPressFired = false;
    /** Touch slop, long press and double tap timing, read once per island build. */
    private GestureCore.Thresholds touch;
    public DisplayMetrics metrics = new DisplayMetrics();

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            Log.e("OverlayService", "Uncaught exception on " + thread.getName(), throwable);
            copyCrashLog(throwable);
            // A background thread dying doesn't take the island down, so only
            // exit if the main thread itself is gone (the guard below normally
            // catches main-thread errors before they get here).
            if (thread == Looper.getMainLooper().getThread()) {
                Runtime.getRuntime().exit(0);
            }
        });
        installMainThreadGuard();
        IntentFilter filter = new IntentFilter(getPackageName() + ".SETTINGS_CHANGED");
        filter.addAction(getPackageName() + ".OVERLAY_LAYOUT_CHANGE");
        filter.addAction(Intent.ACTION_USER_PRESENT);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(getPackageName() + ".COLOR_CHANGED");
        filter.addAction(Intent.ACTION_WALLPAPER_CHANGED);
        filter.addAction(getPackageName() + Broadcasts.LISTENER_CONNECTED);
        Broadcasts.register(this, broadcastReceiver, filter);

        SharedPreferences sharedPreferences2 = getSharedPreferences(getPackageName(), MODE_PRIVATE);
        sharedPreferences2.getAll().forEach((key, value) -> {
            if (value instanceof Boolean)
                sharedPreferences.putBoolean(key, (boolean) value);
            else if (value instanceof Float) {
                sharedPreferences.putFloat(key, (float) value);
            } else if (value instanceof String) {
                sharedPreferences.putString(key, (String) value);
            } else if (value instanceof Integer) {
                sharedPreferences.putInt(key, (int) value);
            }
        });
        mWindowManager = (WindowManager) this.getSystemService(WINDOW_SERVICE);
        // Know the real flashlight state from the start (also when it was turned on
        // from Quick Settings), so the flashlight gesture and slider are right.
        try {
            QuickActions.watchTorch((android.hardware.camera2.CameraManager) getSystemService(CAMERA_SERVICE));
        } catch (Throwable ignored) {
        }
        screenLocked = isKeyguardLocked();
        landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        rotation = CutoutPosition.displayRotation(this);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Rect bounds = mWindowManager.getCurrentWindowMetrics().getBounds();
            metrics.widthPixels = bounds.width();
            metrics.heightPixels = bounds.height();
        } else {
            //noinspection deprecation
            mWindowManager.getDefaultDisplay().getMetrics(metrics);
        }
        // The island is placed (and only shown) in the screen's natural orientation (portrait
        // on phones, landscape on tablets and some foldable inner screens). When the service
        // starts while turned sideways (restart during a game or video), use the natural
        // size, or the island ends up in the wrong place once the screen is turned back.
        int[] portrait = LayoutCore.portrait(metrics.widthPixels, metrics.heightPixels, rotation);
        metrics.widthPixels = portrait[0];
        metrics.heightPixels = portrait[1];
        metrics.density = getResources().getDisplayMetrics().density;
        int resourceId = getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (resourceId > 0) {
            statusBarHeight = getResources().getDimensionPixelSize(resourceId);
        }
        float[] cutoutDefault = CutoutPosition.compute(this, sharedPreferences.getFloat("overlay_h", 40));
        if (cutoutDefault != null) {
            defaultXPercent = cutoutDefault[0];
            defaultYPercent = cutoutDefault[1];
        } else if (rotation > 0 || (rotation < 0 && landscape)) {
            // The camera isn't at the top while turned: measure it once back upright.
            cutoutPending = true;
        }
        try {
            init();
        } catch (Throwable t) {
            // Never leave the service without an island: drop the picture (the usual
            // culprit) and build the plain island once more.
            Log.e("OverlayService", "Could not build the island", t);
            copyCrashLog(t);
            clearBackgroundImage(sharedPreferences.getString("background_image_uri", null));
            rebuildOverlay();
        }
    }

    /** True while the camera position could not be measured yet (service started turned). */
    private boolean cutoutPending = false;
    /** Configuration says landscape; only used when the display rotation is unknown. */
    private boolean landscape = false;
    /** Display rotation from its natural orientation in degrees, or -1 when unknown. */
    private int rotation = -1;

    /** Re-reads the camera position for the default island position. False when none was found. */
    private boolean recomputeCutoutDefault() {
        float[] d = CutoutPosition.compute(this, sharedPreferences.getFloat("overlay_h", 40));
        if (d == null) return false;
        defaultXPercent = d[0];
        defaultYPercent = d[1];
        return true;
    }

    // Default island position (percent of screen) used until the user sets their own.
    // Centred on the front camera when the phone reports a cutout.
    private float defaultXPercent = CutoutPosition.LEGACY_X;
    private float defaultYPercent = CutoutPosition.LEGACY_Y;

    private final ArrayList<Long> recentCrashes = new ArrayList<>();
    private long lastCrashToast = 0;

    /**
     * Keeps the island alive when a plugin throws on the main thread. Instead of
     * the whole service process dying (and the island disappearing until the user
     * re-enables accessibility), the error is logged and the island is rebuilt.
     * If it keeps failing (3 errors within 30 s) we stop and let it exit.
     */
    private void installMainThreadGuard() {
        new Handler(Looper.getMainLooper()).post(() -> {
            while (true) {
                try {
                    Looper.loop();
                } catch (Throwable t) {
                    Log.e("OverlayService", "Recovering from error", t);
                    long now = System.currentTimeMillis();
                    recentCrashes.add(now);
                    recentCrashes.removeIf(time -> now - time > 30_000);
                    copyCrashLog(t);
                    if (recentCrashes.size() >= 3) {
                        Runtime.getRuntime().exit(0);
                    }
                    rebuildOverlay();
                }
            }
        });
    }

    private void rebuildOverlay() {
        try {
            stopIslandAnimation();
            if (binded_plugin != null) {
                BasePlugin bound = binded_plugin;
                binded_plugin = null;
                try {
                    bound.onUnbind();
                } catch (Throwable ignored) {
                }
            }
            plugins.forEach(p -> {
                try {
                    p.onDestroy();
                } catch (Throwable ignored) {
                }
            });
            queued.clear();
            removeBubble();
            if (mView != null && mWindowManager != null && mView.getParent() != null) {
                mWindowManager.removeViewImmediate(mView);
            }
            init();
        } catch (Throwable t) {
            Log.e("OverlayService", "Could not rebuild the island", t);
        }
    }

    private void copyCrashLog(Throwable throwable) {
        try {
            if (!sharedPreferences.getBoolean("clip_copy_enabled", true)) return;
            ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData clip = ClipData.newPlainText("OmniLand error log", throwable + " : " + Arrays.toString(throwable.getStackTrace()));
            clipboard.setPrimaryClip(clip);
            long now = System.currentTimeMillis();
            if (now - lastCrashToast > 10_000 && Looper.myLooper() == Looper.getMainLooper()) {
                lastCrashToast = now;
                Toast.makeText(this, "OmniLand hit an error, log copied to clipboard", Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable ignored) {
        }
    }

    public int gap;
    private Context ctx;

    public int getAttr(int attr) {
        final TypedValue value = new TypedValue();
        ctx.getTheme().resolveAttribute(attr, value, true);
        return value.data;
    }

    public int statusBarHeight = 0;

    public int textColor;

    @SuppressLint("ClickableViewAccessibility")
    private void init() {

        binded_plugin = null;
        colorOverride = null;
        int flags = WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH | WindowManager.LayoutParams.FLAG_FULLSCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;

        flags |= WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;


        applyMetrics();
        boolean followWallpaper = sharedPreferences.getBoolean("wallpaper_color", false);
        color = ColorCore.baseColor(sharedPreferences.getInt("color", getColor(R.color.black)), followWallpaper,
                followWallpaper ? wallpaperIslandColor() : null);
        textColor = ColorCore.textColor(color);
        last_min_size = minWidth;
        WindowManager.LayoutParams mParams = getParams(minWidth, minHeight, flags);
        LayoutInflater layoutInflater = (LayoutInflater) this.getSystemService(Context.LAYOUT_INFLATER_SERVICE);
        getBaseContext().setTheme(R.style.Theme_TheGlitchh);
        mView = layoutInflater.inflate(R.layout.overlay_layout, null);
        // The Width setting is also the minimum width while a plugin is showing.
        mView.setMinimumWidth(minWidth);


        // Accent colours in the island: Nothing red, or Material You when switched on.
        ctx = sharedPreferences.getBoolean("wallpaper_color", false)
                ? DynamicColors.wrapContextIfAvailable(getBaseContext(), com.google.android.material.R.style.ThemeOverlay_Material3_DynamicColors_Dark)
                : getBaseContext();
        mParams.gravity = Gravity.TOP | Gravity.CENTER;
        mParams.y = y;
        mView.setBackgroundTintList(ColorStateList.valueOf(color));

        mParams.x = x;
        Runnable mLongPressed = () -> {
            longPressFired = true;
            expandOverlay();
        };
        try {

            if (mView.getWindowToken() == null) {
                if (mView.getParent() == null) {
                    mWindowManager.addView(mView, mParams);
                }
            }
        } catch (Exception e) {
            Log.d("Error1", e.toString());
        }
        applyBlurToMainView();
        imageBackground = false;
        String backgroundUri = sharedPreferences.getString("background_image_uri", null);
        if (backgroundUri != null) applyBackgroundImage(backgroundUri);

        // Swipes are 18 dp or longer, whatever the screen density.
        touch = GestureCore.thresholds(ViewConfiguration.get(this).getScaledTouchSlop(),
                ViewConfiguration.getLongPressTimeout(), 18f * getResources().getDisplayMetrics().density);
        mView.setOnTouchListener((view, event) -> {
            // Screen coordinates: the window itself moves and grows while the island
            // expands under the finger, which made view coordinates look like a swipe.
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    mHandler.removeCallbacks(mLongPressed);
                    longPressFired = false;
                    mHandler.postDelayed(mLongPressed, touch.longPressMs);
                    downTime = SystemClock.uptimeMillis();
                    downX = event.getRawX();
                    downY = event.getRawY();
                    break;
                case MotionEvent.ACTION_MOVE:
                    // Only a distance check per move (no core call): moved past the slop
                    // means a swipe, not a long press.
                    if (Math.hypot(event.getRawX() - downX, event.getRawY() - downY) > touch.touchSlop) {
                        mHandler.removeCallbacks(mLongPressed);
                    }
                    break;
                case MotionEvent.ACTION_CANCEL:
                    mHandler.removeCallbacks(mLongPressed);
                    longPressFired = false;
                    break;
                case MotionEvent.ACTION_OUTSIDE:
                    shrinkOverlay();
                    break;
                case MotionEvent.ACTION_UP:
                    mHandler.removeCallbacks(mLongPressed);
                    onTouchUp(event.getRawX(), event.getRawY());
                    break;
                default:
                    break;
            }
            return false;
        });
        plugins.forEach(x -> {
            if (!sharedPreferences.getBoolean(x.getID() + "_enabled", true)) return;
            // One plugin failing to start (e.g. media before notification access is
            // granted) must not stop the island or the other plugins.
            try {
                x.onCreate(this);
            } catch (Throwable t) {
                Log.w("OverlayService", "Plugin " + x.getID() + " could not start", t);
            }
        });
        binded_plugin = null;
        bindPlugin();
        // A rebuild (settings, wallpaper, notification access reconnecting) can happen
        // while locked or sideways: keep it hidden then.
        if (!shouldShow()) {
            mView.setVisibility(View.INVISIBLE);
            hideBubble();
        }
        // Calls, timers, navigation etc. that were already running before this (re)build.
        try {
            Broadcasts.send(this, Broadcasts.internal(this, Broadcasts.RESYNC));
        } catch (Throwable ignored) {
        }
    }

    /** Longest side the island background is loaded at (saved copies are 1080 or less). */
    private static final int MAX_BACKGROUND_SIDE = 1440;

    /**
     * Uses the user's picture as the island background. False when it can't be loaded:
     * then the setting is cleared, so a broken or huge picture can't fail on every start.
     */
    private boolean applyBackgroundImage(String uriString) {
        View mainView = mView != null ? mView.findViewById(R.id.main) : null;
        if (mainView == null) return false;
        try {
            Bitmap bmp = BoundedImage.decode(getContentResolver(), Uri.parse(uriString), MAX_BACKGROUND_SIDE);
            if (bmp != null) {
                mainView.setBackgroundTintList(null);
                mainView.setBackground(new BitmapDrawable(getResources(), bmp));
                applyBlurToMainView();
                imageBackground = true;
                return true;
            }
        } catch (Throwable t) {
            // Out of memory included.
            Log.e("IMAGE_CHANGED", "Failed to load image URI", t);
        }
        // Back to the plain colour (also replacing an earlier picture).
        clearBackgroundImage(uriString);
        try {
            mainView.setBackgroundResource(R.drawable.rounded_corner);
            mainView.setBackgroundTintList(ColorStateList.valueOf(currentIslandColor()));
        } catch (Throwable ignored) {
        }
        imageBackground = false;
        return false;
    }

    /** Forgets a background picture that can't be shown (and deletes our copy of it). */
    @SuppressWarnings("deprecation")
    private void clearBackgroundImage(String uriString) {
        sharedPreferences.remove("background_image_uri");
        try {
            // This service runs in its own process: re-read the file first, so the
            // write can't undo settings changed in the app since the island started.
            SharedPreferences prefs = getSharedPreferences(getPackageName(), MODE_MULTI_PROCESS);
            if (uriString == null || uriString.equals(prefs.getString("background_image_uri", null))) {
                prefs.edit().remove("background_image_uri").apply();
            }
            Uri uri = uriString != null ? Uri.parse(uriString) : null;
            if (uri != null && "file".equals(uri.getScheme()) && uri.getPath() != null) {
                java.io.File f = new java.io.File(uri.getPath());
                if (f.getName().startsWith("island_bg_") && getFilesDir().equals(f.getParentFile())) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    ArrayList<String> queued = new ArrayList<>();
    private BasePlugin binded_plugin;
    /** Plugin IDs in priority order (ExportedPlugins order). */
    private final ArrayList<String> pluginIds = new ArrayList<>();

    private List<String> pluginOrder() {
        if (pluginIds.isEmpty()) for (BasePlugin p : plugins) pluginIds.add(p.getID());
        return pluginIds;
    }

    private String boundId() {
        return binded_plugin != null ? binded_plugin.getID() : null;
    }

    private BasePlugin findPlugin(String id) {
        if (id == null) return null;
        for (BasePlugin p : plugins) if (id.equals(p.getID())) return p;
        return null;
    }

    public void enqueue(BasePlugin plugin) {
        QueueCore.enqueue(queued, plugin.getID(), boundId(), pluginOrder());
        bindPlugin();
    }

    public void dequeue(BasePlugin plugin) {
        QueueCore.Dequeued d = QueueCore.dequeue(queued, plugin.getID(), boundId());
        if (!d.changed) return;
        if (d.unbind && binded_plugin != null) {
            // Let it clean up (album colour, expanded state) before the next one shows.
            BasePlugin bound = binded_plugin;
            binded_plugin = null;
            try {
                bound.onUnbind();
            } catch (Throwable t) {
                Log.w("OverlayService", "Unbind failed", t);
            }
        }
        bindPlugin();
        refreshBubble();
    }

    /** What happens after the finger lifts: the core decides, Java runs it. */
    private void onTouchUp(float upX, float upY) {
        boolean fired = longPressFired;
        longPressFired = false;
        BasePlugin bound = binded_plugin;
        GestureCore.Touch t = GestureCore.classify(downX, downY, upX, upY, SystemClock.uptimeMillis() - downTime,
                touch.longPressMs, fired, bound != null, sharedPreferences.getBoolean("invert_click", false),
                touch.minDistance);
        if (bound == null) {
            // Idle island: gestures run the user's quick actions.
            if (t.run != null) runGesture(t.run);
            else if (t.idleTap) onIdleTap();
            return;
        }
        if (t.haptic) haptic(HapticFeedbackConstants.VIRTUAL_KEY);
        for (String call : t.plugin) {
            if ("collapse".equals(call)) {
                shrinkOverlay();
                continue;
            }
            // A callback may have unbound the plugin (e.g. a dismissed notification).
            BasePlugin p = binded_plugin;
            if (p == null) break;
            switch (call) {
                case "left_swipe":
                    p.onLeftSwipe();
                    break;
                case "right_swipe":
                    p.onRightSwipe();
                    break;
                case "swipe_up":
                    p.onSwipeUp();
                    break;
                case "swipe_down":
                    p.onSwipeDown();
                    break;
                case "click":
                    p.onClick();
                    break;
                case "expand":
                    p.onExpand();
                    break;
                default:
                    break;
            }
        }
    }

    private int last_min_size = 200;

    public void animateOverlay(int h, int w, boolean expanded, CallBack callBackStart, CallBack callBackEnd, boolean expandedPrev) {
        animateOverlay(h, w, expanded, callBackStart, callBackEnd, null, expandedPrev);
    }

    public void animateOverlay(int h, int w, boolean expanded, CallBack callBackStart, CallBack callBackEnd, CallBack onChange, boolean expandedPrev) {
        if (mView == null) return;
        // Only one island animation at a time. Two running together (a quick expand then
        // collapse, or a resize while still opening) fought over the window every frame and
        // the one that ended last left the island at the wrong size.
        supersedeIslandAnimation();
        final View view = mView;
        WindowManager.LayoutParams params = (WindowManager.LayoutParams) view.getLayoutParams();
        if (params == null) return;
        boolean smooth = sharedPreferences.getBoolean("smooth_animation", true);
        // Target size, position and timing come from the core once per animation.
        LayoutCore.Anim target = LayoutCore.animate(h, w, expanded, expandedPrev, last_min_size, minWidth,
                view.getMeasuredWidth(), x, smooth);
        last_min_size = target.lastMinSize;
        if (smooth) {
            animateOverlaySmooth(target, callBackStart, callBackEnd, onChange);
            return;
        }
        ValueAnimator height_anim = ValueAnimator.ofInt(params.height, target.height);
        height_anim.setDuration(target.durationMs);
        height_anim.addUpdateListener(valueAnimator -> {
            params.height = (int) valueAnimator.getAnimatedValue();
            if (view == mView && view.getParent() != null) mWindowManager.updateViewLayout(view, params);
        });

        ValueAnimator width_anim = ValueAnimator.ofInt(view.getMeasuredWidth(), target.width);
        width_anim.setDuration(target.durationMs);
        width_anim.addUpdateListener(v2 -> {
            if (view != mView) return; // the island was rebuilt meanwhile
            if (onChange != null) onChange.onChange(v2.getAnimatedFraction());
            params.width = Math.abs((int) v2.getAnimatedValue());
            if (view.getParent() != null) mWindowManager.updateViewLayout(view, params);
        });
        width_anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationStart(Animator animation) {
                super.onAnimationStart(animation);
                callBackStart.onFinish();
                // Open: move to the centre. Closed: back to the island's own position.
                if (params.x != target.x) {
                    ValueAnimator v = ValueAnimator.ofInt(params.x, target.x).setDuration(target.xDurationMs);
                    v.addUpdateListener(valueAnimator -> {
                        params.x = (int) valueAnimator.getAnimatedValue();
                    });
                    extraAnimators.add(v);
                    v.start();
                }
            }

            @SuppressLint("UseCompatLoadingForDrawables")
            @Override
            public void onAnimationEnd(Animator animation) {
                super.onAnimationEnd(animation);
                if (islandAnimator == animation) {
                    islandAnimator = null;
                    islandAnimatorEnd = null;
                    islandAnimatorView = null;
                    extraAnimators.clear();
                }
                if (view != mView) return; // the island was rebuilt meanwhile
                callBackEnd.onFinish();

                if (target.wrapAfter) {
                    params.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                }
                if (view.getParent() != null) mWindowManager.updateViewLayout(view, params);
            }
        });
        if (target.overshoot > 0) {
            width_anim.setInterpolator(new OvershootInterpolator(target.overshoot));
            height_anim.setInterpolator(new OvershootInterpolator(target.overshoot));
        }

        islandAnimator = width_anim;
        islandAnimatorEnd = callBackEnd;
        islandAnimatorView = view;
        extraAnimators.add(height_anim);
        width_anim.start();
        height_anim.start();
    }

    private int minWidth;

    private void closeOverlay() {
        animateOverlay(minHeight, minWidth, false, new CallBack(), new CallBack() {
            @Override
            public void onFinish() {
                super.onFinish();
                // Something new took the island while it was shrinking: keep its view.
                if (binded_plugin != null || !queued.isEmpty()) return;
                View replace = mView.findViewById(R.id.binded);
                if (replace == null) return;
                ((ViewGroup) mView).removeView(replace);
                mView.getLayoutParams().width = minWidth;
                mView.setLayoutParams(mView.getLayoutParams());
            }
        }, false);

    }

    private void bindPlugin() {
        if (mView == null) return;
        QueueCore.Bind d = QueueCore.bind(queued, boundId(), pluginOrder());
        if (QueueCore.KEEP.equals(d.action)) return;
        if (QueueCore.CLOSE.equals(d.action)) {
            if (binded_plugin != null) {
                BasePlugin bound = binded_plugin;
                binded_plugin = null;
                bound.onUnbind();
                // Its open/close animation must not finish (and resize the island) after it left.
                stopIslandAnimation();
            }
            closeOverlay();
            hideBubble();
            updateIdleTouch();
            return;
        }
        BasePlugin next = findPlugin(d.id);
        if (next == null) return;
        if (binded_plugin != null) {
            // Cleared first, so the old plugin's clean-up (album colour) doesn't call back into itself.
            BasePlugin old = binded_plugin;
            binded_plugin = null;
            old.onUnbind();
        }
        // The previous plugin's (or the idle bounce's) animation would otherwise keep running
        // and leave the new plugin's pill at the old size (full-height panel, clipped pill).
        stopIslandAnimation();
        binded_plugin = next;
        View view = next.onBind();
        ConstraintLayout mainLayout = mView.findViewById(R.id.main);
        View replace = mView.findViewById(R.id.binded);
        ViewGroup.LayoutParams params = mView.getLayoutParams();
        if (replace == null) {
            ((ViewGroup) mView).addView(view);
        } else {
            ViewGroup parent = (ViewGroup) replace.getParent();
            parent.removeView(replace);
            parent.addView(view);
        }
        ConstraintSet constraintSet = new ConstraintSet();
        constraintSet.clone(mainLayout);
        constraintSet.connect(view.getId(), ConstraintSet.TOP, mView.getId(), ConstraintSet.TOP, 0);
        constraintSet.connect(view.getId(), ConstraintSet.BOTTOM, mView.getId(), ConstraintSet.BOTTOM, 0);
        constraintSet.applyTo(mainLayout);
        params.width = ViewGroup.LayoutParams.WRAP_CONTENT;
        resetToPill(params);
        View vGap = mView.findViewById(R.id.blank_space);
        if (vGap != null) {
            ViewGroup.LayoutParams params1 = vGap.getLayoutParams();
            vGap.setMinimumWidth(gap);
            vGap.setLayoutParams(params1);
        }
        mWindowManager.updateViewLayout(mView, params);
        updateIdleTouch();
        if (binded_plugin != null) binded_plugin.onBindComplete();
        refreshBubble();
    }

    /**
     * With no gesture set for the idle island, it lets touches through to whatever is
     * underneath (the status bar, so the shade can be pulled down there).
     */
    private void updateIdleTouch() {
        if (mView == null || mWindowManager == null) return;
        if (!(mView.getLayoutParams() instanceof WindowManager.LayoutParams)) return;
        WindowManager.LayoutParams p = (WindowManager.LayoutParams) mView.getLayoutParams();
        boolean passThrough = GestureCore.passThrough(binded_plugin != null, gestureSettings());
        int flags = passThrough ? (p.flags | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
                : (p.flags & ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        if (flags == p.flags) return;
        p.flags = flags;
        try {
            if (mView.getParent() != null) mWindowManager.updateViewLayout(mView, p);
        } catch (Throwable t) {
            Log.w("OverlayService", "Could not update island touch", t);
        }
    }

    /**
     * A newly bound plugin starts as the small pill. Without this, switching while
     * the old plugin was expanded (music, a card) left a full-height panel behind.
     */
    private void resetToPill(ViewGroup.LayoutParams params) {
        if (!(params instanceof WindowManager.LayoutParams)) return;
        WindowManager.LayoutParams wp = (WindowManager.LayoutParams) params;
        wp.height = minHeight;
        wp.x = x;
    }

    private void applyBlurToMainView() {
        View mainView = mView.findViewById(R.id.main);


        mainView.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {

                float radius = getResources().getDimension(R.dimen.corner_radius); // 30dp
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });


        mainView.setClipToOutline(true);


        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
           RenderEffect blurEffect = RenderEffect.createBlurEffect(85f, 85f, Shader.TileMode.CLAMP);
           mainView.setRenderEffect(blurEffect);
        }
    }

    private void applyBlurLite() {
        View mainView = mView.findViewById(R.id.main);


        mainView.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {

                float radius = getResources().getDimension(R.dimen.corner_radius); // 30dp
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });


        mainView.setClipToOutline(true);


        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            RenderEffect blurEffect = RenderEffect.createBlurEffect(85f, 85f, Shader.TileMode.CLAMP);
             mainView.setRenderEffect(blurEffect);
        }
    }



    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        landscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE;
        // Sideways means turned from the screen's natural orientation, so a tablet or a
        // foldable's inner screen that is landscape by nature still shows the island.
        rotation = CutoutPosition.displayRotation(this);
        if (mView == null) return;
        // The core only reports a change once the screen is back in its natural orientation.
        if (resolutionChanged()) {
            // Screen resolution changed (e.g. FHD+ <-> WQHD+, or another screen on a foldable):
            // re-measure the camera and re-place the island.
            if (recomputeCutoutDefault()) cutoutPending = false;
            rebuildOverlay();
            return;
        }
        // The camera is only measured upright (the core answers "not found" otherwise).
        if (cutoutPending && recomputeCutoutDefault()) {
            // Started turned: now the camera can be found, move to it.
            cutoutPending = false;
            placeIsland();
        }
        applyIslandVisibility();
    }

    /** Moves the island to the saved (or camera) position without rebuilding it. */
    private void placeIsland() {
        applyMetrics();
        if (!(mView.getLayoutParams() instanceof WindowManager.LayoutParams)) return;
        WindowManager.LayoutParams p = (WindowManager.LayoutParams) mView.getLayoutParams();
        p.y = y;
        if (!islandExpanded()) p.x = x;
        try {
            if (mView.getParent() != null) mWindowManager.updateViewLayout(mView, p);
        } catch (Throwable t) {
            Log.w("OverlayService", "Could not move the island", t);
        }
    }

    /** Shows the island, or hides it while locked, sideways or during a screenshot. */
    private void applyIslandVisibility() {
        if (mView == null) return;
        if (!shouldShow()) {
            mView.setVisibility(View.INVISIBLE);
            hideBubble();
        } else {
            mView.setVisibility(View.VISIBLE);
            refreshBubble();
        }
    }

    // ------------------------------------------------------------ lock screen and screen size

    private boolean screenLocked = false;

    private boolean isKeyguardLocked() {
        try {
            android.app.KeyguardManager km = (android.app.KeyguardManager) getSystemService(KEYGUARD_SERVICE);
            return km != null && km.isKeyguardLocked();
        } catch (Throwable t) {
            return false;
        }
    }

    /** False while sideways, locked (unless shown on the lock screen) or during a screenshot. */
    private boolean shouldShow() {
        return LayoutCore.visible(landscape, rotation, screenLocked, isKeyguardLocked(),
                sharedPreferences.getBoolean("enable_on_lockscreen", false), isOverlayHiddenByScreenshot);
    }

    /** Re-reads the screen size; true when the portrait resolution or density changed. */
    private boolean resolutionChanged() {
        int oldW = metrics.widthPixels, oldH = metrics.heightPixels;
        float oldDensity = metrics.density;
        DisplayMetrics now = new DisplayMetrics();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Rect bounds = mWindowManager.getCurrentWindowMetrics().getBounds();
            now.widthPixels = bounds.width();
            now.heightPixels = bounds.height();
        } else {
            //noinspection deprecation
            mWindowManager.getDefaultDisplay().getMetrics(now);
        }
        now.density = getResources().getDisplayMetrics().density;
        LayoutCore.Resolution r = LayoutCore.resolution(oldW, oldH, oldDensity, now.widthPixels, now.heightPixels,
                now.density, rotation);
        if (!r.portrait) return false; // not portrait yet: measure again once it is
        metrics.widthPixels = now.widthPixels;
        metrics.heightPixels = now.heightPixels;
        metrics.density = now.density;
        return r.changed;
    }

    /** Size of the cover / icon inside the small island, in pixels. */
    public int coverSize() {
        return layout != null ? layout.coverSize : Math.round(minHeight * 0.65f);
    }

    /** Width of the open island (screen width less a small margin), in pixels. */
    public int expandedWidth() {
        return layout != null ? layout.expandedWidth : Math.min(metrics.widthPixels - dpToInt(15), dpToInt(480));
    }

    /** Island sizes and position from the core (settings, screen size, camera position). */
    private LayoutCore.Metrics layout;

    private void applyMetrics() {
        layout = LayoutCore.metrics(getResources().getDisplayMetrics().density, metrics.widthPixels,
                metrics.heightPixels, sharedPreferences, defaultXPercent, defaultYPercent);
        minWidth = layout.minWidth;
        minHeight = layout.minHeight;
        gap = layout.gap;
        x = layout.x;
        y = layout.y;
    }

    // ------------------------------------------------------------ gestures on the idle island

    private long lastIdleTap = 0;
    private final Runnable singleTapRunnable = () -> runGesture("gesture_tap");

    private JSONObject gestureSettings() {
        return GestureCore.settings(sharedPreferences);
    }

    private String gestureAction(String key) {
        return GestureCore.action(key, gestureSettings());
    }

    /** Runs the action for a gesture key; false when nothing is configured. */
    private boolean runGesture(String key) {
        String action = gestureAction(key);
        if (action == null || QuickActions.NONE.equals(action)) return false;
        haptic(HapticFeedbackConstants.VIRTUAL_KEY);
        if (QuickActions.SCREENSHOT.equals(action) && mView != null && mView.getVisibility() == View.VISIBLE) {
            // Take the island out of the picture first, then capture.
            hideOverlayOnScreenshot();
            mHandler.postDelayed(() -> QuickActions.run(this, action, this::showCard), 250);
            return true;
        }
        return QuickActions.run(this, action, this::showCard);
    }

    private void onIdleTap() {
        GestureCore.Tap t = GestureCore.tap(SystemClock.uptimeMillis(), lastIdleTap, gestureSettings());
        if (t.cancelPending) mHandler.removeCallbacks(singleTapRunnable);
        lastIdleTap = t.lastTapMs;
        switch (t.run) {
            case "double_tap":
                runGesture("gesture_double_tap");
                break;
            case "later":
                // Wait to see whether a second tap follows.
                mHandler.postDelayed(singleTapRunnable, t.delayMs);
                break;
            default:
                runGesture("gesture_tap");
                break;
        }
    }

    /** Opens a quick card (sliders or favorite apps) in the island. */
    public void showCard(String card) {
        if (!sharedPreferences.getBoolean("CardsPlugin_enabled", true)) {
            Toast.makeText(this, "Quick Cards is turned off in OmniLand", Toast.LENGTH_SHORT).show();
            return;
        }
        plugins.stream().filter(p -> p instanceof CardsPlugin).findFirst()
                .ifPresent(p -> ((CardsPlugin) p).show(card));
    }

    // ------------------------------------------------------------ smooth animation

    /**
     * Resizes the island with a single animator that updates the window once per
     * frame (the classic path runs separate height, width and x animators, each
     * forcing its own window relayout). A hardware layer is used while it runs.
     * Switch off with the "Smooth animations" setting to get the classic path.
     */
    private void animateOverlaySmooth(LayoutCore.Anim target, CallBack callBackStart, CallBack callBackEnd,
                                      CallBack onChange) {
        final View view = mView;
        WindowManager.LayoutParams params = (WindowManager.LayoutParams) view.getLayoutParams();
        final int startH = params.height;
        final int startW = view.getMeasuredWidth();
        final int startX = params.x;
        final int h = target.height;
        final int w = target.width;
        final int targetX = target.x;
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(target.durationMs);
        animator.setInterpolator(target.overshoot > 0 ? new OvershootInterpolator(target.overshoot)
                : new DecelerateInterpolator());
        animator.addUpdateListener(a -> {
            float f = (float) a.getAnimatedValue();
            float linear = a.getAnimatedFraction();
            params.height = Math.max(1, (int) (startH + (h - startH) * f));
            params.width = Math.max(1, Math.abs((int) (startW + (w - startW) * f)));
            params.x = (int) (startX + (targetX - startX) * linear);
            if (view != mView) return; // the island was rebuilt meanwhile
            if (onChange != null) onChange.onChange(linear);
            if (view.getParent() != null) mWindowManager.updateViewLayout(view, params);
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationStart(Animator animation) {
                hideBubble();
                view.setLayerType(View.LAYER_TYPE_HARDWARE, null);
                callBackStart.onFinish();
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                view.setLayerType(View.LAYER_TYPE_NONE, null);
                if (islandAnimator == animation) {
                    islandAnimator = null;
                    islandAnimatorEnd = null;
                    islandAnimatorView = null;
                }
                if (view != mView) return; // the island was rebuilt meanwhile
                callBackEnd.onFinish();
                if (target.wrapAfter) {
                    params.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                }
                params.x = targetX;
                if (view.getParent() != null) mWindowManager.updateViewLayout(view, params);
                refreshBubble();
            }
        });
        islandAnimator = animator;
        islandAnimatorEnd = callBackEnd;
        islandAnimatorView = view;
        animator.start();
    }

    private ValueAnimator islandAnimator;
    /** End callback and view of the running island animation. */
    private CallBack islandAnimatorEnd;
    private View islandAnimatorView;
    /** Height / position animators of the classic path that run next to islandAnimator. */
    private final ArrayList<ValueAnimator> extraAnimators = new ArrayList<>();

    /** Stops a running island animation without running its callbacks (used before a rebuild). */
    private void stopIslandAnimation() {
        ValueAnimator a = islandAnimator;
        View v = islandAnimatorView;
        islandAnimator = null;
        islandAnimatorEnd = null;
        islandAnimatorView = null;
        ArrayList<ValueAnimator> all = new ArrayList<>(extraAnimators);
        extraAnimators.clear();
        if (a != null) all.add(a);
        for (ValueAnimator anim : all) {
            anim.removeAllUpdateListeners();
            anim.removeAllListeners();
            anim.cancel();
        }
        if (v != null) v.setLayerType(View.LAYER_TYPE_NONE, null);
    }

    /**
     * Stops the running animation so a new one can take over from the island's current
     * size. Its end callback still runs (plugins finish their open/close state), but not
     * its final resize. Callbacks may start a follow-up animation; that is cut short too.
     */
    private void supersedeIslandAnimation() {
        for (int i = 0; i < 4 && islandAnimator != null; i++) {
            CallBack end = islandAnimatorEnd;
            View v = islandAnimatorView;
            stopIslandAnimation();
            if (end != null && v == mView) {
                try {
                    end.onFinish();
                } catch (Throwable t) {
                    Log.w("OverlayService", "Animation end failed", t);
                }
            }
        }
        stopIslandAnimation();
    }

    // ------------------------------------------------------------ wallpaper colour

    /**
     * A rich, dark island colour taken from the wallpaper itself. Uses the colours
     * Android extracts from the wallpaper (Android 8.1+), so it follows the real
     * wallpaper on every brand, including phones without Google's Material You
     * palette (which otherwise fall back to a default blue).
     */
    private Integer wallpaperIslandColor() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return null;
        try {
            android.app.WallpaperManager wm = android.app.WallpaperManager.getInstance(this);
            android.app.WallpaperColors colors = wm.getWallpaperColors(android.app.WallpaperManager.FLAG_SYSTEM);
            if (colors == null) return null;
            // The core picks the most colourful of the main colours and darkens it.
            Color[] candidates = {colors.getPrimaryColor(), colors.getSecondaryColor(), colors.getTertiaryColor()};
            int n = 0;
            int[] argb = new int[candidates.length];
            for (Color c : candidates) {
                if (c != null) argb[n++] = c.toArgb();
            }
            return ColorCore.fromWallpaper(Arrays.copyOf(argb, n));
        } catch (Throwable t) {
            Log.w("OverlayService", "Could not read wallpaper colours", t);
            return null;
        }
    }

    // ------------------------------------------------------------ haptics

    private void haptic(int type) {
        if (mView == null || !sharedPreferences.getBoolean("haptics_enabled", true)) return;
        try {
            mView.performHapticFeedback(type, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING);
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------ island colour from plugins

    private Integer colorOverride = null;
    private boolean imageBackground = false;

    /** Temporarily colours the island (e.g. from the album art). Cleared on unbind. */
    public void setIslandColorOverride(int c) {
        colorOverride = c;
        applyIslandColor();
    }

    public void clearIslandColorOverride() {
        if (colorOverride == null) return;
        colorOverride = null;
        applyIslandColor();
    }

    private int currentIslandColor() {
        return colorOverride != null ? colorOverride : color;
    }

    private void applyIslandColor() {
        if (mView == null || imageBackground) return;
        int c = currentIslandColor();
        textColor = ColorCore.textColor(c);
        mView.setBackgroundTintList(ColorStateList.valueOf(c));
        View main = mView.findViewById(R.id.main);
        if (main != null) main.setBackgroundTintList(ColorStateList.valueOf(c));
        if (bubbleView != null) bubbleView.setBackgroundTintList(ColorStateList.valueOf(c));
        if (binded_plugin != null) {
            try {
                binded_plugin.onTextColorChange();
            } catch (Throwable ignored) {
            }
        }
    }

    // ------------------------------------------------------------ second activity bubble

    private FrameLayout bubbleView;
    private ImageView bubbleIcon;
    private WindowManager.LayoutParams bubbleParams;
    private String bubblePluginId;

    /** Puts a plugin in front of the others (bubble tap, or an incoming call). */
    public void promote(BasePlugin plugin) {
        if (!QueueCore.promote(queued, plugin.getID())) {
            // Stale bubble (that activity already ended).
            refreshBubble();
            return;
        }
        bindPlugin();
    }

    /** Plugins call this when the icon they'd show in the bubble changes. */
    public void refreshBubble() {
        mHandler.removeCallbacks(bubbleUpdater);
        mHandler.postDelayed(bubbleUpdater, 60);
    }

    private final Runnable bubbleUpdater = this::updateBubble;

    private boolean islandExpanded() {
        if (mView == null) return false;
        return LayoutCore.expanded(mView.getWidth(), mView.getHeight(), metrics.widthPixels, minHeight);
    }

    private void updateBubble() {
        try {
            if (mView == null) {
                hideBubble();
                return;
            }
            List<String> candidates = QueueCore.bubbleCandidates(queued, mView.getVisibility() == View.VISIBLE,
                    islandExpanded(), sharedPreferences.getBoolean("split_bubble", true));
            Drawable icon = null;
            String id = null;
            for (String qid : candidates) {
                BasePlugin p = findPlugin(qid);
                icon = p != null ? p.getMiniIcon() : null;
                if (icon != null) {
                    id = qid;
                    break;
                }
            }
            if (icon == null) {
                hideBubble();
                return;
            }
            ensureBubble();
            bubbleIcon.setImageDrawable(icon);
            bubblePluginId = id;
            positionBubble();
            bubbleView.setVisibility(View.VISIBLE);
        } catch (Throwable t) {
            Log.w("OverlayService", "Bubble update failed", t);
            hideBubble();
        }
    }

    private void ensureBubble() {
        if (bubbleView != null) return;
        bubbleView = new FrameLayout(this);
        bubbleView.setBackgroundResource(R.drawable.rounded_corner);
        bubbleView.setBackgroundTintList(ColorStateList.valueOf(currentIslandColor()));
        bubbleIcon = new ImageView(this);
        bubbleIcon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        bubbleIcon.setClipToOutline(true);
        bubbleIcon.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        int pad = dpToInt(6);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        lp.setMargins(pad, pad, pad, pad);
        bubbleView.addView(bubbleIcon, lp);
        bubbleView.setOnClickListener(v -> {
            haptic(HapticFeedbackConstants.VIRTUAL_KEY);
            final String id = bubblePluginId;
            if (id == null) return;
            BasePlugin p = findPlugin(id);
            if (p != null) promote(p);
        });
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
        bubbleParams = getParams(minHeight, minHeight, flags);
        bubbleParams.gravity = Gravity.TOP | Gravity.CENTER;
        bubbleParams.y = y;
        bubbleView.setVisibility(View.GONE);
        mWindowManager.addView(bubbleView, bubbleParams);
    }

    private void positionBubble() {
        WindowManager.LayoutParams p = (WindowManager.LayoutParams) mView.getLayoutParams();
        // Right of the island, or on the left if it would run off the right edge.
        int[] b = LayoutCore.bubble(p.x, p.y, mView.getWidth(), mView.getHeight(), minHeight,
                layout != null ? layout.bubbleSpacing : dpToInt(6), metrics.widthPixels);
        bubbleParams.x = b[0];
        bubbleParams.y = b[1];
        bubbleParams.width = b[2];
        bubbleParams.height = b[2];
        mWindowManager.updateViewLayout(bubbleView, bubbleParams);
    }

    private void hideBubble() {
        if (bubbleView != null) bubbleView.setVisibility(View.GONE);
    }

    private void removeBubble() {
        try {
            if (bubbleView != null && bubbleView.getParent() != null) mWindowManager.removeViewImmediate(bubbleView);
        } catch (Throwable ignored) {
        }
        bubbleView = null;
        bubbleIcon = null;
    }

    public int dpToInt(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        mHandler.removeCallbacks(unlockWatch);
        Broadcasts.unregister(this, broadcastReceiver);
        removeBubble();
        try {
            if (mView != null && mView.getParent() != null) mWindowManager.removeView(mView);
        } catch (Throwable ignored) {
        }
        plugins.forEach(p -> {
            try {
                p.onDestroy();
            } catch (Throwable ignored) {
            }
        });
        Runtime.getRuntime().exit(0);
    }

    public final Handler mHandler = new Handler();


    private View mView;

    public WindowManager mWindowManager;


}
