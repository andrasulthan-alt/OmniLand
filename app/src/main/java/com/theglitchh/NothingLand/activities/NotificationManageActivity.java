package com.theglitchh.NothingLand.activities;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.theglitchh.NothingLand.R;
import com.theglitchh.NothingLand.utils.NotificationAppMeta;
import com.theglitchh.NothingLand.utils.adapters.NotificationManageAppsAdapter;
import com.google.android.material.appbar.MaterialToolbar;

import com.theglitchh.NothingLand.core.SettingsCore;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public class NotificationManageActivity extends AppCompatActivity implements SharedPreferences.OnSharedPreferenceChangeListener {
    private NotificationManageAppsAdapter adapter;
    private SharedPreferences sharedPreferences;

    @Override
    public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String s) {
        Intent intent = new Intent(getPackageName() + ".NOTIFICATION_APPS_UPDATE");
        intent.putExtra("apps", SettingsCore.notifyAppsStored(sharedPreferences));
        com.theglitchh.NothingLand.utils.Broadcasts.send(this, intent);
    }

    @SuppressLint("RestrictedApi")
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.manage_notification_layout);
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        sharedPreferences = getSharedPreferences(getPackageName(), MODE_PRIVATE);
        // Fresh install: every app on (all switches on), until the user picks.
        SettingsCore.seedNotifyApps(sharedPreferences);
        getSupportActionBar().setDefaultDisplayHomeAsUpEnabled(true);
        RecyclerView recyclerView = findViewById(R.id.recycler_view);
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        ArrayList<NotificationAppMeta> apps = new ArrayList<>();
        ArrayList<String> apps_enabled = NotificationManageAppsAdapter.parseEnabledApps(SettingsCore.notifyAppsStored(sharedPreferences));
        // avoid blocking ui
        new Thread(() -> {
            PackageManager pm = getPackageManager();
            List<ApplicationInfo> infos = pm.getInstalledApplications(PackageManager.GET_META_DATA);
            for (ApplicationInfo info : infos) {
                // Also preinstalled apps people open (e.g. Samsung Messages, Phone,
                // Calendar): only user-installed or updated apps were listed before, so
                // those could never be switched on.
                boolean userApp = ((info.flags & ApplicationInfo.FLAG_SYSTEM) == 0) || ((info.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0);
                if (userApp || pm.getLaunchIntentForPackage(info.packageName) != null) {
                    NotificationAppMeta meta = new NotificationAppMeta(pm.getApplicationLabel(info).toString(), info.packageName, info.loadIcon(pm));
                    meta.enabled = apps_enabled.contains("all") || apps_enabled.contains(info.packageName);
                    apps.add(meta);
                }
            }
            // Alphabetical, so an app can actually be found in the list.
            apps.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
            runOnUiThread(() -> {
                adapter = new NotificationManageAppsAdapter(sharedPreferences, apps);
                recyclerView.setAdapter(adapter);
            });
        }).start();
        sharedPreferences.registerOnSharedPreferenceChangeListener(this);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        adapter = null;
        sharedPreferences.unregisterOnSharedPreferenceChangeListener(this);
    }

    @Override
    public boolean onPrepareOptionsMenu(@NonNull Menu menu) {
        getMenuInflater().inflate(R.menu.notifications_top_bar_menu, menu);
        return super.onPrepareOptionsMenu(menu);
    }

    @SuppressLint("NotifyDataSetChanged")
    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        } else {
            if (adapter != null && adapter.apps != null) {
                // Everything off when any app is on, else everything on (the core decides).
                ArrayList<String> all = new ArrayList<>();
                for (NotificationAppMeta app : adapter.apps) all.add(app.package_name);
                JSONObject r = SettingsCore.notifyToggleAll(SettingsCore.notifyAppsStored(sharedPreferences), all);
                boolean on = r != null ? r.optBoolean("enabled", false) : adapter.apps.stream().noneMatch(x -> x.enabled);
                String csv = r != null ? r.optString("csv", "") : (on ? String.join(",", all) : "");
                for (NotificationAppMeta app : adapter.apps) app.enabled = on;
                sharedPreferences.edit().putString(SettingsCore.NOTIFY_APPS, csv).apply();
                adapter.notifyDataSetChanged();
            }
        }
        return super.onOptionsItemSelected(item);
    }
}
