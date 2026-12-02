package com.theglitchh.NothingLand.utils;

import android.content.Context;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.view.Display;
import android.view.DisplayCutout;
import android.view.Surface;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;

import com.theglitchh.NothingLand.core.LayoutCore;

/**
 * Works out a default pill position centred on the front-camera cutout, so the
 * island lines up with the camera on any phone without manual adjustment.
 * Only used while the user has not set a position themselves.
 */
public final class CutoutPosition {
    /** Old defaults, tuned for Nothing phones. Used when no cutout is found. */
    public static final float LEGACY_X = 0f;
    public static final float LEGACY_Y = 0.67f;

    private CutoutPosition() {
    }

    /**
     * @param pillHeightDp height of the collapsed pill, in dp
     * @return {xPercent, yPercent} in the same units as the overlay_x / overlay_y
     * settings, or null when no top cutout can be detected (Android 10 and older,
     * phones without a punch hole, or turned away from the natural orientation).
     */
    public static float[] compute(Context context, float pillHeightDp) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null;
        try {
            WindowManager wm = context.getSystemService(WindowManager.class);
            if (wm == null) return null;
            WindowMetrics metrics = wm.getCurrentWindowMetrics();
            WindowInsets insets = metrics.getWindowInsets();
            DisplayCutout cutout = insets.getDisplayCutout();
            if (cutout == null) return null;
            Rect camera = cutout.getBoundingRectTop();
            if (camera == null || camera.isEmpty()) return null;
            Rect screen = metrics.getBounds();
            if (screen.width() <= 0 || screen.height() <= 0) return null;

            // The maths (centre on the camera, clamp to the slider ranges) is in the core.
            // The rotation tells it whether "top" is the screen's natural top edge.
            return LayoutCore.cutout(camera.left, camera.top, camera.right, camera.bottom,
                    screen.width(), screen.height(), pillHeightDp,
                    context.getResources().getDisplayMetrics().density, displayRotation(context));
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * How far the main display is turned from its natural orientation, in degrees
     * (0, 90, 180 or 270), or -1 when unknown. Natural is portrait on phones but
     * landscape on tablets and some foldable inner screens.
     */
    public static int displayRotation(Context context) {
        try {
            // DisplayManager works from any context (the accessibility service too).
            DisplayManager dm = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
            Display d = dm != null ? dm.getDisplay(Display.DEFAULT_DISPLAY) : null;
            if (d == null) return -1;
            switch (d.getRotation()) {
                case Surface.ROTATION_0:
                    return 0;
                case Surface.ROTATION_90:
                    return 90;
                case Surface.ROTATION_180:
                    return 180;
                case Surface.ROTATION_270:
                    return 270;
                default:
                    return -1;
            }
        } catch (Throwable t) {
            return -1;
        }
    }

}
