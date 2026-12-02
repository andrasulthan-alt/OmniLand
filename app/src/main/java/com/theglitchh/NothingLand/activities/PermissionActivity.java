package com.theglitchh.NothingLand.activities;

import static com.theglitchh.NothingLand.activities.AppearanceActivity.IMAGE_PICK_CODE;
import static com.theglitchh.NothingLand.activities.AppearanceActivity.PERMISSION_REQUEST_CODE;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.CheckBox;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationManagerCompat;

import com.theglitchh.NothingLand.R;
import com.theglitchh.NothingLand.core.SettingsCore;
import com.theglitchh.NothingLand.services.NotiService;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONObject;

public class PermissionActivity extends AppCompatActivity {
    /** The microphone (visualizer) was asked for on this screen and refused: it's optional. */
    private boolean audioAnswered = false;

    /** True when OmniLand has notification access (needed for notifications and music). */
    public static boolean notificationAccessGranted(Context context) {
        try {
            return NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_permission);
        findViewById(R.id.notification_access).setOnClickListener(l -> {
            String how = tapAction("notification", notificationAccessGranted(this));
            if ("already".equals(how)) {
                Toast.makeText(this, "This permission is already enabled", Toast.LENGTH_LONG).show();
                return;
            }
            if ("guide_restricted".equals(how)) {
                // Android 13+ also blocks notification access for sideloaded apps
                // ("Restricted setting"): the switch stays greyed out until it's allowed.
                new MaterialAlertDialogBuilder(this)
                        .setTitle("One extra step on Android 13+")
                        .setMessage("If OmniLand's switch is greyed out or shows \"Restricted setting\":\n" +
                                "1. Open OmniLand's App Info page\n" +
                                "2. Tap the 3-dot menu (top right)\n" +
                                "3. Tap \"Allow restricted settings\"\n" +
                                "4. Come back here and turn on notification access")
                        .setPositiveButton("Notification access", (d, w) -> openNotificationAccess())
                        .setNeutralButton("Open App Info", (d, w) -> openAppInfo())
                        .setNegativeButton("Cancel", null)
                        .show();
            } else {
                openNotificationAccess();
            }
        });
        findViewById(R.id.record_audio).setOnClickListener(l -> {
            if ("already".equals(tapAction("audio", granted(Manifest.permission.RECORD_AUDIO)))) {
                Toast.makeText(this, "This permission is already enabled", Toast.LENGTH_LONG).show();
                return;
            }
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.RECORD_AUDIO}, 101);
        });

        findViewById(R.id.storage_access).setOnClickListener(l -> {
            // READ_MEDIA_IMAGES on Android 13+, the legacy storage permission before.
            String permission = storagePermission();
            if ("already".equals(tapAction("storage", granted(permission)))) {
                Toast.makeText(this, "Permissions already granted", Toast.LENGTH_LONG).show();
                return;
            }
            ActivityCompat.requestPermissions(this, new String[]{permission}, IMAGE_PICK_CODE);
        });
    }

    private boolean granted(String permission) {
        return ActivityCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED;
    }

    private String storagePermission() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                ? Manifest.permission.READ_MEDIA_IMAGES : Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    /** The core's answer to a tapped row: "already", "guide_restricted", "open" or "request". */
    private String tapAction(String item, boolean granted) {
        JSONObject r = SettingsCore.permissionTap(item, granted, Build.VERSION.SDK_INT);
        if (r != null) return r.optString("action", "open");
        if (granted) return "already";
        return "notification".equals(item) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                ? "guide_restricted" : "open";
    }

    /** Opens OmniLand's own notification access page, or the list on phones without it. */
    private void openNotificationAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                Intent detail = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS);
                detail.putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                        new ComponentName(this, NotiService.class).flattenToString());
                startActivity(detail);
                return;
            } catch (Exception ignored) {
                // Not on this phone: fall back to the list.
            }
        }
        try {
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            Toast.makeText(this, "Please select OmniLand", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            openAppInfo();
        }
    }

    private void openAppInfo() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 101 && grantResults.length > 0) {
            boolean ok = grantResults[0] == PackageManager.PERMISSION_GRANTED;
            boolean canAskAgain = ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.RECORD_AUDIO);
            JSONObject r = SettingsCore.audioResult(ok, canAskAgain);
            if (r != null ? r.optBoolean("audio_answered", false) : !ok) audioAnswered = true;
            if (r != null ? r.optBoolean("open_app_info", false) : (!ok && !canAskAgain)) {
                // "Don't allow" twice: Android won't ask again, so tapping did nothing.
                Toast.makeText(this, "Allow the microphone under Permissions to see the visualizer", Toast.LENGTH_LONG).show();
                openAppInfo();
                return;
            }
        }
        // onResume runs again after the permission dialog closes; it refreshes the checks.
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean notif = notificationAccessGranted(this);
        boolean audio = granted(Manifest.permission.RECORD_AUDIO);
        boolean storage = granted(storagePermission());
        // Ticks follow the real state both ways (a permission taken away while this
        // screen was open stayed ticked before).
        ((CheckBox) findViewById(R.id.notification_access_checkbox)).setChecked(notif);
        ((CheckBox) findViewById(R.id.record_audio_checkbox)).setChecked(audio);
        ((CheckBox) findViewById(R.id.storage_access_checkbox)).setChecked(storage);

        // Only notification access is required. The microphone (visualizer) and the image
        // permission are optional: done once the microphone is granted or was refused here.
        JSONObject r = SettingsCore.permissionScreen(notif, audio, audioAnswered, storage, Build.VERSION.SDK_INT);
        boolean done = r != null ? r.optBoolean("finish", false) : notif && (audio || audioAnswered);
        if (done) finish();
    }
}
