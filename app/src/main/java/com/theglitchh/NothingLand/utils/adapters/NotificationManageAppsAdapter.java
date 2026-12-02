package com.theglitchh.NothingLand.utils.adapters;

import android.content.SharedPreferences;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.theglitchh.NothingLand.R;
import com.theglitchh.NothingLand.utils.NotificationAppMeta;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.materialswitch.MaterialSwitch;

import com.theglitchh.NothingLand.core.SettingsCore;

import java.util.ArrayList;

public class NotificationManageAppsAdapter extends RecyclerView.Adapter<NotificationManageAppsAdapter.ViewHolder> {
    public ArrayList<NotificationAppMeta> apps;
    private SharedPreferences sharedPreferences;

    public NotificationManageAppsAdapter(SharedPreferences sharedPreferences, ArrayList<NotificationAppMeta> apps) {
        this.apps = apps;
        this.sharedPreferences = sharedPreferences;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new ViewHolder(LayoutInflater.from(parent.getContext()).inflate(R.layout.single_notification_layout_app, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        holder.imageView.setImageDrawable(apps.get(position).app_icon);
        holder.name.setText(apps.get(position).name);
        holder.switchBtn.setChecked(apps.get(position).enabled);
        holder.switchBtn.setOnClickListener(l -> {
            // The row's current position: the one captured at bind time can be stale.
            int pos = holder.getAdapterPosition();
            if (pos < 0 || pos >= apps.size()) return;
            NotificationAppMeta app = apps.get(pos);
            app.enabled = holder.switchBtn.isChecked();
            // The core keeps the list clean (no duplicates or empty items) and, with
            // "all" stored, switching one app off keeps every other app on.
            ArrayList<String> all = new ArrayList<>();
            for (NotificationAppMeta a : apps) all.add(a.package_name);
            String csv = SettingsCore.notifyToggle(SettingsCore.notifyAppsStored(sharedPreferences),
                    app.package_name, app.enabled, all);
            sharedPreferences.edit().putString(SettingsCore.NOTIFY_APPS, csv).apply();
        });
    }

    /** The stored notification app filter as a list ("all" means every app). */
    public static ArrayList<String> parseEnabledApps(String s) {
        return SettingsCore.notifyApps(s);
    }

    @Override
    public int getItemCount() {
        return apps.size();
    }

    public static class ViewHolder extends RecyclerView.ViewHolder {
        public TextView name;
        public MaterialSwitch switchBtn;
        public ShapeableImageView imageView;

        public ViewHolder(@NonNull View itemView) {
            super(itemView);
            name = itemView.findViewById(R.id.app_title);
            switchBtn = itemView.findViewById(R.id.app_switch);
            imageView = itemView.findViewById(R.id.app_image);
        }
    }
}
