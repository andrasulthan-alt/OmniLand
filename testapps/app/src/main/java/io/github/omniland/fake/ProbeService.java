package io.github.omniland.fake;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

/**
 * Logs every flashlight change on the device ("OmniProbe: torch camera=0 on=true"), and
 * at start which cameras have a flash, so the test can check that a gesture on the
 * island really switched the flashlight.
 */
public class ProbeService extends Service {
    private static final String TAG = "OmniProbe";
    private CameraManager cameras;
    private CameraManager.TorchCallback callback;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Fake.channels(this, getSystemService(NotificationManager.class));
        startForeground(301, new Notification.Builder(this, Fake.CHANNEL_QUIET)
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle("Watching the flashlight")
                .build());
        if (cameras != null) return START_STICKY;
        cameras = getSystemService(CameraManager.class);
        int withFlash = 0;
        try {
            for (String id : cameras.getCameraIdList()) {
                Boolean flash = cameras.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (Boolean.TRUE.equals(flash)) withFlash++;
                Log.i(TAG, "flash camera=" + id + " available=" + Boolean.TRUE.equals(flash));
            }
        } catch (Exception e) {
            Log.w(TAG, "camera list failed: " + e);
        }
        Log.i(TAG, "cameras with flash: " + withFlash);
        callback = new CameraManager.TorchCallback() {
            @Override
            public void onTorchModeChanged(String cameraId, boolean enabled) {
                Log.i(TAG, "torch camera=" + cameraId + " on=" + enabled);
            }

            @Override
            public void onTorchModeUnavailable(String cameraId) {
                Log.i(TAG, "torch camera=" + cameraId + " unavailable");
            }
        };
        cameras.registerTorchCallback(callback, new Handler(Looper.getMainLooper()));
        Log.i(TAG, "watching");
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (cameras != null && callback != null) cameras.unregisterTorchCallback(callback);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
