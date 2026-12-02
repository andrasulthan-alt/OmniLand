package com.theglitchh.NothingLand.utils;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Build;
import android.provider.MediaStore;
import android.util.Log;
import android.widget.Toast;

import com.theglitchh.NothingLand.core.SettingsCore;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Actions that can be attached to gestures on the idle island (tap, double tap,
 * long press, swipes). Stored in settings as short ids; "app:<package>" opens an app.
 */
public final class QuickActions {
    public static final String NONE = "none";
    public static final String FLASHLIGHT = "flashlight";
    public static final String CAMERA = "camera";
    public static final String SLIDERS = "sliders";
    public static final String APPS = "apps";
    public static final String HOME = "home";
    public static final String BACK = "back";
    public static final String RECENTS = "recents";
    public static final String NOTIFICATIONS = "notifications";
    public static final String QUICK_SETTINGS = "quick_settings";
    public static final String SCREENSHOT = "screenshot";
    public static final String LOCK = "lock";
    public static final String OPEN_APP = "app";
    public static final String APP_PREFIX = "app:";

    /** Ids and labels shown in the gesture settings, in the same order (the core has the same table). */
    public static final String[] IDS = {NONE, FLASHLIGHT, CAMERA, SLIDERS, APPS, HOME, BACK, RECENTS,
            NOTIFICATIONS, QUICK_SETTINGS, SCREENSHOT, LOCK, OPEN_APP};
    public static final String[] LABELS = {"Nothing", "Flashlight on/off", "Open camera",
            "Sliders card (brightness, volume, flashlight)", "Favorite apps card", "Go home", "Back",
            "Recent apps", "Open notifications", "Open quick settings", "Take screenshot", "Lock screen",
            "Open an app…"};

    private QuickActions() {
    }

    /** Human readable label for a stored action id. */
    public static String label(Context context, String action) {
        String appLabel = null;
        if (action != null && action.startsWith(APP_PREFIX)) {
            try {
                ApplicationInfo info = context.getPackageManager().getApplicationInfo(action.substring(APP_PREFIX.length()), 0);
                appLabel = String.valueOf(context.getPackageManager().getApplicationLabel(info));
            } catch (Exception ignored) {
                // Uninstalled: the core shows the package name.
            }
        }
        String core = SettingsCore.actionLabel(action, appLabel);
        if (core != null) return core;
        if (action == null) return LABELS[0];
        if (action.startsWith(APP_PREFIX)) {
            return "Open " + (appLabel != null ? appLabel : action.substring(APP_PREFIX.length()));
        }
        for (int i = 0; i < IDS.length; i++) {
            if (IDS[i].equals(action)) return LABELS[i];
        }
        return LABELS[0];
    }

    /**
     * Runs an action. Returns false when nothing was done (action "none" or unknown),
     * so the caller can fall back to its default behaviour.
     */
    public static boolean run(AccessibilityService service, String action, CardOpener cards) {
        if (action == null || NONE.equals(action)) return false;
        try {
            // The core resolves the stored id: "app" with a package, "unsupported" on
            // phones too old for it, or the action itself.
            JSONObject a = SettingsCore.action(action, Build.VERSION.SDK_INT);
            String kind = a != null ? a.optString("kind", NONE) : action;
            if (a == null && action.startsWith(APP_PREFIX)) kind = OPEN_APP;
            switch (kind) {
                case NONE:
                    return false;
                case OPEN_APP:
                    return launchApp(service, a != null ? a.optString("pkg", "") : action.substring(APP_PREFIX.length()));
                case "unsupported":
                    Toast.makeText(service, a != null ? a.optString("message", "Not available on this phone")
                            : "Not available on this phone", Toast.LENGTH_SHORT).show();
                    return true;
                case FLASHLIGHT:
                    toggleTorch(service);
                    return true;
                case CAMERA:
                    Intent camera = new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA);
                    camera.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    service.startActivity(camera);
                    return true;
                case SLIDERS:
                case APPS:
                    if (cards != null) cards.openCard(kind);
                    return true;
                case HOME:
                    return service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME);
                case BACK:
                    return service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
                case RECENTS:
                    return service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS);
                case NOTIFICATIONS:
                    return service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS);
                case QUICK_SETTINGS:
                    return service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS);
                // Older phones get "unsupported" from the core before reaching these.
                case SCREENSHOT:
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false;
                    return service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT);
                case LOCK:
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false;
                    return service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN);
                default:
                    return false;
            }
        } catch (Exception e) {
            Log.w("QuickActions", "Action failed: " + action, e);
            Toast.makeText(service, "Couldn't run that action", Toast.LENGTH_SHORT).show();
            return true;
        }
    }

    /** Something that can open a quick card (implemented by the overlay service). */
    public interface CardOpener {
        void openCard(String card);
    }

    public static boolean launchApp(Context context, String pkg) {
        PackageManager pm = context.getPackageManager();
        Intent intent = pm.getLaunchIntentForPackage(pkg);
        if (intent == null) {
            Toast.makeText(context, "App not installed", Toast.LENGTH_SHORT).show();
            return true;
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        context.startActivity(intent);
        return true;
    }

    // ---------------------------------------------------------------- flashlight

    private static boolean torchOn = false;
    private static boolean torchCallbackRegistered = false;

    /**
     * The camera whose flash we use as the flashlight. Phones with several cameras can
     * report brightness levels on only one of them, so all are listed and the core
     * picks (a back camera first, then the most brightness levels).
     */
    private static String backCameraWithFlash(CameraManager cm) throws Exception {
        JSONArray cams = new JSONArray();
        String firstWithFlash = null;
        for (String id : cm.getCameraIdList()) {
            CameraCharacteristics c = cm.getCameraCharacteristics(id);
            boolean flash = Boolean.TRUE.equals(c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE));
            if (flash && firstWithFlash == null) firstWithFlash = id;
            Integer facing = c.get(CameraCharacteristics.LENS_FACING);
            int levels = 1;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Integer max = c.get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL);
                if (max != null && max > 1) levels = max;
            }
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("flash", flash);
            o.put("back", facing != null && facing == CameraCharacteristics.LENS_FACING_BACK);
            o.put("levels", levels);
            cams.put(o);
        }
        String best = SettingsCore.torchCamera(cams);
        // Without the core: any camera with a flash.
        return best != null ? best : firstWithFlash;
    }

    /**
     * The flashlight camera's id, or null when the phone has none. Looking it up lists
     * every camera, so callers that set the flashlight often (a slider) keep it.
     */
    public static String torchCameraId(Context context) {
        try {
            return backCameraWithFlash((CameraManager) context.getSystemService(Context.CAMERA_SERVICE));
        } catch (Exception e) {
            return null;
        }
    }

    /** Current flashlight strength (Android 13+), or -1 when off or unknown. */
    public static int torchStrength(Context context) {
        if (!torchOn) return -1;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                CameraManager cm = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
                String id = backCameraWithFlash(cm);
                if (id != null) return cm.getTorchStrengthLevel(id);
            } catch (Exception ignored) {
            }
        }
        return -1;
    }

    public static void watchTorch(CameraManager cm) {
        if (torchCallbackRegistered) return;
        torchCallbackRegistered = true;
        cm.registerTorchCallback(new CameraManager.TorchCallback() {
            @Override
            public void onTorchModeChanged(String cameraId, boolean enabled) {
                torchOn = enabled;
            }
        }, null);
    }

    public static boolean isTorchOn() {
        return torchOn;
    }

    public static void toggleTorch(Context context) {
        setTorch(context, !torchOn);
    }

    public static void setTorch(Context context, boolean on) {
        try {
            CameraManager cm = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
            String id = backCameraWithFlash(cm);
            if (id == null) {
                Toast.makeText(context, "No flashlight on this phone", Toast.LENGTH_SHORT).show();
                return;
            }
            watchTorch(cm);
            cm.setTorchMode(id, on);
            torchOn = on;
        } catch (Exception e) {
            Log.w("QuickActions", "Torch failed", e);
            Toast.makeText(context, "Flashlight is busy (camera in use?)", Toast.LENGTH_SHORT).show();
        }
    }

    /** Max flashlight brightness level, or 1 when the phone only supports on/off. */
    public static int torchMaxLevel(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return 1;
        try {
            CameraManager cm = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
            String id = backCameraWithFlash(cm);
            if (id == null) return 1;
            Integer max = cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL);
            return max == null || max < 1 ? 1 : max;
        } catch (Exception e) {
            return 1;
        }
    }

    /** Sets flashlight brightness (level 0 = off). Falls back to on/off on older phones. */
    public static void setTorchLevel(Context context, int level) {
        int max = torchMaxLevel(context);
        JSONObject how = SettingsCore.torchLevel(level, max, Build.VERSION.SDK_INT);
        applyTorch(context, how != null ? how.optString("mode", "on") : (level <= 0 ? "off" : "on"),
                how != null ? how.optInt("level", 1) : 1);
    }

    /** Sets the flashlight the way the core said: "off", "on" or "strength" with a level. */
    public static void applyTorch(Context context, String mode, int level) {
        if ("none".equals(mode)) return;
        if ("off".equals(mode)) {
            setTorch(context, false);
            return;
        }
        if ("strength".equals(mode) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                CameraManager cm = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
                String id = backCameraWithFlash(cm);
                if (id != null) {
                    watchTorch(cm);
                    cm.turnOnTorchWithStrengthLevel(id, level);
                    torchOn = true;
                    return;
                }
            } catch (Exception e) {
                Log.w("QuickActions", "Torch level failed", e);
            }
        }
        setTorch(context, true);
    }

    /**
     * Same as {@link #applyTorch(Context, String, int)} on a known flashlight camera
     * (from {@link #torchCameraId}), without listing the cameras again: used while a
     * slider is dragged. A null id falls back to the lookup.
     */
    public static void applyTorch(Context context, String cameraId, String mode, int level) {
        if (cameraId == null) {
            applyTorch(context, mode, level);
            return;
        }
        if ("none".equals(mode)) return;
        try {
            CameraManager cm = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
            watchTorch(cm);
            if ("strength".equals(mode) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                cm.turnOnTorchWithStrengthLevel(cameraId, level);
                torchOn = true;
            } else {
                boolean on = !"off".equals(mode);
                cm.setTorchMode(cameraId, on);
                torchOn = on;
            }
        } catch (Exception e) {
            // Busy camera, or the id went away: the full path shows the right message.
            applyTorch(context, mode, level);
        }
    }
}
