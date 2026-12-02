package com.theglitchh.NothingLand.plugins.Notification;

import android.app.KeyguardManager;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Bundle;

import com.theglitchh.NothingLand.core.NotifyCore;

public class NotificationMeta {
    private String title;
    private String description;
    private Icon icon;
    private Drawable icon_drawable;
    private Bundle all;

    public NotificationMeta(String title, String description, int id, Drawable icon , Bundle all) {
        this.title = title;
        this.description = description;
        this.icon_drawable = icon;
        this.id = id;
        this.all = all;
    }

    /** True while the phone is locked. */
    public static boolean locked(Context c) {
        try {
            KeyguardManager km = (KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE);
            return km != null && km.isKeyguardLocked();
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * The title and text to show right now. While the phone is locked and the user
     * (or the app) hides sensitive content on the lock screen, the core picks the
     * public version (or the app name and "Contents hidden") instead.
     */
    public NotifyCore.Shown shown(Context c) {
        boolean redact = all != null && all.getBoolean("redact", false);
        if (!redact) return new NotifyCore.Shown(false, title, description);
        boolean locked = locked(c);
        NotifyCore.Shown s = NotifyCore.shown(title, description, true, locked,
                all.getString("public_title"), all.getString("public_body"), all.getString("name"));
        if (s != null) return s;
        // Core unavailable: hide everything but the app name while locked.
        return locked ? new NotifyCore.Shown(true, all.getString("name"), "") : new NotifyCore.Shown(false, title, description);
    }

    public Bundle getAll() {
        return all;
    }

    public void setAll(Bundle all) {
        this.all = all;
    }

    private int id;

    public int getId() {
        return id;
    }

    public void setId(int id) {
        this.id = id;
    }

    public Drawable getIcon_drawable() {
        return icon_drawable;
    }

    public void setIcon_drawable(Drawable icon_drawable) {
        this.icon_drawable = icon_drawable;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Icon getIcon() {
        return icon;
    }

    public void setIcon(Icon icon) {
        this.icon = icon;
    }
}
