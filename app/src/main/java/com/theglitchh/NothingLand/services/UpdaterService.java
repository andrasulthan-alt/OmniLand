package com.theglitchh.NothingLand.services;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.IBinder;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.theglitchh.NothingLand.BuildConfig;
import com.theglitchh.NothingLand.R;
import com.android.volley.Request;
import com.android.volley.RequestQueue;
import com.android.volley.toolbox.JsonObjectRequest;
import com.android.volley.toolbox.Volley;
import com.theglitchh.NothingLand.core.UpdateCore;

import org.json.JSONObject;

/**
 * Checks GitHub for a newer OmniLand release and, if there is one, tells the user
 * and opens the release page when tapped. It deliberately does NOT download or
 * install anything itself: installs go through the browser, Obtainium or
 * Komi Store, so the app doesn't need the "install unknown apps" permission.
 */
public class UpdaterService extends Service {

    private static final String CHANNEL_ID = "updates";
    private static final int NOTIFICATION_ID = 1001;

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        String url = UpdateCore.apiUrl(BuildConfig.UPDATE_REPO);
        RequestQueue queue = Volley.newRequestQueue(this);
        JsonObjectRequest request = new JsonObjectRequest(Request.Method.GET, url, (JSONObject) null, release -> {
            try {
                SharedPreferences prefs = getSharedPreferences(getPackageName(), MODE_PRIVATE);
                // The core reads the tag ("14" is a versionCode, "v0.8.5" a version name)
                // and says whether this version was already announced.
                UpdateCore.Result result = UpdateCore.check(release, BuildConfig.VERSION_CODE,
                        BuildConfig.VERSION_NAME, BuildConfig.UPDATE_REPO, prefs.getString(LAST_NOTIFIED, null));
                if (result == null) result = legacyCheck(release);
                if (result.newer) {
                    Intent intent = new Intent(getPackageName() + ".UPDATE_AVAIL");
                    intent.setPackage(getPackageName());
                    intent.putExtra("version", result.name);
                    intent.putExtra("url", result.url);
                    com.theglitchh.NothingLand.utils.Broadcasts.send(this, intent);
                }
                if (result.notify) {
                    // Once per version: opening the app again used to post it again.
                    showUpdateNotification(result.name, result.url);
                    prefs.edit().putString(LAST_NOTIFIED, result.tag).apply();
                }
            } catch (Exception e) {
                Log.w("UpdaterService", "Could not read the latest release", e);
            }
            stopSelf();
        }, error -> {
            Log.w("UpdaterService", "Update check failed", error);
            stopSelf();
        });
        queue.add(request);
    }

    private static final String LAST_NOTIFIED = "update_last_notified";

    /** Without the core: plain versionCode tags only, as before. */
    private static UpdateCore.Result legacyCheck(JSONObject release) throws Exception {
        UpdateCore.Result r = new UpdateCore.Result();
        r.tag = release.getString("tag_name").trim();
        r.newer = Integer.parseInt(r.tag) > BuildConfig.VERSION_CODE;
        r.notify = r.newer;
        r.name = release.optString("name", "a new version");
        r.url = release.optString("html_url", "https://github.com/" + BuildConfig.UPDATE_REPO + "/releases/latest");
        return r;
    }

    private void showUpdateNotification(String versionName, String page) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) return;
        manager.createNotificationChannel(new NotificationChannel(CHANNEL_ID, "App updates",
                NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(Intent.ACTION_VIEW, Uri.parse(page)),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.launcher_foreground)
                .setContentTitle("OmniLand update available")
                .setContentText(versionName + " is out. Tap to open the download page.")
                .setContentIntent(open)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_RECOMMENDATION)
                .build();
        manager.notify(NOTIFICATION_ID, notification);
    }
}
